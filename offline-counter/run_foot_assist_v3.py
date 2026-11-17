"""Isolated, frozen foot-period assistance comparison on the existing exact-PTS matrix."""
from pathlib import Path
import argparse
from collections import Counter
import csv
import json
import shutil
import subprocess
import sys
from validate_combined_counter import ROOT,APP,BASE,STEMS,VARIANTS,WINDOWS,sha,key,load_csv

PARENT=ROOT/'reports/2026-11-16-combined-precise-sampling-v2'
DEFAULT_OUT=ROOT/'reports/2026-11-16-foot-assist-v3'
JAVA=('AdaptivePeakCounter.java','JointMotionGate.java','FootAssistedCounterV3.java','EvaluateFootAssistV3.java','CheckFootAssistV3.java')


def input_folder(variant,stem):
    return BASE/variant.split('-')[0]/stem if variant.endswith('native') else PARENT/variant/stem/'pose'


def freeze(out):
    parent=json.loads((PARENT/'freeze.json').read_text(encoding='utf-8'))
    for n in ('AdaptivePeakCounter.java','JointMotionGate.java'):assert sha(ROOT/'java'/n)==parent['sources'][n]
    core=APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt'
    assert sha(core)==parent['app_core_sha256']
    files=[ROOT/'java'/n for n in JAVA]+[Path(__file__)]
    lock=dict(source_sha256={p.name:sha(p) for p in files},parent=PARENT.name,app_core_sha256=sha(core),
        video_sha256=parent['videos'],model_sha256=parent['models'],
        input_sha256={key(m,f)+'/'+s:{n:sha(input_folder(key(m,f),s)/n) for n in ('frames.csv','landmarks.jsonl')}
                      for m,f in VARIANTS for s in STEMS},
        roles=dict(dev=['30s_123'],regression=['30s_110','36s_100','60s_206']),
        body='unchanged localFixed',foot=dict(ratio=.012,smoothing_ms=20,min_peak_gap_ms=170),
        assist=dict(min_frames=4,min_history_ms=120,min_foot_corr=.4,max_dominance=.6,max_asymmetry=.12,
                    min_body_range_ratio=.008,min_body_foot_corr=.25),
        preparation_guard=dict(inactivity_ms=1000,require_observed_bilateral_foot_cycle_after_inactivity=True,initial_state="unknown_in_motion_allowed",relative_range_guard_disabled=True),
        fusion=dict(peak_tolerance_ms=80,wait_ms=180,min_common_peak_gap_ms=170,body_peak_precedence=True,replace_recent_foot_instead_of_dropping_body=True,causal_near_walking_veto_ms=170),
        labels='Unverified caption references only; never input to the counter',blind=False)
    path=out/'freeze.json'
    if path.exists():assert json.loads(path.read_text(encoding='utf-8'))==lock,'Frozen source/input changed'
    else:
        out.mkdir(parents=True,exist_ok=True);source=out/'source';source.mkdir(exist_ok=True)
        for p in files:shutil.copyfile(p,source/p.name)
        path.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    for p in files:assert sha(out/'source'/p.name)==sha(p)
    return lock


def pack(source,target):
    poses={}
    for raw in (source/'landmarks.jsonl').read_text(encoding='utf-8').splitlines():
        f=json.loads(raw);poses[f['t_ms']]=f['points']
    with (source/'frames.csv').open(encoding='utf-8-sig') as f:
        body=list(csv.DictReader(line for line in f if not line.startswith('#')))
    with target.open('w',encoding='utf-8',newline='') as f:
        w=csv.writer(f);w.writerow(['t_ms','body_y','scale','reliable','hip_l','hip_r','ankle_l','ankle_r'])
        for b in body:
            t=int(b['elapsed_in_segment_ms']);p=poses[t]
            w.writerow([t,b['body_y'],b['torso_scale'],b['reliable'],*(p[i]['y'] if len(p)==33 else 0 for i in (23,24,27,28))])
    assert len(body)==len(poses)


