"""Fixed A+feet robustness study; subsample BEFORE new model inference.

Uses Java counting/gating unchanged. No caption totals enter inference or decisions.
"""
from __future__ import annotations
from pathlib import Path
import argparse
import bisect
from collections import Counter
from concurrent.futures import ThreadPoolExecutor, as_completed
import csv
import hashlib
import importlib.util
import json
import shutil
import statistics
import subprocess
import sys
import time

ROOT=Path(__file__).resolve().parent
APP=ROOT.parent/'android-counter'
BASE=ROOT/'reports/2026-11-16-baseline'
PREVIOUS=ROOT/'reports/2026-11-16-joint-experiment-v1'
DEFAULT_OUT=ROOT/'reports/2026-11-16-combined-robustness-v1'
STEMS=('30s_110','30s_123','36s_100','60s_206')
VARIANTS=(('full',0),('lite',0),('full',20),('full',15),('full',10))
WINDOWS={
    '30s_123':[("preparation",0,3000),("suspect_initial",4300,4800),("known_walking",35000,35867)],
    '30s_110':[("previously_merged_cycles",3533,4667)],
    '60s_206':[("continuous_jumping",40007,40941)],
}
JAVA=('AdaptivePeakCounter.java','CheckPeakCounter.java','EvaluatePeakCounter.java',
      'JointMotionGate.java','CheckJointGate.java','EvaluateJointGate.java')


def sha(path):
    h=hashlib.sha256()
    with path.open('rb') as f:
        for block in iter(lambda:f.read(1024*1024),b''):h.update(block)
    return h.hexdigest()


def key(model,fps):return f'{model}-'+(f'{fps}fps' if fps else 'native')


def freeze(out):
    previous=json.loads((PREVIOUS/'freeze.json').read_text(encoding='utf-8'))
    core=APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt'
    assert sha(core)==previous['app_core_sha256']
    assert sha(ROOT/'java/AdaptivePeakCounter.java')==previous['peak_core_sha256']
    for name in ('JointMotionGate.java','EvaluateJointGate.java','CheckJointGate.java','joint_features.py'):
        p=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(p)==previous['source_sha256'][name]
    files=[ROOT/'java'/n for n in JAVA]+[ROOT/'joint_features.py',ROOT/'extract_video.py',Path(__file__)]
    lock=dict(sources={p.name:sha(p) for p in files},app_core_sha256=sha(core),
        videos={s:sha(ROOT/'videos'/(s+'.mp4')) for s in STEMS},
        models={m:sha(APP/'app/src/main/assets'/f'pose_landmarker_{m}.task') for m in ('full','lite')},
        variants=[dict(model=m,sample_fps=f,selection='before_inference' if f else 'cached_native') for m,f in VARIANTS],
        windows=WINDOWS,peak_match_tolerance_ms=80,max_side=640,delegate='CPU',
        labels='Captions are unverified reference only, not an input to inference or decisions',
        seen_videos=True,phone_tested=False)
    path=out/'freeze.json'
    if path.exists():assert json.loads(path.read_text(encoding='utf-8'))==lock,'Frozen configuration changed'
    else:
        out.mkdir(parents=True,exist_ok=True);source=out/'source';source.mkdir(exist_ok=True)
        for p in files:shutil.copyfile(p,source/p.name)
        path.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    for p in files:assert sha(out/'source'/p.name)==lock['sources'][p.name]
    return lock


def compile_java(out):
    build=out/'classes';build.mkdir(exist_ok=True)
    old_class=next((APP/'app/build/intermediates/built_in_kotlinc/debug').rglob('JumpCounter.class'))
    stdlib=next((APP/'.gradle-user-home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib').rglob('kotlin-stdlib-*.jar'))
    classpath=f'{build};{old_class.parents[3]};{stdlib}'
    jdk=Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin')
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-cp',classpath,'-d',str(build),
        *(str(out/'source'/n) for n in JAVA)],check=True)
    return [str(jdk/'java.exe'),'-Dfile.encoding=UTF-8','-cp',classpath]


