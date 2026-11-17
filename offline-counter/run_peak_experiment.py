"""Reproducible, isolated candidate comparison. No Android source is rewritten."""
from pathlib import Path
import argparse
import csv
import hashlib
import json
import shutil
import subprocess

ROOT=Path(__file__).resolve().parent
APP=ROOT.parent/"android-counter"
BASE=ROOT/"reports/2026-11-16-baseline"
GROUPS={"dev":["30s_110.mp4"],"regression":["36s_100.mp4"],"holdout":["30s_123.mp4","60s_206.mp4"]}


def sha(path): return hashlib.sha256(path.read_bytes()).hexdigest()


def run(args):
    output=Path(args.out).resolve()
    output.mkdir(parents=True,exist_ok=True)
    baseline=json.loads((BASE/"results.json").read_text(encoding="utf-8"))
    counter=APP/"app/src/main/java/cn/family/jumpcounter/JumpCounter.kt"
    assert sha(counter)==baseline["counter_sha256"]
    candidate=ROOT/"java/AdaptivePeakCounter.java"
    candidate_hash=sha(candidate)
    snapshot=output/"source"
    snapshot.mkdir(exist_ok=True)
    frozen=output/"freeze.json"
    if args.group=="holdout":
        lock=json.loads(frozen.read_text(encoding="utf-8"))
        assert lock["candidate_sha256"]==candidate_hash,"Candidate changed since freeze"
    # Keep later experiment classes out of this experiment's frozen source snapshot.
    for name in ("AdaptivePeakCounter.java","CheckPeakCounter.java","EvaluatePeakCounter.java"):
        path=ROOT/"java"/name
        dest=snapshot/path.name
        if dest.exists(): assert sha(dest)==sha(path),"Use a new experiment directory for changed code"
        else: shutil.copyfile(path,dest)
    classes=ROOT/"build/peak-counter"
    classes.mkdir(parents=True,exist_ok=True)
    baseline_cls=next((APP/"app/build/intermediates/built_in_kotlinc/debug").rglob("JumpCounter.class"))
    baseline_classes=baseline_cls.parents[3]
    stdlib=next((APP/".gradle-user-home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib").rglob("kotlin-stdlib-*.jar"))
    jdk=Path("E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin")
    classpath=f"{classes};{baseline_classes};{stdlib}"
    subprocess.run([str(jdk/"javac.exe"),"-encoding","UTF-8","--release","17","-cp",classpath,"-d",str(classes),
        *map(str,sorted(snapshot.glob("*.java")))],check=True)
    check=subprocess.run([str(jdk/"java.exe"),"-cp",classpath,"CheckPeakCounter"],capture_output=True,text=True,encoding="utf-8",check=True)
    (output/"synthetic-checks.txt").write_text(check.stdout+check.stderr,encoding="utf-8")
    rows=[]
    for filename in GROUPS[args.group]:
        reference=next(r for r in baseline["rows"] if r["filename"]==filename and r["model"]=="full" and r["sensitivity"]=="sensitive")
        for variant in ("fixed","adaptive"):
            folder=output/args.group/Path(filename).stem
            folder.mkdir(parents=True,exist_ok=True)
            trace=folder/f"{variant}-events.csv"
            run=subprocess.run([str(jdk/"java.exe"),"-Dfile.encoding=UTF-8","-cp",classpath,"EvaluatePeakCounter",
                str(BASE/"full"/Path(filename).stem/"frames-sensitive.csv"),str(trace),variant],capture_output=True,text=True,encoding="utf-8",check=True)
            (folder/f"{variant}-run.txt").write_text(run.stdout+run.stderr,encoding="utf-8")
            with trace.open(encoding="utf-8") as f: events=list(csv.DictReader(f))
            predicted=int(events[-1]["candidate_count"])
            assert int(events[-1]["baseline_count"])==reference["predicted_count"]
            item=dict(filename=filename,variant=variant,actual=reference["actual_count"],baseline=reference["predicted_count"],
                candidate=predicted,difference=predicted-reference["actual_count"],
                reasons=dict(__import__('collections').Counter(e["reason"] for e in events)),
                event_times_ms=[int(e["t_ms"]) for e in events if e["event"]=="true"])
            rows.append(item)
            print(filename,variant,"baseline",item["baseline"],"candidate",predicted,"label",item["actual"],flush=True)
    result=dict(group=args.group,candidate_sha256=candidate_hash,baseline_sha256=baseline["counter_sha256"],rows=rows)
    (output/f"{args.group}-results.json").write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding="utf-8")


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--out",required=True)
    p.add_argument("--group",choices=list(GROUPS),required=True)
    run(p.parse_args())
