"""Review copies only: baseline versus frozen local-peak candidate, with original pixels."""
from pathlib import Path
from fractions import Fraction
import bisect
import csv
import av
import cv2
import numpy as np

ROOT=Path(__file__).resolve().parent
EXPERIMENT=ROOT/"reports/2026-11-16-peak-experiment-v1"
CASES=[("30s_110","dev",3.4,4.9),("60s_206","holdout",39.9,41.1),("30s_123","holdout",33.,35.6)]


def main():
    for stem,group,start,end in CASES:
        folder=EXPERIMENT/group/stem
        with (folder/"fixed-events.csv").open(encoding="utf-8") as f: states=list(csv.DictReader(f))
        times=[int(r["t_ms"]) for r in states]
        count=0
        with av.open(str(ROOT/"videos"/(stem+".mp4"))) as source, av.open(str(folder/"comparison-slow4x.mp4"),"w") as output:
            stream=source.streams.video[0]
            rate=(stream.average_rate or Fraction(30,1))/4
            enc=output.add_stream("libx264",rate=rate)
            enc.width=360;enc.height=740;enc.pix_fmt="yuv420p";enc.options={"crf":"24","preset":"fast"}
            source.seek(int(start*1_000_000))
            for frame in source.decode(stream):
                if frame.time<start: continue
                if frame.time>end: break
                t=round(frame.time*1000)
                row=states[max(0,bisect.bisect_right(times,t)-1)]
                canvas=np.zeros((740,360,3),dtype=np.uint8)
                canvas[100:]=cv2.resize(frame.to_ndarray(format="rgb24"),(360,640),interpolation=cv2.INTER_AREA)
                texts=[stem+f" video {frame.time:.3f}s",f"Baseline {row['baseline_count']}  Candidate {row['candidate_count']}",
                    "Local fixed peak counter / offline",row["reason"]]
                for i,text in enumerate(texts): cv2.putText(canvas,text,(6,18+i*23),cv2.FONT_HERSHEY_SIMPLEX,.45,(240,240,240),1,cv2.LINE_AA)
                if row["event"]=="true": cv2.rectangle(canvas,(1,100),(358,738),(40,240,80),3)
                image=av.VideoFrame.from_ndarray(canvas,format="rgb24")
                image.pts=count;image.time_base=1/rate
                for packet in enc.encode(image):output.mux(packet)
                count+=1
            for packet in enc.encode(): output.mux(packet)
        print(stem,count,"review frames",flush=True)


if __name__=="__main__":main()
