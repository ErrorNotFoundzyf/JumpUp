"""Repeat fixed combo with precise pre-inference frame selection; retain v1 evidence."""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor,as_completed
import argparse
import json
import shutil
import subprocess
import sys
import time
from extract_video_precise_sampling import exact_timeline
from extract_video import FrameSampler
from validate_combined_counter import ROOT,APP,BASE,STEMS,VARIANTS,WINDOWS,JAVA,sha,key,compile_java,load_features,run_case,load_csv,alignment

V1=ROOT/'reports/2026-11-16-combined-robustness-v1'
DEFAULT_OUT=ROOT/'reports/2026-11-16-combined-precise-sampling-v2'


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--out',type=Path,default=DEFAULT_OUT);args=p.parse_args()
    out=args.out.resolve();out.mkdir(parents=True,exist_ok=True)
    old=json.loads((V1/'freeze.json').read_text(encoding='utf-8'))
    files=[ROOT/'java'/n for n in JAVA]+[ROOT/n for n in ('joint_features.py','extract_video.py','validate_combined_counter.py','extract_video_precise_sampling.py','validate_combined_precise.py')]
    for name,h in old['sources'].items():
        source=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(source)==h
    lock=dict(old,sources={p.name:sha(p) for p in files},
        sampling_basis='fractional_source_pts_before_inference',parent_experiment=str(V1.name),
        amendment='Rounded millisecond timestamps caused 33/67/100ms input gaps at requested 15fps on 30fps sources. Preserve v1; only reuse inference with identical selected frame indices.')
    path=out/'freeze.json'
    if path.exists():assert json.loads(path.read_text(encoding='utf-8'))==lock
    else:
        source=out/'source';source.mkdir(exist_ok=True)
        for f in files:shutil.copyfile(f,source/f.name)
        path.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    expected={}
    for stem in STEMS:
        assert sha(ROOT/'videos'/(stem+'.mp4'))==lock['videos'][stem]
        timeline=exact_timeline(ROOT/'videos'/(stem+'.mp4'))
        for _,fps in VARIANTS:
            sampler=FrameSampler(fps)
            expected[(stem,fps)]=[i for i,t in enumerate(timeline.values()) if sampler.accept(t)]
    java=compile_java(out);features=load_features(out);rows=[];errors=[];started=time.perf_counter()
    def case(stem,model,fps):
        variant=key(model,fps);dest=out/variant/stem;dest.mkdir(parents=True,exist_ok=True)
        prior=BASE/model/stem if not fps else V1/variant/stem/'pose'
        prior_indices=[json.loads(s)['frame_index'] for s in (prior/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
        equivalent=prior_indices==expected[(stem,fps)]
        if fps:
            pose=dest/'pose'
            if not (pose/'extraction.json').exists():
                if equivalent:
                    pose.mkdir(exist_ok=True)
                    for n in ('frames.csv','landmarks.jsonl','extraction.json'):shutil.copyfile(prior/n,pose/n)
                else:
                    with (dest/'extract.log').open('w',encoding='utf-8') as log:
                        result=subprocess.run([sys.executable,str(ROOT/'extract_video_precise_sampling.py'),str(ROOT/'videos'/(stem+'.mp4')),
                            '--out',str(pose),'--model',model,'--sample-fps',str(fps),'--max-side','640','--sensitivity','sensitive'],
                            stdout=log,stderr=subprocess.STDOUT)
                    if result.returncode:raise RuntimeError('Precise extraction failed; see extract.log')
        else:pose=prior
        actual_indices=[json.loads(s)['frame_index'] for s in (pose/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
        assert actual_indices==expected[(stem,fps)],'Frame selection differs from source PTS grid'
        row=run_case(stem,model,fps,out,lock,java,features)
        row['inference_reused']=equivalent
        row['sampling_basis']='fractional_source_pts_before_inference'
        row['selected_indices_verified']=True
        return row
    def save(status):
        data=dict(status=status,elapsed_seconds=time.perf_counter()-started,
            rows=sorted(rows,key=lambda r:(r['filename'],r['variant'])),errors=errors)
        (out/'results.json').write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
    with ThreadPoolExecutor(max_workers=2) as pool:
        jobs={pool.submit(case,s,m,f):(s,m,f) for m,f in VARIANTS for s in STEMS}
        for job in as_completed(jobs):
            stem,model,fps=jobs[job]
            try:
                r=job.result();rows.append(r)
                print(f"DONE {r['variant']} {stem}: body={r['body_count']} kept={r['combined_count']} uncertain={r['uncertain']} inference={'reused' if r['inference_reused'] else 'new'}",flush=True)
            except Exception as e:
                errors.append(dict(filename=stem,variant=key(model,fps),error=str(e)));print('ERROR '+str(errors[-1]),flush=True)
            save('running')
    if not errors:
        for stem in STEMS:
            reference=load_csv(out/'full-native'/stem/'events.csv')
            for row in rows:
                if row['filename']==stem+'.mp4':row['native_full_alignment']=alignment(reference,load_csv(out/row['folder']/'events.csv'),80)
    for name,h in lock['sources'].items():
        source=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(source)==h and sha(out/'source'/name)==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    save('complete' if not errors else 'partial_failure')
    print('FINISHED '+str(out/'results.json'),flush=True)
    if errors:sys.exit(1)


if __name__=='__main__':main()
