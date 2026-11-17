from pathlib import Path
import bisect,csv,json
from joint_features import compute_features

ROOT=Path(__file__).resolve().parent
PEAK=ROOT/'reports/2026-11-16-peak-experiment-v1'
OUT=ROOT/'reports/2026-11-16-joint-experiment-v1'
GROUPS={'30s_110':'dev','30s_123':'holdout','36s_100':'regression','60s_206':'holdout'}


def run():
    OUT.mkdir(parents=True,exist_ok=True)
    for stem,group in GROUPS.items():
        poses=[json.loads(s) for s in (ROOT/'reports/2026-11-16-baseline/full'/stem/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
        ts=[r['t_ms'] for r in poses]
        with (PEAK/group/stem/'fixed-events.csv').open(encoding='utf-8') as f: events=[r for r in csv.DictReader(f) if r['event']=='true']
        rows=[]
        for e in events:
            t,p=int(e['t_ms']),int(e['peak_time_ms'])
            # Slice strictly at confirmation, even though this tool has the full file available.
            past=poses[bisect.bisect_left(ts,p-200):bisect.bisect_right(ts,t)]
            row=dict(t_ms=t,peak_ms=p,proposal_count=int(e['candidate_count']),**compute_features(past,p,t))
            rows.append(row)
        with (OUT/f'{stem}-features.csv').open('w',encoding='utf-8',newline='') as f:
            w=csv.DictWriter(f,fieldnames=list(rows[0]));w.writeheader();w.writerows(rows)
        if stem=='30s_123':
            print('Development: known tail and preceding active events')
            for r in rows[-10:]:print(json.dumps(r),flush=True)


if __name__=='__main__':run()
