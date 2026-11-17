"""Whole-video baseline only. Filename suffixes are evaluation labels, not counter inputs."""
from __future__ import annotations
import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parent
APP = ROOT.parent / "android-counter"
COUNTER = APP / "app/src/main/java/cn/family/jumpcounter/JumpCounter.kt"
REPLAY = APP / "tools/replay-csv.ps1"


def digest(path):
    h = hashlib.sha256()
    with Path(path).open("rb") as f:
        for b in iter(lambda: f.read(1024 * 1024), b""):
            h.update(b)
    return h.hexdigest()


def run_case(video, model, root, frozen_hash, shell):
    match = re.fullmatch(r"\d+(?:\.\d+)?s_(\d+)", video.stem)
    if not match:
        raise ValueError(f"Unrecognised filename: {video.name}")
    actual = int(match.group(1))
    folder = root / model / video.stem
    folder.parent.mkdir(parents=True, exist_ok=True)
    report_path = folder / "extraction.json"
    if not report_path.exists():
        with (folder.parent / f"{video.stem}-extract.log").open("w", encoding="utf-8") as log:
            result = subprocess.run([sys.executable, str(ROOT / "extract_video.py"), str(video),
                "--out", str(folder), "--model", model, "--actual-count", str(actual)],
                stdout=log, stderr=subprocess.STDOUT)
        if result.returncode:
            raise RuntimeError(f"Extraction failed for {model}/{video.name}; see extract.log")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    if report["source_sha256"] != digest(video) or report["counter_source_sha256"] != frozen_hash:
        raise RuntimeError("Existing extraction does not match frozen sources")
    if report["requested_sample_fps"] != 0 or report["model"] != f"pose_landmarker_{model}.task":
        raise RuntimeError("Wrong extraction configuration")
    rows = []
    original = (folder / "frames.csv").read_text(encoding="utf-8-sig")
    for sensitivity in ("standard", "sensitive"):
        trace = folder / ("frames.csv" if sensitivity == "standard" else "frames-sensitive.csv")
        if sensitivity == "sensitive":
            trace.write_text(original.replace("sensitivity=标准灵敏度", "sensitivity=更灵敏"), encoding="utf-8-sig")
        result = subprocess.run([shell, "-NoProfile", "-File", str(REPLAY), "-CsvPath", str(trace)],
            capture_output=True, encoding="utf-8", errors="replace")
        (folder / f"counting-{sensitivity}.txt").write_text(result.stdout + result.stderr, encoding="utf-8")
        if result.returncode:
            raise RuntimeError(f"Replay failed for {model}/{video.name}/{sensitivity}")
        count = re.search(r"replayed_bounce_v2=(\d+)", result.stdout)
        if not count:
            raise RuntimeError("Replay returned no count")
        predicted = int(count.group(1))
        rows.append(dict(filename=video.name, model=model, sensitivity=sensitivity,
            actual_count=actual, predicted_count=predicted, difference=predicted-actual,
            absolute_error=abs(predicted-actual), media_duration_ms=report["media_duration_ms"],
            source_fps=report["source_nominal_fps"], frames=report["selected_frames"],
            unreliable_frames=report["unreliable_frames"], unreliable_fraction=report["unreliable_fraction"],
            unreliable_reasons=report["unreliable_reasons"], mean_inference_ms=report["mean_inference_ms"],
            report_directory=str(folder.relative_to(ROOT)), model_sha256=report["model_sha256"],
            video_sha256=report["source_sha256"]))
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", required=True)
    parser.add_argument("--workers", type=int, default=2)
    args = parser.parse_args()
    folder = Path(args.out).resolve()
    folder.mkdir(parents=True, exist_ok=True)
    videos = sorted((ROOT / "videos").glob("*.mp4"))
    if not videos:
        raise ValueError("No input videos")
    shell = shutil.which("pwsh") or shutil.which("powershell")
    if not shell:
        raise ValueError("PowerShell not found")
    frozen_hash = digest(COUNTER)
    (folder / "baseline-counter.kt.txt").write_bytes(COUNTER.read_bytes())
    started = time.time()
    rows, errors = [], []
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = {pool.submit(run_case, v, m, folder, frozen_hash, shell): (v.name, m)
                   for v in videos for m in ("full", "lite")}
        for future in as_completed(futures):
            name, model = futures[future]
            try:
                new = future.result()
                rows.extend(new)
                print(f"DONE {name} {model}: " + ", ".join(f"{r['sensitivity']}={r['predicted_count']}/{r['actual_count']}" for r in new), flush=True)
            except Exception as e:
                error = dict(filename=name, model=model, error=str(e))
                errors.append(error)
                print("ERROR " + json.dumps(error, ensure_ascii=False), flush=True)
            (folder / "results.json").write_text(json.dumps(dict(status="running", counter_sha256=frozen_hash,
                rows=sorted(rows, key=lambda r:(r["filename"],r["model"],r["sensitivity"])), errors=errors), ensure_ascii=False, indent=2), encoding="utf-8")
    if digest(COUNTER) != frozen_hash:
        raise RuntimeError("Counter source changed during baseline")
    report = dict(status="complete" if not errors else "partial_failure", counter_sha256=frozen_hash,
        elapsed_seconds=time.time()-started, label_source="user-provided filename suffix, not independently recounted",
        evaluation="whole file, native media timestamps, no filename-duration truncation, CPU, max-side 640",
        rows=sorted(rows, key=lambda r:(r["filename"],r["model"],r["sensitivity"])), errors=errors)
    (folder / "results.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print("FINISHED " + str(folder / "results.json"), flush=True)
    if errors:
        sys.exit(1)


if __name__ == "__main__":
    main()
