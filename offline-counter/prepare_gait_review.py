"""Original-frame event sheets for human review; no algorithm labels become truth."""
from pathlib import Path
import csv,json
import av,cv2,numpy as np

ROOT=Path(__file__).resolve().parent
OLD=ROOT/'reports/2026-11-16-added-samples-v3/full-native'
OUT=ROOT/'reports/2026-11-16-alternating-review';OUT.mkdir(exist_ok=True)


def source_frames(stem):
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as c:
        return [(round(f.time*1000),f.to_ndarray(format='rgb24')) for f in c.decode(video=0)]


def closest(frames,t):return min(frames,key=lambda x:abs(x[0]-t))


def event_pages(stem):
    with (OLD/stem/'guarded-proposals.csv').open() as f:events=[r for r in csv.DictReader(f) if r['channel']=='body']
    frames=source_frames(stem);panels=[];manifest=[]
    for i,e in enumerate(events,1):
        peak=int(e['peak_ms']);pictures=[];actual=[]
        for offset in (-100,0,100):
            t,raw=closest(frames,peak+offset);h,w=raw.shape[:2]
            # Entire person and rope; keep native aspect ratio, small review preview only.
            img=cv2.resize(raw,(144,256),interpolation=cv2.INTER_AREA)
            panel=np.zeros((282,144,3),np.uint8);panel[26:]=img
            cv2.putText(panel,f'{t/1000:.3f}s',(3,18),cv2.FONT_HERSHEY_SIMPLEX,.4,(245,245,245),1,cv2.LINE_AA)
            pictures.append(panel);actual.append(t)
        tile=np.zeros((310,432,3),np.uint8);tile[28:]=np.concatenate(pictures,axis=1)
        cv2.putText(tile,f'{stem} body proposal {i} peak {peak/1000:.3f}s',(4,21),cv2.FONT_HERSHEY_SIMPLEX,.43,(245,245,245),1,cv2.LINE_AA)
        panels.append(tile);manifest.append(dict(proposal=i,peak_ms=peak,review_frame_ms=actual))
    while len(panels)%8:panels.append(np.full_like(panels[0],255))
    folder=OUT/stem;folder.mkdir(exist_ok=True)
    for i in range(0,len(panels),8):
        grid=np.concatenate([np.concatenate(panels[j:j+2],axis=1) for j in range(i,i+8,2)],axis=0)
        cv2.imwrite(str(folder/f'events-{i//8+1:02}.jpg'),cv2.cvtColor(grid,cv2.COLOR_RGB2BGR))
    (folder/'events.json').write_text(json.dumps(manifest,indent=2),encoding='utf-8')
    print(stem,len(events),'proposals,',len(panels)//8,'pages',flush=True)


def dense(stem,start,end,name):
    frames=[x for x in source_frames(stem) if start<=x[0]<=end];panels=[]
    for t,raw in frames:
        h,w=raw.shape[:2];crop=raw[round(.38*h):round(.95*h),round(.15*w):round(.85*w)]
        img=cv2.resize(crop,(180,265),interpolation=cv2.INTER_AREA)
        tile=np.zeros((293,180,3),np.uint8);tile[28:]=img
        cv2.putText(tile,f'{t/1000:.3f}s',(4,20),cv2.FONT_HERSHEY_SIMPLEX,.45,(245,245,245),1,cv2.LINE_AA)
        panels.append(tile)
    while len(panels)%6:panels.append(np.full_like(panels[0],255))
    grid=np.concatenate([np.concatenate(panels[i:i+6],axis=1) for i in range(0,len(panels),6)],axis=0)
    cv2.imwrite(str(OUT/name),cv2.cvtColor(grid,cv2.COLOR_RGB2BGR))


if __name__=='__main__':
    for stem in ('10s_20','16s_40','16s_50'):event_pages(stem)
    dense('16s_40',12700,13480,'running40-gap-12.7-13.48.jpg')
    dense('16s_50',0,850,'running50-start.jpg')
    dense('16s_50',14900,16110,'running50-end.jpg')
