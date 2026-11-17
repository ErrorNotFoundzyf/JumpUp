"""Frozen current-APP baseline on two new interruption/restart videos. No tuning.

Full native frames and Full 20 fps selected BEFORE inference. Desktop CPU inference;
the counter is the actual compiled Android Java/Kotlin implementation.
"""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor, as_completed
from collections import Counter
import csv
import hashlib
import json
import shutil
import subprocess
import sys

import numpy as np

ROOT = Path(__file__).resolve().parent
APP = ROOT.parent / 'android-counter'
OUT = ROOT / 'reports/2026-11-17-interrupted-v020-baseline/run'
JDK = Path(shutil.which('javac.exe') or 'E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin/javac.exe').parent
STEMS = ('59s_99', '60s_162')
RATES = (0, 20)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path):
    with path.open(encoding='utf-8-sig') as f:
        return list(csv.DictReader(line for line in f if not line.startswith('#')))


def run(args, **kwargs):
    return subprocess.run([str(x) for x in args], check=True, capture_output=True, text=True, encoding='utf-8', **kwargs)


def build():
    kt = next((APP / 'app/build/intermediates/built_in_kotlinc/debug').rglob('LiveJumpCounter.class'))
    kt_root = kt.parents[3]
    jv = next((APP / 'app/build/intermediates/javac/debug').rglob('AlternatingJumpCounterV3.class'))
    jv_root = jv.parents[4]
    stdlib = next((APP / '.gradle-user-home/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib').rglob('kotlin-stdlib-*.jar'))
    classpath = ';'.join(str(p) for p in (kt_root, jv_root, stdlib))
    classes = OUT / 'classes'
    classes.mkdir(parents=True, exist_ok=True)
    run([JDK / 'javac.exe', '--release', '17', '-encoding', 'UTF-8', '-cp', classpath, '-d', classes, ROOT / 'java/ReplayCurrentAppVideo.java'])
    diagnostic = OUT / 'source/EvaluateAlternatingCounterV3.java'
    original = ROOT / 'reports/2026-11-16-alternating-counter-v3/source/EvaluateAlternatingCounterV3.java'
    diagnostic.write_text('import cn.family.jumpcounter.counter.*;\n' + original.read_text(encoding='utf-8'), encoding='utf-8')
    run([JDK / 'javac.exe', '--release', '17', '-encoding', 'UTF-8', '-cp', classpath, '-d', classes, diagnostic])
    return classpath + ';' + str(classes), {str(p.relative_to(APP)): sha(p) for p in (
        kt, jv, kt_root / 'cn/family/jumpcounter/CounterTrace.class',
        jv_root / 'cn/family/jumpcounter/counter/AdaptivePeakCounter.class')}