def load_features(out):
    spec=importlib.util.spec_from_file_location('frozen_joint_features',out/'source/joint_features.py')
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    return module.compute_features


def load_csv(path):
    with path.open(encoding='utf-8-sig') as f:return list(csv.DictReader(f))


def alignment(reference,case,tolerance):
    a=[int(e['peak_ms']) for e in reference if e['feet_decision']!='REJECT_WALKING']
    b=[int(e['peak_ms']) for e in case if e['feet_decision']!='REJECT_WALKING']
    i=j=0;deltas=[];missing=[];extra=[]
    while i<len(a) and j<len(b):
        d=b[j]-a[i]
        if abs(d)<=tolerance:deltas.append(d);i+=1;j+=1
        elif d < -tolerance:extra.append(b[j]);j+=1
        else:missing.append(a[i]);i+=1
    missing.extend(a[i:]);extra.extend(b[j:])
    return dict(matched=len(deltas),unmatched_native=len(missing),unmatched_case=len(extra),
        median_peak_shift_ms=statistics.median(deltas) if deltas else None,
        unmatched_native_peak_ms=missing,unmatched_case_peak_ms=extra,
        meaning='Stability relative to native Full, not ground-truth recall/precision')


def run_case(stem,model,fps,out,lock,java,features):
    variant=key(model,fps);folder=out/variant/stem;folder.mkdir(parents=True,exist_ok=True)
    pose_folder=BASE/model/stem if not fps else folder/'pose'
    metadata=pose_folder/'extraction.json'
    if not metadata.exists():
        assert fps,'Missing native baseline cache'
        with (folder/'extract.log').open('w',encoding='utf-8') as log:
            r=subprocess.run([sys.executable,str(ROOT/'extract_video.py'),str(ROOT/'videos'/(stem+'.mp4')),
                '--out',str(pose_folder),'--model',model,'--sample-fps',str(fps),'--max-side','640',
                '--sensitivity','sensitive'],stdout=log,stderr=subprocess.STDOUT)
        if r.returncode:raise RuntimeError(f'Inference failed: {variant}/{stem}; inspect extract.log')
    meta=json.loads(metadata.read_text(encoding='utf-8'))
    assert meta['source_sha256']==lock['videos'][stem]
    assert meta['model_sha256']==lock['models'][model] and meta['requested_sample_fps']==fps
    assert meta['counter_source_sha256']==lock['app_core_sha256'] and meta['max_side']==640
    assert not meta['mirror'] and meta['delegate']=='CPU'
    r=subprocess.run(java+['EvaluatePeakCounter',str(pose_folder/'frames.csv'),str(folder/'body-events.csv'),'fixed'],
        capture_output=True,text=True,encoding='utf-8',check=True)
    (folder/'body-run.txt').write_text(r.stdout+r.stderr,encoding='utf-8')
    body=load_csv(folder/'body-events.csv');proposals=[r for r in body if r['event']=='true']
    poses=[json.loads(s) for s in (pose_folder/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
    ts=[p['t_ms'] for p in poses];rows=[]
    for e in proposals:
        t,p=int(e['t_ms']),int(e['peak_time_ms'])
        history=poses[bisect.bisect_left(ts,p-200):bisect.bisect_right(ts,t)]
        assert not history or history[-1]['t_ms']<=t
        rows.append(dict(t_ms=t,peak_ms=p,proposal_count=int(e['candidate_count']),**features(history,p,t)))
    feature_path=folder/'features.csv'
    # All current cases must have at least one proposal; fail visibly otherwise.
    if not rows:raise ValueError(f'No proposals in {variant}/{stem}')
    with feature_path.open('w',encoding='utf-8',newline='') as f:
        w=csv.DictWriter(f,fieldnames=list(rows[0]));w.writeheader();w.writerows(rows)
    r=subprocess.run(java+['EvaluateJointGate',str(feature_path),str(folder/'events.csv')],
        check=True,capture_output=True,text=True,encoding='utf-8')
    (folder/'gate-run.txt').write_text(r.stdout+r.stderr,encoding='utf-8')
    events=load_csv(folder/'events.csv')
    decisions=Counter(e['feet_decision'] for e in events);reasons=Counter(e['feet_reason'] for e in events)
    retained=[e for e in events if e['feet_decision']!='REJECT_WALKING']
    windows={}
    for name,start,end in WINDOWS.get(stem,[]):
        subset=[e for e in events if start<=int(e['peak_ms'])<end]
        windows[name]=dict(start_ms=start,end_ms=end,proposals=len(subset),
            retained=sum(e['feet_decision']!='REJECT_WALKING' for e in subset),
            events=[dict(peak_ms=int(e['peak_ms']),confirmation_ms=int(e['t_ms']),decision=e['feet_decision'],reason=e['feet_reason']) for e in subset])
    latency=[int(e['t_ms'])-int(e['peak_ms']) for e in retained]
    gaps=[b-a for a,b in zip(ts,ts[1:])]
    return dict(filename=stem+'.mp4',model=model,requested_fps=fps,variant=variant,
        caption_reference=int(stem.rsplit('_',1)[1]),body_count=len(proposals),combined_count=len(retained),
        rejected=decisions['REJECT_WALKING'],uncertain=decisions['RETAIN_UNCERTAIN'],
        decisions=dict(decisions),reasons=dict(reasons),
        rejected_events=[dict(peak_ms=int(e['peak_ms']),confirmation_ms=int(e['t_ms']),reason=e['feet_reason'])
                         for e in events if e['feet_decision']=='REJECT_WALKING'],
        selected_frames=meta['selected_frames'],unreliable_frames=meta['unreliable_frames'],
        median_input_gap_ms=statistics.median(gaps),max_input_gap_ms=max(gaps),
        mean_desktop_cpu_inference_ms=meta['mean_inference_ms'],
        median_peak_confirmation_ms=statistics.median(latency) if latency else None,
        max_peak_confirmation_ms=max(latency) if latency else None,
        windows=windows,folder=str(folder.relative_to(out)))


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--out',type=Path,default=DEFAULT_OUT)
    p.add_argument('--workers',type=int,default=2);args=p.parse_args()
    if not 1<=args.workers<=2:raise ValueError('Use one or two concurrent inference workers')
    out=args.out.resolve();lock=freeze(out);java=compile_java(out);features=load_features(out)
    start=time.perf_counter();rows=[];errors=[]
    def save(status):
        data=dict(status=status,elapsed_seconds=time.perf_counter()-start,rows=sorted(rows,key=lambda r:(r['filename'],r['variant'])),errors=errors)
        (out/'results.json').write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        jobs={pool.submit(run_case,s,m,f,out,lock,java,features):(s,m,f) for m,f in VARIANTS for s in STEMS}
        for future in as_completed(jobs):
            s,m,f=jobs[future]
            try:
                row=future.result();rows.append(row)
                print(f"DONE {row['variant']} {s}: body={row['body_count']} kept={row['combined_count']} rejected={row['rejected']} uncertain={row['uncertain']}",flush=True)
            except Exception as e:
                errors.append(dict(filename=s,variant=key(m,f),error=str(e)));print('ERROR '+str(errors[-1]),flush=True)
            save('running')
    if not errors:
        expected={'30s_110':109,'30s_123':129,'36s_100':102,'60s_206':206}
        for stem in STEMS:
            reference=load_csv(out/'full-native'/stem/'events.csv')
            baseline=next(r for r in rows if r['variant']=='full-native' and r['filename']==stem+'.mp4')
            assert baseline['combined_count']==expected[stem],'Frozen native regression changed'
            for row in rows:
                if row['filename']==stem+'.mp4':
                    row['native_full_alignment']=alignment(reference,load_csv(out/row['folder']/'events.csv'),lock['peak_match_tolerance_ms'])
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    for name,h in lock['sources'].items():
        source=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(source)==h,'Source changed during the run'
    for stem,h in lock['videos'].items():assert sha(ROOT/'videos'/(stem+'.mp4'))==h
    save('complete' if not errors else 'partial_failure')
    print('FINISHED '+str(out/'results.json'),flush=True)
    if errors:sys.exit(1)


if __name__=='__main__':main()
