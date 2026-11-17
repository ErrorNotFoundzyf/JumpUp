"""First fixed-V3 test of the three user-added videos. No counting parameters change."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor,as_completed
from collections import Counter
import csv
import json
import shutil
import subprocess
import sys
import time
from validate_combined_counter import ROOT,APP,VARIANTS,sha,key,load_csv
from run_foot_assist_v3 import pack,summarize

OUT=ROOT/'reports/2026-11-16-added-samples-v3'
PARENT=ROOT/'reports/2026-11-16-foot-assist-v3'
STEMS=('10s_20','16s_40','16s_50')
JAVA=('AdaptivePeakCounter.java','JointMotionGate.java','FootAssistedCounterV3.java','EvaluateFootAssistV3.java','CheckFootAssistV3.java')


def freeze():
    prior=json.loads((PARENT/'freeze.json').read_text(encoding='utf-8'))
    files=[ROOT/'java'/n for n in JAVA]+[ROOT/n for n in ('extract_video.py','extract_video_precise_sampling.py','run_foot_assist_v3.py','validate_combined_counter.py','test_added_samples_v3.py')]
    for name,h in prior['source_sha256'].items():
        p=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(p)==h and sha(PARENT/'source'/name)==h
    core=APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt'
    assert sha(core)==prior['app_core_sha256']
    lock=dict(parent=PARENT.name,sources={p.name:sha(p) for p in files},app_core_sha256=sha(core),
        videos={s:sha(ROOT/'videos'/(s+'.mp4')) for s in STEMS},models=prior['model_sha256'],
        variants=[dict(model=m,sample_fps=f) for m,f in VARIANTS],max_side=640,delegate='CPU',
        sampling_basis='fractional_source_pts_before_inference',evaluation='whole file',
        labels='Filename suffix references only; not input to counting/inference; not independently recounted',
        parameters_changed=False)
    OUT.mkdir(parents=True,exist_ok=True);frozen=OUT/'freeze.json'
    if frozen.exists():assert json.loads(frozen.read_text(encoding='utf-8'))==lock,'Source/video changed; use another experiment'
    else:
        source=OUT/'source';source.mkdir(exist_ok=True)
        for p in files:shutil.copyfile(p,source/p.name)
        frozen.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    for p in files:assert sha(OUT/'source'/p.name)==sha(p)
    return lock


def case(stem,model,fps,lock,java):
    variant=key(model,fps);folder=OUT/variant/stem;folder.mkdir(parents=True,exist_ok=True)
    pose=folder/'pose';metadata=pose/'extraction.json'
    if not metadata.exists():
        with (folder/'extract.log').open('w',encoding='utf-8') as log:
            run=subprocess.run([sys.executable,str(ROOT/'extract_video_precise_sampling.py'),str(ROOT/'videos'/(stem+'.mp4')),
                '--out',str(pose),'--model',model,'--sample-fps',str(fps),'--max-side','640','--sensitivity','sensitive'],
                stdout=log,stderr=subprocess.STDOUT)
        if run.returncode:raise RuntimeError(f'Pose extraction failed; see {folder}/extract.log')
    meta=json.loads(metadata.read_text(encoding='utf-8'))
    assert meta['source_sha256']==lock['videos'][stem] and meta['model_sha256']==lock['models'][model]
    assert meta['requested_sample_fps']==fps and meta['max_side']==640 and meta['delegate']=='CPU'
    assert meta['counter_source_sha256']==lock['app_core_sha256'] and not meta['mirror']
    assert meta['sampling_basis']==lock['sampling_basis']
    pack(pose,folder/'input.csv')
    item=dict(filename=stem+'.mp4',variant=variant,model=model,requested_fps=fps,filename_reference=int(stem.rsplit('_',1)[1]),
        media_duration_ms=meta['media_duration_ms'],source_fps=meta['source_nominal_fps'],selected_frames=meta['selected_frames'],
        unreliable_frames=meta['unreliable_frames'],unreliable_reasons=meta['unreliable_reasons'],
        desktop_mean_inference_ms=meta['mean_inference_ms'],modes={},folder=str(folder.relative_to(OUT)))
    signatures=[]
    for mode in ('control','assist','guarded'):
        run=subprocess.run(java+['EvaluateFootAssistV3',str(folder/'input.csv'),str(folder/mode),mode],check=True,text=True,capture_output=True,encoding='utf-8')
        (folder/(mode+'-run.txt')).write_text(run.stdout+run.stderr,encoding='utf-8')
        item['modes'][mode]=summarize(folder,mode,stem)
        proposals=load_csv(folder/(mode+'-proposals.csv'))
        signatures.append([(p['t_ms'],p['peak_ms'],p['old_gate']) for p in proposals if p['channel']=='body'])
        body=[p for p in proposals if p['channel']=='body']
        item['modes'][mode]['body_gate_decisions']=dict(Counter(p['old_gate'] for p in body))
    assert signatures[0]==signatures[1]==signatures[2],'Body/gate observations should be independent of mode'
    item['body_raw_count']=item['modes']['control']['body_proposals']
    item['final_count']=item['modes']['guarded']['count']
    item['difference_from_filename']=item['final_count']-item['filename_reference']
    item['input_sha256']={n:sha(pose/n) for n in ('frames.csv','landmarks.jsonl')}
    return item


def main():
    lock=freeze();jdk=Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin');build=OUT/'classes';build.mkdir(exist_ok=True)
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(build),*(str(OUT/'source'/n) for n in JAVA)],check=True)
    java=[str(jdk/'java.exe'),'-cp',str(build)]
    started=time.perf_counter();rows=[];errors=[]
    def save(status):
        (OUT/'results.json').write_text(json.dumps(dict(status=status,elapsed_s=time.perf_counter()-started,
            rows=sorted(rows,key=lambda r:(r['filename'],r['variant'])),errors=errors),ensure_ascii=False,indent=2),encoding='utf-8')
    with ThreadPoolExecutor(max_workers=2) as pool:
        jobs={pool.submit(case,s,m,f,lock,java):(s,m,f) for m,f in VARIANTS for s in STEMS}
        for job in as_completed(jobs):
            s,m,f=jobs[job]
            try:
                row=job.result();rows.append(row)
                print(f"DONE {row['variant']} {s}: body={row['body_raw_count']} filtered={row['modes']['control']['count']} v3={row['final_count']} reference={row['filename_reference']} invalid_frames={row['unreliable_frames']}/{row['selected_frames']}",flush=True)
            except Exception as e:
                errors.append(dict(filename=s,variant=key(m,f),error=str(e)));print('ERROR '+str(errors[-1]),flush=True)
            save('running')
    for n,h in lock['sources'].items():assert sha(ROOT/'java'/n if n.endswith('.java') else ROOT/n)==h
    for s,h in lock['videos'].items():assert sha(ROOT/'videos'/(s+'.mp4'))==h
    for m,h in lock['models'].items():assert sha(APP/'app/src/main/assets'/f'pose_landmarker_{m}.task')==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    save('complete' if not errors else 'partial_failure')
    print('FINISHED '+str(OUT/'results.json'),flush=True)
    if errors:sys.exit(1)


if __name__=='__main__':main()