def freeze():
    OUT.mkdir(parents=True, exist_ok=True)
    source = OUT / 'source'
    source.mkdir(exist_ok=True)
    files = [Path(__file__), ROOT / 'extract_video.py', ROOT / 'extract_video_precise_sampling.py',
             ROOT / 'java/ReplayCurrentAppVideo.java']
    files += [APP / 'app/src/main/java/cn/family/jumpcounter' / name for name in (
        'LiveJumpCounter.kt', 'CounterTrace.kt', 'PoseEngine.kt', 'MainActivity.kt', 'TrainingSession.kt',
        'counter/AlternatingJumpCounterV3.java', 'counter/AdaptivePeakCounter.java')]
    lock = dict(sources={p.name: sha(p) for p in files},
                videos={s: sha(ROOT / 'videos' / (s + '.mp4')) for s in STEMS},
                models={'full': sha(APP / 'app/src/main/assets/pose_landmarker_full.task')},
                delivered_apk_sha256=sha(ROOT.parent / 'deliverables/JumpCounter-v0.2.0-test.apk'),
                configuration=dict(model='full', delegate='CPU', input_fps=[0, 20], max_side=640,
                    input_sampling='fractional_source_pts_before_inference',
                    counting='compiled_Android_LiveJumpCounter_full_file_single_active_segment',
                    confidence='independent_body_feet_as_in_PoseEngine',
                    body_arithmetic='float32_coordinate_sums_as_in_Android_then_double_metrics',
                    initial_mode='same_as_app_unknown', preparation_or_filename_cutoff=False,
                    not_android_camera_gpu_replay=True))
    path = OUT / 'freeze.json'
    if path.exists():
        assert json.loads(path.read_text(encoding='utf-8')) == lock, 'Use new output directory for changed inputs/source'
    else:
        for p in files:
            shutil.copyfile(p, source / p.name)
        path.write_text(json.dumps(lock, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    return lock


def pack(pose, target):
    total = invalid_body = invalid_feet = 0
    max_body_delta = 0.0
    def good(points, i):
        return len(points) == 33 and points[i]['visibility'] >= float(np.float32(.55)) and points[i]['presence'] >= .5 and \
            float(np.float32(.02)) <= points[i]['x'] <= float(np.float32(.98)) and float(np.float32(.02)) <= points[i]['y'] <= float(np.float32(.98))
    with target.open('w', encoding='utf-8', newline='') as f:
        w = csv.writer(f)
        w.writerow(['t_ms', 'body_y', 'scale', 'reliable', 'hip_l', 'hip_r', 'ankle_l', 'ankle_r', 'feet_reliable'])
        for line in (pose / 'landmarks.jsonl').read_text(encoding='utf-8').splitlines():
            row = json.loads(line)
            ps = row['points']
            body = all(good(ps, i) for i in (11, 12, 23, 24))
            feet = all(good(ps, i) for i in (27, 28))
            total += 1; invalid_body += not body; invalid_feet += not feet
            by = scale = 0.0
            if len(ps) == 33:
                hip = float(np.float32(ps[23]['y']) + np.float32(ps[24]['y'])) / 2.0
                shoulder = float(np.float32(ps[11]['y']) + np.float32(ps[12]['y'])) / 2.0
                dx_sum = np.float32(ps[23]['x']) + np.float32(ps[24]['x']) - np.float32(ps[11]['x']) - np.float32(ps[12]['x'])
                dx = float(dx_sum) / 2.0 * row['width'] / row['height']
                by = .7 * hip + .3 * shoulder
                scale = float(np.hypot(dx, hip - shoulder))
                old_by = .7 * (ps[23]['y'] + ps[24]['y']) / 2 + .3 * (ps[11]['y'] + ps[12]['y']) / 2
                max_body_delta = max(max_body_delta, abs(by - old_by))
            w.writerow([row['t_ms'], by, scale, str(body).lower(), *(ps[i]['y'] if len(ps) == 33 else 0 for i in (23, 24, 27, 28)), str(feet).lower()])
    return dict(total_frames=total, invalid_body=invalid_body, invalid_feet=invalid_feet,
                max_body_arithmetic_difference_from_previous_extractor=max_body_delta)


def evaluate(stem, fps, cp):
    variant = 'full-native' if fps == 0 else f'full-{fps}fps'
    folder = OUT / variant / stem
    folder.mkdir(parents=True, exist_ok=True)
    pose = folder / 'pose'
    meta_path = pose / 'extraction.json'
    if not meta_path.exists():
        cmd = [sys.executable, ROOT / 'extract_video_precise_sampling.py', ROOT / 'videos' / (stem + '.mp4'),
               '--out', pose, '--model', 'full', '--sample-fps', fps, '--max-side', 640]
        proc = subprocess.run([str(x) for x in cmd], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        (folder / 'extraction.log').write_bytes(proc.stdout)
        if proc.returncode:
            raise RuntimeError(f'Extraction failed: {stem} {variant}; see extraction.log')
    meta = json.loads(meta_path.read_text(encoding='utf-8'))
    assert meta['source_sha256'] == sha(ROOT / 'videos' / (stem + '.mp4'))
    assert meta['requested_sample_fps'] == fps and meta['model'] == 'pose_landmarker_full.task'
    assert meta['model_sha256'] == sha(APP / 'app/src/main/assets/pose_landmarker_full.task')
    assert meta['sampling_basis'] == 'fractional_source_pts_before_inference' and meta['max_side'] == 640
    info = pack(pose, folder / 'input.csv')
    live = run([JDK / 'java.exe', '-cp', cp, 'ReplayCurrentAppVideo', folder / 'input.csv', folder / 'app-trace.csv'])
    diag = run([JDK / 'java.exe', '-cp', cp, 'EvaluateAlternatingCounterV3', folder / 'input.csv', folder / 'diagnostic'])
    (folder / 'counting.txt').write_text(live.stdout + diag.stdout, encoding='utf-8')
    states = read(folder / 'diagnostic-states.csv')
    exported = read(folder / 'app-trace.csv')
    app_frames = [r for r in exported if r['event'] == 'frame']
    assert len(states) == len(app_frames) == info['total_frames']
    assert all((a['t_ms'], a['count']) == (b['t_ms'], b['count']) for a, b in zip(states, app_frames))
    events = read(folder / 'diagnostic-events.csv')
    proposals = read(folder / 'diagnostic-proposals.csv')
    count = int(exported[-1]['count'])
    assert int(events[-1]['count']) == count
    result = dict(filename=stem + '.mp4', variant=variant, filename_reference=int(stem.split('_')[-1]), count=count,
                  net_difference_from_filename_reference=count - int(stem.split('_')[-1]),
                  source_duration_ms=meta['media_duration_ms'], source_nominal_fps=meta['source_nominal_fps'],
                  selected_frames=meta['selected_frames'], effective_input_fps=(len(app_frames)-1)*1000/(int(app_frames[-1]['t_ms'])-int(app_frames[0]['t_ms'])),
                  confidence=info, decisions=dict(Counter(e['reason'] for e in events)),
                  proposals=dict(Counter(p['channel'] for p in proposals)),
                  actual_compiled_app_and_diagnostic_match_every_frame=True,
                  input_sha256=sha(folder / 'input.csv'), app_trace_sha256=sha(folder / 'app-trace.csv'))
    (folder / 'result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(f'{variant} {stem}: count={count}, filename_reference={result["filename_reference"]}, frames={len(app_frames)}', flush=True)
    return result


def main():
    lock = freeze()
    cp, compiled_hashes = build()
    print('Frozen 0.2.0 sources, actual compiled classes, models and both videos. Starting four configurations.', flush=True)
    results = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        tasks = [pool.submit(evaluate, stem, fps, cp) for fps in RATES for stem in STEMS]
        for task in as_completed(tasks):
            results.append(task.result())
    for name, digest in lock['sources'].items():
        assert sha(OUT / 'source' / name) == digest
    assert sha(APP / 'app/src/main/java/cn/family/jumpcounter/counter/AlternatingJumpCounterV3.java') == lock['sources']['AlternatingJumpCounterV3.java']
    report = dict(scope='Current APP counting baseline only; no algorithm/model/APK changes; full files; desktop CPU poses',
                  compiled_class_sha256=compiled_hashes, rows=sorted(results, key=lambda r: (r['filename'], r['variant'])))
    (OUT / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print('PASS: four complete configurations; compiled live app counter and diagnostics agree on every frame and settlement.', flush=True)


if __name__ == '__main__':
    main()