def summarize(folder,mode,stem):
    events=load_csv(folder/(mode+'-events.csv'));proposals=load_csv(folder/(mode+'-proposals.csv'))
    accepted=[e for e in events if e['reason'].startswith('count_')]
    windows={}
    for name,a,b in WINDOWS.get(stem,[])+([('visible_fast_pair',7167,7534)] if stem=='30s_123' else []):
        rows=[e for e in accepted if a<=int(e['peak_ms'])<b]
        windows[name]=dict(count=len(rows),events=rows)
    return dict(count=int(events[-1]['count']) if events else 0,
        body_proposals=sum(p['channel']=='body' for p in proposals),foot_proposals=sum(p['channel']=='feet' for p in proposals),
        reasons=dict(Counter(e['reason'] for e in events)),windows=windows,
        foot_only_counts=[e for e in accepted if e['reason']=='count_foot_assist'],
        body_replacements=[e for e in events if e['reason']=='replace_recent_foot_with_body'],
        rejected_body_events=[e for e in events if e['body_peak_ms']!='-1' and e['reason'].startswith('reject_')],
        median_total_peak_latency_ms=__import__('statistics').median(int(e['decision_ms'])-int(e['peak_ms']) for e in accepted) if accepted else None)


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--group',choices=['dev','regression'],required=True)
    p.add_argument('--out',type=Path,default=DEFAULT_OUT);args=p.parse_args();out=args.out.resolve();lock=freeze(out)
    if args.group=='regression':assert (out/'dev-results.json').exists(),'Review development results first'
    jdk=Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin');build=out/'classes';build.mkdir(exist_ok=True)
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(build),*(str(out/'source'/n) for n in JAVA)],check=True)
    java=[str(jdk/'java.exe'),'-cp',str(build)]
    check=subprocess.run(java+['CheckFootAssistV3'],check=True,text=True,capture_output=True,encoding='utf-8')
    (out/'synthetic-checks.txt').write_text(check.stdout+check.stderr,encoding='utf-8')
    previous=json.loads((PARENT/'results.json').read_text(encoding='utf-8'))['rows'];rows=[]
    for stem in lock['roles'][args.group]:
        for model,fps in VARIANTS:
            variant=key(model,fps);folder=out/variant/stem;folder.mkdir(parents=True,exist_ok=True)
            source=input_folder(variant,stem)
            for n,h in lock['input_sha256'][variant+'/'+stem].items():assert sha(source/n)==h
            pack(source,folder/'input.csv')
            item=dict(filename=stem+'.mp4',variant=variant,caption_reference=int(stem.rsplit('_',1)[1]),modes={})
            for mode in ('control','assist','guarded'):
                r=subprocess.run(java+['EvaluateFootAssistV3',str(folder/'input.csv'),str(folder/mode),mode],check=True,capture_output=True,text=True,encoding='utf-8')
                (folder/(mode+'-run.txt')).write_text(r.stdout+r.stderr,encoding='utf-8')
                item['modes'][mode]=summarize(folder,mode,stem)
            old=load_csv(PARENT/variant/stem/'events.csv');new=[r for r in load_csv(folder/'control-proposals.csv') if r['channel']=='body']
            assert [(r['t_ms'],r['peak_ms'],r['feet_decision']) for r in old]==[(r['t_ms'],r['peak_ms'],r['old_gate']) for r in new], 'Original body/gate parity failed'
            expected=next(r['combined_count'] for r in previous if r['filename']==stem+'.mp4' and r['variant']==variant)
            assert item['modes']['control']['count']==expected,'Original combination count changed'
            item['original_proposals_and_gate_match']=True;rows.append(item)
            print(variant,stem,[(m,r['count']) for m,r in item['modes'].items()],flush=True)
    (out/(args.group+'-results.json')).write_text(json.dumps(dict(group=args.group,rows=rows),ensure_ascii=False,indent=2),encoding='utf-8')
    for n,h in lock['source_sha256'].items():assert sha(ROOT/'java'/n if n.endswith('.java') else ROOT/n)==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']


if __name__=='__main__':main()
