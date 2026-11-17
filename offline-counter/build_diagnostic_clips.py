"""Create local review copies from fixed baseline event traces; no counting changes."""
from pathlib import Path
from fractions import Fraction
import bisect
import csv
import json
import av
import cv2
import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "reports/2026-11-16-diagnosis"
WINDOWS = {"30s_110": (3.4,4.9), "30s_123": (4.6,6.4), "36s_100": (6.8,7.9), "60s_206": (39.9,41.1)}


def main():
    for stem,(start,end) in WINDOWS.items():
        target = OUT / stem
        with (target / "counter-states.csv").open(encoding="utf-8") as f:
            states=list(csv.DictReader(f))
        times=[int(r["t_ms"]) for r in states]
        selected=[]
        contacts=[]
        interval=(end-start)/15
        next_contact=start
        clip=target / "review-slow4x.mp4"
        with av.open(str(ROOT / "videos" / (stem+".mp4"))) as source, av.open(str(clip),"w") as output:
            stream=source.streams.video[0]
            output_rate=(stream.average_rate or Fraction(30,1))/4
            encode=output.add_stream("libx264",rate=output_rate)
            encode.width=360; encode.height=740; encode.pix_fmt="yuv420p"
            encode.options={"crf":"24","preset":"fast"}
            source.seek(int(start*1_000_000))
            frame_index=0
            for frame in source.decode(stream):
                t=frame.time
                if t is None or t<start: continue
                if t>end: break
                ms=round(t*1000)
                row=states[max(0,bisect.bisect_right(times,ms)-1)]
                rgb=frame.to_ndarray(format="rgb24")
                rgb=cv2.resize(rgb,(360,640),interpolation=cv2.INTER_AREA)
                canvas=np.zeros((740,360,3),dtype=np.uint8)
                canvas[100:]=rgb
                lines=[stem+" Full / sensitive",f"video {t:.3f}s | count {row['count']}",
                    f"stage {row['stage']} | {row['reason']}",
                    f"return {float(row['return_distance']):.4f} / need {float(row['return_required']):.4f}"]
                for j,line in enumerate(lines):
                    cv2.putText(canvas,line,(6,18+23*j),cv2.FONT_HERSHEY_SIMPLEX,.43,(240,240,240),1,cv2.LINE_AA)
                if row["event"]=="true": cv2.rectangle(canvas,(1,100),(358,738),(40,240,80),3)
                f=av.VideoFrame.from_ndarray(canvas,format="rgb24")
                f.pts=frame_index; f.time_base=1/output_rate
                for packet in encode.encode(f): output.mux(packet)
                frame_index+=1
                selected.append(dict(t_ms=ms,count=int(row["count"]),reason=row["reason"]))
                if t+1e-4>=next_contact and len(contacts)<16:
                    image=Image.fromarray(canvas)
                    image.thumbnail((180,370))
                    contacts.append(image)
                    next_contact+=interval
            for packet in encode.encode(): output.mux(packet)
        sheet=Image.new("RGB",(180*4,370*4),(235,235,235))
        for i,image in enumerate(contacts): sheet.paste(image,((i%4)*180,(i//4)*370))
        sheet.save(target / "review-contact.jpg")
        (target / "review-window.json").write_text(json.dumps(dict(source=stem+".mp4",start_s=start,end_s=end,
            slowed_by=4,audio="omitted in diagnostic copy only",source_untouched=True,frames=selected),indent=2),encoding="utf-8")
        print(stem,frame_index,"review frames",flush=True)


if __name__=="__main__": main()
