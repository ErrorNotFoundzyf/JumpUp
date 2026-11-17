"""Frozen, seven-video comparison of an alternating-foot-compatible body-cycle candidate."""
from pathlib import Path
from collections import Counter
import argparse,csv,json,shutil,subprocess
from validate_combined_counter import ROOT,APP,VARIANTS,sha,key,load_csv

OLD=ROOT/'reports/2026-11-16-foot-assist-v3'
ADDED=ROOT/'reports/2026-11-16-added-samples-v3'
DEFAULT=ROOT/'reports/2026-11-16-alternating-counter-v2'
GROUPS={'dev':['10s_20','16s_40','16s_50','30s_123'],'regression':['30s_110','36s_100','60s_206']}
JAVA=('AdaptivePeakCounter.java','AlternatingJumpCounterV2.java','EvaluateAlternatingCounterV2.java','CheckAlternatingCounterV2.java')


def parent(stem):return ADDED if stem in GROUPS['dev'][:3] else OLD


def freeze(out):
    old=json.loads((OLD/'freeze.json').read_text(encoding='utf-8'));added=json.loads((ADDED/'freeze.json').read_text(encoding='utf-8'))
    assert sha(ROOT/'java/AdaptivePeakCounter.java')==old['source_sha256']['AdaptivePeakCounter.java']
    assert sha(ROOT/'java/FootAssistedCounterV3.java')==old['source_sha256']['FootAssistedCounterV3.java']
    files=[ROOT/'java'/n for n in JAVA]+[Path(__file__)]
    videos=dict(old['video_sha256'],**added['videos']);stems=[s for g in GROUPS.values() for s in g]
    inputs={key(m,f)+'/'+s:sha(parent(s)/key(m,f)/s/'input.csv') for m,f in VARIANTS for s in stems}
    lock=dict(sources={p.name:sha(p) for p in files},videos=videos,models=old['model_sha256'],
        input_sha256=inputs,groups=GROUPS,app_core_sha256=old['app_core_sha256'],v3_sha256=old['source_sha256'],
        parameters=dict(strong_ratio=.028,weak_ratio=.012,body_smoothing_ms=30,foot_ratio=.012,foot_smoothing_ms=20,
            match_ms=80,foot_evidence_peak_tolerance_ms=120,merge_wait_ms=180,min_peak_gap_ms=170,
            inactive_ms=1000,initial_mode='unknown',min_evidence_frames=4,min_evidence_ms=120,
            min_body_range=.008,min_foot_ranges=.008,min_body_lower_corr=.25,
            approach_scale_growth=.06,approach_lower_trend=.04,approach_lower_efficiency=.7),
        labels='Filename references only; 16s_50 explicitly confirmed manually counted as 50; not inputs to algorithm',
        samples_seen_before=True,models_reinferred=False)
    out.mkdir(parents=True,exist_ok=True);p=out/'freeze.json'
    if p.exists():assert json.loads(p.read_text(encoding='utf-8'))==lock,'Use a new output directory for changed code/config'
    else:
        source=out/'source';source.mkdir(exist_ok=True)
        for f in files:shutil.copyfile(f,source/f.name)
        p.write_text(json.dumps(lock,ensure_ascii=False,indent=2),encoding='utf-8')
    for f in files:assert sha(out/'source'/f.name)==sha(f)
    for s,h in videos.items():assert sha(ROOT/'videos'/(s+'.mp4'))==h
    return lock


def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--group',choices=list(GROUPS),required=True);p.add_argument('--out',type=Path,default=DEFAULT)
    args=p.parse_args();out=args.out.resolve();lock=freeze(out)
    if args.group=='regression':assert (out/'dev-results.json').exists()
    build=out/'classes';build.mkdir(exist_ok=True);jdk=Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin')
    subprocess.run([str(jdk/'javac.exe'),'-encoding','UTF-8','--release','17','-d',str(build),*(str(out/'source'/n) for n in JAVA)],check=True)
    java=[str(jdk/'java.exe'),'-cp',str(build)]
    check=subprocess.run(java+['CheckAlternatingCounterV2'],check=True,capture_output=True,text=True,encoding='utf-8')
    (out/'synthetic-checks.txt').write_text(check.stdout+check.stderr,encoding='utf-8')
    rows=[]
    for stem in GROUPS[args.group]:
        for model,fps in VARIANTS:
            variant=key(model,fps);previous=parent(stem)/variant/stem;source=previous/'input.csv'
            assert sha(source)==lock['input_sha256'][variant+'/'+stem]
            folder=out/variant/stem;folder.mkdir(parents=True,exist_ok=True)
            run=subprocess.run(java+['EvaluateAlternatingCounterV2',str(source),str(folder/'candidate')],check=True,text=True,capture_output=True,encoding='utf-8')
            (folder/'run.txt').write_text(run.stdout+run.stderr,encoding='utf-8')
            proposals=load_csv(folder/'candidate-proposals.csv');events=load_csv(folder/'candidate-events.csv')
            strong=[e for e in proposals if e['channel']=='strong']
            oldbody=[e for e in load_csv(previous/'guarded-proposals.csv') if e['channel']=='body']
            assert [(e['t_ms'],e['peak_ms']) for e in strong]==[(e['t_ms'],e['peak_ms']) for e in oldbody],'Strong channel changed'
            oldevents=load_csv(previous/'guarded-events.csv')
            item=dict(filename=stem+'.mp4',variant=variant,filename_reference=int(stem.rsplit('_',1)[1]),
                v3=int(oldevents[-1]['count']) if oldevents else 0,strong_proposals=len(strong),
                channel_proposals=dict(Counter(e['channel'] for e in proposals)),count=int(events[-1]['count']) if events else 0,
                reasons=dict(Counter(e['reason'] for e in events)),gaits=dict(Counter(e['gait'] for e in events if e['reason'].startswith('count_'))),
                weak_additions=[e for e in events if e['reason']=='count_supported_weak'],
                rejected_strong=[e for e in events if e['strong_peak_ms']!='-1' and e['reason'].startswith('reject')],
                strong_channel_matches_v3=True)
            rows.append(item)
            print(variant,stem,'v3',item['v3'],'new',item['count'],'strong',len(strong),'reasons',item['reasons'],flush=True)
    (out/(args.group+'-results.json')).write_text(json.dumps(dict(group=args.group,rows=rows),ensure_ascii=False,indent=2),encoding='utf-8')
    for n,h in lock['sources'].items():assert sha(ROOT/'java'/n if n.endswith('.java') else ROOT/n)==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']


if __name__=='__main__':main()
