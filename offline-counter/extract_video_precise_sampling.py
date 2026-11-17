"""Use original fractional media PTS for frame selection, integer ms only for inference.

The original extractor is unchanged. A decode-only pass maps its integer inference
timestamps back to source PTS, avoiding 15fps boundary errors from rounding.
"""
from pathlib import Path
import json
import sys
import av
import extract_video as engine


def exact_timeline(video):
    result={};first=None
    with av.open(str(video)) as c:
        for frame in c.decode(video=0):
            if frame.time is None:raise ValueError('Missing media PTS')
            if first is None:first=frame.time
            value=(frame.time-first)*1000
            result.setdefault(round(value),value)
    return result


def main():
    if len(sys.argv)<2:raise ValueError('video path is required')
    timeline=exact_timeline(Path(sys.argv[1]))
    original=engine.FrameSampler
    class PreciseSampler(original):
        def accept(self,timestamp):return super().accept(timeline[timestamp])
    engine.FrameSampler=PreciseSampler
    engine.main()
    out=Path(sys.argv[sys.argv.index('--out')+1])
    path=out/'extraction.json';report=json.loads(path.read_text(encoding='utf-8'))
    report['sampling_basis']='fractional_source_pts_before_inference'
    path.write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')


if __name__=='__main__':main()
