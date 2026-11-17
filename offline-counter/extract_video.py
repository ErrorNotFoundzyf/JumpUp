"""Extract video-file poses using media timestamps, for the app's Kotlin counter.

Select frames BEFORE pose inference to test how input sampling changes tracking.
No future frames or offline peak-finding are used by the counting core.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import os
from pathlib import Path
import time

ROOT = Path(__file__).resolve().parent
os.environ.setdefault("MPLCONFIGDIR", str(ROOT / ".mpl-cache"))

import av
import cv2
import mediapipe as mp
import numpy as np
from mediapipe.tasks.python import BaseOptions, vision

REQUIRED = (11, 12, 23, 24, 27, 28)
SENSITIVITIES = {"standard": "标准灵敏度", "sensitive": "更灵敏", "conservative": "更保守"}


class FrameSampler:
    def __init__(self, fps: float):
        if not math.isfinite(fps) or fps < 0:
            raise ValueError("Sample FPS must be >= 0; 0 means all frames")
        self.interval = 1000 / fps if fps else 0
        self.next_ms = 0.0

    def accept(self, timestamp: int) -> bool:
        if not self.interval:
            return True
        if timestamp + 1e-6 < self.next_ms:
            return False
        self.next_ms = (math.floor((timestamp + 1e-6) / self.interval) + 1) * self.interval
        return True


def body_metrics(points: list[dict], width: int, height: int):
    """Match the image-space calculations and confidence rules in PoseEngine.kt."""
    if len(points) != 33:
        return 0.0, 0.0, False, ["no_pose"]
    failures = []
    for i in REQUIRED:
        p = points[i]
        if p["visibility"] < .55 or p["presence"] < .5:
            failures.append(f"low_confidence_{i}")
        if not (.02 <= p["x"] <= .98 and .02 <= p["y"] <= .98):
            failures.append(f"outside_frame_{i}")
    hip = (points[23]["y"] + points[24]["y"]) / 2
    shoulder = (points[11]["y"] + points[12]["y"]) / 2
    dx = (points[23]["x"] + points[24]["x"] - points[11]["x"] - points[12]["x"]) / 2 * width / height
    return .7 * hip + .3 * shoulder, math.hypot(dx, hip - shoulder), not failures, failures


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def extract(args):
    source, out = Path(args.video).resolve(), Path(args.out).resolve()
    model = ROOT.parent / "android-counter/app/src/main/assets" / f"pose_landmarker_{args.model}.task"
    if not source.is_file() or not model.is_file():
        raise ValueError("Video and local model must exist")
    if args.max_side < 64 or args.actual_count is not None and args.actual_count < 0:
        raise ValueError("Invalid max-side or actual count")
    sampler = FrameSampler(args.sample_fps)
    if out.exists() and any(out.iterdir()):
        raise ValueError("Output directory is not empty; choose a new run directory")
    out.mkdir(parents=True, exist_ok=True)
    options = vision.PoseLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=str(model), delegate=BaseOptions.Delegate.CPU),
        running_mode=vision.RunningMode.VIDEO, num_poses=1,
        min_pose_detection_confidence=.5, min_pose_presence_confidence=.5, min_tracking_confidence=.5)
    decoded = selected = unreliable = duplicate_pts = 0
    first_time = None
    last_decoded = last_selected = -1
    total_inference = 0.0
    rotations = set()
    failure_counts = {}
    started = time.perf_counter()
    with av.open(str(source)) as container, vision.PoseLandmarker.create_from_options(options) as detector, \
            (out / "frames.csv").open("w", encoding="utf-8-sig", newline="") as trace, \
            (out / "landmarks.jsonl").open("w", encoding="utf-8") as poses:
        if not container.streams.video:
            raise ValueError("No video stream")
        stream = container.streams.video[0]
        rate = float(stream.average_rate) if stream.average_rate else None
        trace.write("# source=offline_video; predicted=unknown\n")
        trace.write(f"# actual={args.actual_count if args.actual_count is not None else 'unknown'}; sensitivity={SENSITIVITIES[args.sensitivity]}\n")
        trace.write(f"# model={model.name}; sample_fps={args.sample_fps}; timing=media_pts; SDK={mp.__version__}\n")
        writer = csv.writer(trace)
        writer.writerow(["elapsed_in_segment_ms", "body_y", "torso_scale", "reliable", "inference_ms", "count", "result_fps", "phase"])
        for index, frame in enumerate(container.decode(stream)):
            decoded += 1
            if frame.time is None:
                raise ValueError("Video frame has no timestamp; inspect timing before evaluating counts")
            if first_time is None:
                first_time = frame.time
            timestamp = round((frame.time - first_time) * 1000)
            if timestamp <= last_decoded:
                duplicate_pts += 1
                continue
            last_decoded = timestamp
            if not sampler.accept(timestamp):
                continue
            rotation = frame.rotation if args.rotate == "auto" else int(args.rotate)
            turns = round(rotation / 90)
            if abs(rotation - turns * 90) > 1:
                raise ValueError(f"Unsupported video display rotation: {rotation}")
            rotations.add(rotation)
            rgb = np.ascontiguousarray(np.rot90(frame.to_ndarray(format="rgb24"), turns))
            h, w = rgb.shape[:2]
            ratio = min(1, args.max_side / max(w, h))
            if ratio < 1:
                rgb = cv2.resize(rgb, (max(1, round(w * ratio)), max(1, round(h * ratio))), interpolation=cv2.INTER_AREA)
            if args.mirror:
                rgb = np.ascontiguousarray(rgb[:, ::-1])
            h, w = rgb.shape[:2]
            before = time.perf_counter()
            result = detector.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB, data=rgb), timestamp)
            elapsed = (time.perf_counter() - before) * 1000
            total_inference += elapsed
            pose = result.pose_landmarks[0] if result.pose_landmarks else []
            points = [dict(x=p.x, y=p.y, z=p.z, visibility=p.visibility or 0.0, presence=p.presence or 0.0) for p in pose]
            body_y, scale, reliable, failures = body_metrics(points, w, h)
            fps = 1000 / (timestamp - last_selected) if last_selected >= 0 else 0
            writer.writerow([timestamp, body_y, scale, str(reliable).lower(), round(elapsed, 3), 0, round(fps, 3), "offline_pose"])
            poses.write(json.dumps(dict(t_ms=timestamp, frame_index=index, width=w, height=h,
                reliable=reliable, failures=failures, points=points), ensure_ascii=False) + "\n")
            for reason in failures:
                failure_counts[reason] = failure_counts.get(reason, 0) + 1
            if not selected:
                from PIL import Image
                preview = rgb.copy()
                for p in points:
                    if p["visibility"] >= .55:
                        cv2.circle(preview, (round(p["x"] * w), round(p["y"] * h)), 3, (0, 230, 120), -1)
                Image.fromarray(preview).save(out / "first-frame.jpg")
            selected += 1
            unreliable += not reliable
            last_selected = timestamp
    if not selected:
        raise ValueError("No usable video frames")
    counter = ROOT.parent / "android-counter/app/src/main/java/cn/family/jumpcounter/JumpCounter.kt"
    report = dict(status="extracted_not_accuracy_validated", source=source.name, source_sha256=sha256(source),
        model=model.name, model_sha256=sha256(model), counter_source_sha256=sha256(counter),
        python_sdk=mp.__version__, pyav=av.__version__, delegate="CPU", max_side=args.max_side,
        requested_sample_fps=args.sample_fps, source_nominal_fps=rate, mirror=args.mirror,
        rotations_ccw=sorted(rotations), decoded_frames=decoded, selected_frames=selected,
        unreliable_frames=unreliable, unreliable_fraction=unreliable / selected,
        unreliable_reasons=failure_counts, duplicate_or_nonmonotonic_pts=duplicate_pts,
        media_duration_ms=last_decoded, mean_inference_ms=total_inference / selected,
        wall_seconds=time.perf_counter() - started, actual_count=args.actual_count,
        limitations=["Desktop CPU output/performance need not match Android GPU.",
                    "Uniform sampling does not reproduce all live camera frame drops.",
                    "Extraction success is not proof of counting accuracy."])
    (out / "extraction.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("video")
    parser.add_argument("--out", required=True)
    parser.add_argument("--model", choices=["full", "lite"], default="full")
    parser.add_argument("--sample-fps", type=float, default=0, help="0=all frames; select input frames before inference")
    parser.add_argument("--max-side", type=int, default=640)
    parser.add_argument("--rotate", choices=["auto", "0", "90", "180", "270"], default="auto", help="Counterclockwise; auto reads display matrix")
    parser.add_argument("--mirror", action="store_true")
    parser.add_argument("--actual-count", type=int)
    parser.add_argument("--sensitivity", choices=list(SENSITIVITIES), default="standard")
    extract(parser.parse_args())


if __name__ == "__main__":
    main()
