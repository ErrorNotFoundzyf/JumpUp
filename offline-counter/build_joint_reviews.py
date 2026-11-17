"""Diagnostic copies with unmodified source pixels under a separate counter header."""
from pathlib import Path
from fractions import Fraction
import bisect
import csv
import json
import av
import cv2
import numpy as np

ROOT=Path(__file__).resolve().parent
OUT=ROOT/'reports/2026-11-16-joint-experiment-v1'
CASES=[('30s_123','dev',33.8,35.7),('60s_206','regression',3.4,4.7),
       ('30s_110','regression',3.4,4.9),('30s_123','dev',4.3,5.2,'first-proposal-slow4x.mp4')]


def read_events(stem,group):
    with (OUT/group/stem/'events.csv').open(encoding='utf-8') as f:return list(csv.DictReader(f))


def make_video(stem,group,start,end,name='comparison-slow4x.mp4'):
    events=read_events(stem,group);times=[int(r['t_ms']) for r in events]
    path=OUT/group/stem/name
    count=0
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as output:
        stream=source.streams.video[0];rate=(stream.average_rate or Fraction(30,1))/4
        enc=output.add_stream('libx264',rate=rate);enc.width=360;enc.height=780
        enc.pix_fmt='yuv420p';enc.options={'crf':'23','preset':'fast'}
        source.seek(int(start*1_000_000))
        for frame in source.decode(stream):
            if frame.time<start:continue
            if frame.time>end:break
            t=round(frame.time*1000);idx=bisect.bisect_right(times,t)-1
            row=events[idx] if idx>=0 else None
            canvas=np.zeros((780,360,3),dtype=np.uint8)
            canvas[140:]=cv2.resize(frame.to_ndarray(format='rgb24'),(360,640),interpolation=cv2.INTER_AREA)
            messages=[f'{stem}  source {frame.time:.3f}s',
                f"A body {row['proposal_count'] if row else 0}   B feet {row['feet_count'] if row else 0}",
                f"Conservative joint {row['joint_count'] if row else 0}",
                (row['feet_decision'] if row else 'No proposal yet'),
                'Original caption is reference only']
            for i,s in enumerate(messages):cv2.putText(canvas,s,(6,20+24*i),cv2.FONT_HERSHEY_SIMPLEX,.44,(245,245,245),1,cv2.LINE_AA)
            img=av.VideoFrame.from_ndarray(canvas,format='rgb24');img.pts=count;img.time_base=1/rate
            for packet in enc.encode(img):output.mux(packet)
            count+=1
        for packet in enc.encode():output.mux(packet)
    with av.open(str(path)) as c:
        decoded=sum(1 for _ in c.decode(video=0))
    assert count==decoded and decoded>0
    return dict(file=str(path.relative_to(OUT)),source_start_s=start,source_end_s=end,
                output_frames=count,decoded_frames=decoded,speed=.25,audio=False)


def contact(stem,group,times,name):
    poses=[json.loads(s) for s in (ROOT/'reports/2026-11-16-baseline/full'/stem/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
    pt=[x['t_ms'] for x in poses]
    events=read_events(stem,group);et=[int(r['t_ms']) for r in events]
    pictures=[]
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source:
        stream=source.streams.video[0]
        for target in times:
            source.seek(int(max(0,target-.1)*1_000_000));selected=None
            for frame in source.decode(stream):
                if frame.time>=target:
                    selected=frame;break
            assert selected is not None
            t=round(selected.time*1000)
            raw=selected.to_ndarray(format='rgb24');h,w=raw.shape[:2]
            # Crop to show hips and feet, preserving source aspect ratio.
            crop=raw[int(h*.43):int(h*.9),int(w*.2):int(w*.8)]
            image=cv2.resize(crop,(240,334),interpolation=cv2.INTER_AREA)
            panel=np.zeros((410,240,3),dtype=np.uint8);panel[76:]=image
            p=poses[max(0,bisect.bisect_right(pt,t)-1)]['points']
            idx=bisect.bisect_right(et,t)-1;row=events[idx] if idx>=0 else None
            desc=[f"Source {selected.time:.3f}s",f"A {row['proposal_count'] if row else 0}  B {row['feet_count'] if row else 0}",
                  f"ankles y {p[27]['y']:.3f} / {p[28]['y']:.3f}"]
            for i,s in enumerate(desc):cv2.putText(panel,s,(4,17+i*22),cv2.FONT_HERSHEY_SIMPLEX,.4,(245,245,245),1,cv2.LINE_AA)
            pictures.append(panel)
    canvas=np.concatenate([np.concatenate(pictures[i:i+4],axis=1) for i in range(0,len(pictures),4)],axis=0)
    assert cv2.imwrite(str(OUT/name),cv2.cvtColor(canvas,cv2.COLOR_RGB2BGR))


def main():
    checks=[make_video(*c) for c in CASES]
    contact('30s_123','dev',[34.3,34.433,34.567,34.667,34.767,34.8,34.9,35.,35.1,35.133,35.233,35.367],
            'walking-transition-contact.jpg')
    contact('60s_206','regression',[3.7,3.77,3.837,3.9,4.,4.071,4.137,4.2,4.27,4.338,4.404,4.47],
            'retained-uncertain-contact.jpg')
    contact('30s_123','dev',[4.433,4.5,4.567,4.633,4.667,4.733,4.8,4.833,4.9,4.967,5.,5.067],
            'first-proposal-contact.jpg')
    (OUT/'review-checks.json').write_text(json.dumps(checks,ensure_ascii=False,indent=2),encoding='utf-8')
    for r in checks:print(r,flush=True)


if __name__=='__main__':main()
