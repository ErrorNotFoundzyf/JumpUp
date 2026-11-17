"""Observe the fixed baseline and locate candidate missed intervals; do not tune it."""
from pathlib import Path
from collections import Counter
import csv
import hashlib
import json
import statistics
import subprocess

ROOT = Path(__file__).resolve().parent
BASE = ROOT / "reports/2026-11-16-baseline"
OUT = ROOT / "reports/2026-11-16-diagnosis"
APP = ROOT.parent / "android-counter"


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    baseline = json.loads((BASE / "results.json").read_text(encoding="utf-8"))
    source = APP / "app/src/main/java/cn/family/jumpcounter/JumpCounter.kt"
    assert hashlib.sha256(source.read_bytes()).hexdigest() == baseline["counter_sha256"]
    cls = next((APP / "app/build/intermediates/built_in_kotlinc/debug").rglob("JumpCounter.class"))
    classes = cls.parents[3]
    stdlib = next((APP / ".gradle-user-home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib").rglob("kotlin-stdlib-*.jar"))
    java = Path("E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin/java.exe")
    cases = []
    for case in baseline["rows"]:
        if case["model"] != "full" or case["sensitivity"] != "sensitive":
            continue
        folder = OUT / Path(case["filename"]).stem
        target = folder / "counter-states.csv"
        folder.mkdir(exist_ok=True)
        if not target.exists():
            run = subprocess.run([str(java), "-Dfile.encoding=UTF-8", "--class-path", f"{classes};{stdlib}",
                str(ROOT / "TraceCounter.java"), str(BASE / "full" / folder.name / "frames-sensitive.csv"), str(target)],
                capture_output=True, text=True, encoding="utf-8")
            if run.returncode:
                raise RuntimeError(run.stdout + run.stderr)
        with target.open(encoding="utf-8") as f:
            rows = list(csv.DictReader(f))
        assert int(rows[-1]["count"]) == case["predicted_count"], "Tracing changed the baseline count"
        events = [int(r["t_ms"]) for r in rows if r["event"] == "true"]
        intervals = [(a,b,b-a) for a,b in zip(events,events[1:])]
        median = statistics.median([x[2] for x in intervals]) if intervals else None
        gaps = sorted([x for x in intervals if x[2] > median*1.6], key=lambda x:x[2], reverse=True)[:8] if median else []
        active = [r for r in rows if events and events[0] <= int(r["t_ms"]) <= events[-1]]
        timeouts = [int(r["t_ms"]) for r in active if r["reason"] == "cycle_timeout"]
        item = dict(filename=case["filename"], actual=case["actual_count"], predicted=case["predicted_count"],
            model="full", sensitivity="sensitive", event_times_ms=events,
            reasons_all_frames=dict(Counter(r["reason"] for r in rows)),
            active_range_ms=[events[0],events[-1]] if events else None,
            cycle_timeouts_during_counting_ms=timeouts, median_count_interval_ms=median,
            longest_internal_count_gaps_ms=gaps,
            note="Gaps and event timings are algorithm observations, not independently annotated true jumps.")
        cases.append(item)
        print(json.dumps({k:v for k,v in item.items() if k!='event_times_ms'}, ensure_ascii=False), flush=True)
    (OUT / "diagnosis.json").write_text(json.dumps(dict(counter_sha256=baseline["counter_sha256"],cases=cases),ensure_ascii=False,indent=2),encoding="utf-8")


if __name__ == "__main__":
    main()
