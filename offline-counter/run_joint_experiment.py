"""Frozen evidence-gate comparison. Cached proposals and poses, no APP modification."""
from pathlib import Path
import argparse
import csv
import hashlib
import json
import shutil
import subprocess
import sys
from collections import Counter
from audit_joint_features import GROUPS,PEAK,ROOT,OUT


def sha(path):return hashlib.sha256(path.read_bytes()).hexdigest()


def run(args):
    OUT.mkdir(parents=True,exist_ok=True)
    files=[ROOT/'joint_features.py',ROOT/'audit_joint_features.py',ROOT/'check_joint_features.py',
           ROOT/'run_joint_experiment.py',*(ROOT/'java'/n for n in ('JointMotionGate.java','EvaluateJointGate.java','CheckJointGate.java'))]
    hashes={p.name:sha(p) for p in files}
    core=ROOT.parent/'android-counter/app/src/main/java/cn/family/jumpcounter/JumpCounter.kt'
    assert sha(core)=='fc9ddace2af2745f10706416879964e9d4760197780943468311ccdfa6280bd3'
    assert sha(ROOT/'java/AdaptivePeakCounter.java')=='6926fbf539537b94512ff924687af49148b9ba8a97bf640fe64af7047e4aa8f7'
    freeze=OUT/'freeze.json'
    if freeze.exists():
        lock=json.loads(freeze.read_text(encoding='utf-8'))
        assert hashes==lock['source_sha256'],'Frozen code changed; use a new experiment'
    else:
        assert args.group=='dev','Freeze on development sample first'
        source=OUT/'source';source.mkdir(exist_ok=True)
        for p in files:shutil.copyfile(p,source/p.name)
        lock=dict(source_sha256=hashes,app_core_sha256=sha(core),peak_core_sha256=sha(ROOT/'java/AdaptivePeakCounter.java'),
            proposal_sha256={s:sha(PEAK/g/s/'fixed-events.csv') for s,g in GROUPS.items()},
            raw_video_sha256={s:sha(ROOT/'videos'/(s+'.mp4')) for s in GROUPS},
            baseline_pose_sha256={s:sha(ROOT/'reports/2026-11-16-baseline/full'/s/'landmarks.jsonl') for s in GROUPS},
            variants=['feet_only','conservative_joint'],
            parameters=dict(window_before_peak_ms=200,asymmetry_ratio=.18,asymmetry_duration_ms=60,
                low_velocity_correlation=.25,unilateral_dominance=.75,lowered_hands_lift=0,approach_scale_growth=.12,
                min_foot_frames=5,min_window_ms=120,min_wrist_frames=4,synchronous_correlation=.4,synchronous_asymmetry=.12),
            labels='Video captions only; not independently verified ground truth',
            roles=dict(dev=['30s_123'],regression=['30s_110','36s_100','60s_206']),
            blind=False)
        freeze.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    for s,g in GROUPS.items():assert sha(PEAK/g/s/'fixed-events.csv')==lock['proposal_sha256'][s]
    build=ROOT/'build/joint-counter';build.mkdir(parents=True,exist_ok=True)
    jdk=Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin')
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(build),
        *(str(OUT/'source'/n) for n in ('JointMotionGate.java','EvaluateJointGate.java','CheckJointGate.java'))],check=True)
    checks=[]
    for command in ([str(jdk/'java.exe'),'-cp',str(build),'CheckJointGate'],[sys.executable,str(ROOT/'check_joint_features.py')]):
        r=subprocess.run(command,check=True,capture_output=True,text=True,encoding='utf-8');checks.append(r.stdout+r.stderr)
    (OUT/'checks.txt').write_text(''.join(checks),encoding='utf-8')
    stems=lock['roles'][args.group]
    rows=[]
    for stem in stems:
        assert sha(ROOT/'reports/2026-11-16-baseline/full'/stem/'landmarks.jsonl')==lock['baseline_pose_sha256'][stem]
        folder=OUT/args.group/stem;folder.mkdir(parents=True,exist_ok=True)
        trace=folder/'events.csv'
        r=subprocess.run([str(jdk/'java.exe'),'-cp',str(build),'EvaluateJointGate',str(OUT/f'{stem}-features.csv'),str(trace)],
            check=True,capture_output=True,text=True,encoding='utf-8')
        (folder/'run.txt').write_text(r.stdout+r.stderr,encoding='utf-8')
        with trace.open(encoding='utf-8') as f:events=list(csv.DictReader(f))
        item=dict(filename=stem+'.mp4',caption_reference=int(stem.rsplit('_',1)[1]),proposals=len(events))
        for prefix in ('feet','joint'):
            item[prefix]=dict(count=int(events[-1][f'{prefix}_count']),
                decisions=dict(Counter(e[f'{prefix}_decision'] for e in events)),
                reasons=dict(Counter(e[f'{prefix}_reason'] for e in events)),
                rejected=[dict(t_ms=int(e['t_ms']),peak_ms=int(e['peak_ms']),proposal=int(e['proposal_count']))
                          for e in events if e[f'{prefix}_decision']=='REJECT_WALKING'],
                uncertain_proposals=[int(e['proposal_count']) for e in events if e[f'{prefix}_decision']=='RETAIN_UNCERTAIN'])
        rows.append(item)
        print(json.dumps(item,ensure_ascii=False),flush=True)
    (OUT/f'{args.group}-results.json').write_text(json.dumps(dict(group=args.group,rows=rows),ensure_ascii=False,indent=2),encoding='utf-8')


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--group',choices=['dev','regression'],required=True)
    run(p.parse_args())
