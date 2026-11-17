"""Fixed current-APP baseline for the three newly supplied style/interruption videos.

Reuses the previous frozen packer and compiled-app replay helpers without editing them.
Full native + Full 20fps BEFORE inference, full files, desktop CPU; no algorithm changes.
"""
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor, as_completed
from collections import Counter
import csv
import hashlib
import json
import re
import shutil
import subprocess
import sys

import test_interrupted_v020 as previous

ROOT = Path(__file__).resolve().parent
APP = ROOT.parent / 'android-counter'
OUT = ROOT / 'reports/2026-11-17-three-styles-v020-baseline/run'
STEMS = ('30s_109(单脚）', '34s_100', '45s_61')
RATES = (0, 20)


def freeze():
    OUT.mkdir(parents=True, exist_ok=True)
    snapshots = OUT / 'source'
    snapshots.mkdir(exist_ok=True)
    files = [Path(__file__), ROOT / 'test_interrupted_v020.py', ROOT / 'extract_video.py',
             ROOT / 'extract_video_precise_sampling.py', ROOT / 'java/ReplayCurrentAppVideo.java']
    files += [APP / 'app/src/main/java/cn/family/jumpcounter' / name for name in (
        'LiveJumpCounter.kt', 'CounterTrace.kt', 'PoseEngine.kt', 'MainActivity.kt', 'TrainingSession.kt',
        'counter/AlternatingJumpCounterV3.java', 'counter/AdaptivePeakCounter.java')]
    last = json.loads((ROOT / 'reports/2026-11-17-interrupted-v020-baseline/run/freeze.json').read_text(encoding='utf-8'))
    for p in files[1:]:
        assert previous.sha(p) == last['sources'][p.name], f'Baseline source changed: {p.name}'
    lock = dict(sources={p.name: previous.sha(p) for p in files},
                videos={s: previous.sha(ROOT / 'videos' / (s + '.mp4')) for s in STEMS},
                model_sha256=previous.sha(APP / 'app/src/main/assets/pose_landmarker_full.task'),
                delivered_apk_sha256=previous.sha(ROOT.parent / 'deliverables/JumpCounter-v0.2.0-test.apk'),
                configuration=last['configuration'],
                references={s: int(re.search(r'_(\d+)', s).group(1)) for s in STEMS},
                label_scope='Filename totals are report-only references. Single-leg label explicit in filename; remaining styles reviewed from source frames.')
    assert lock['model_sha256'] == last['models']['full']
    assert lock['delivered_apk_sha256'] == last['delivered_apk_sha256']
    path = OUT / 'freeze.json'
    if path.exists():
        assert json.loads(path.read_text(encoding='utf-8')) == lock, 'Use new output directory for changed inputs/configuration'
    else:
        for p in files:
            shutil.copyfile(p, snapshots / p.name)
        path.write_text(json.dumps(lock, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    return lock, files


def evaluate(stem, fps, cp, lock):
    variant = 'full-native' if fps == 0 else f'full-{fps}fps'
    folder = OUT / variant / stem
    folder.mkdir(parents=True, exist_ok=True)
    pose = folder / 'pose'
    meta_path = pose / 'extraction.json'
    if not meta_path.exists():
        proc = subprocess.run([str(x) for x in (sys.executable, ROOT / 'extract_video_precise_sampling.py',
            ROOT / 'videos' / (stem + '.mp4'), '--out', pose, '--model', 'full', '--sample-fps', fps, '--max-side', 640)],
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        (folder / 'extraction.log').write_bytes(proc.stdout)
        if proc.returncode:
            raise RuntimeError(f'Extraction failed: {stem} {variant}; inspect extraction.log')
    meta = json.loads(meta_path.read_text(encoding='utf-8'))
    assert meta['source_sha256'] == lock['videos'][stem]
    assert meta['model_sha256'] == lock['model_sha256']
    assert meta['requested_sample_fps'] == fps and meta['model'] == 'pose_landmarker_full.task'
    assert meta['sampling_basis'] == 'fractional_source_pts_before_inference' and meta['max_side'] == 640
    info = previous.pack(pose, folder / 'input.csv')
    live = previous.run([previous.JDK / 'java.exe', '-cp', cp, 'ReplayCurrentAppVideo', folder / 'input.csv', folder / 'app-trace.csv'])
    diag = previous.run([previous.JDK / 'java.exe', '-cp', cp, 'EvaluateAlternatingCounterV3', folder / 'input.csv', folder / 'diagnostic'])
    (folder / 'counting.txt').write_text(live.stdout + diag.stdout, encoding='utf-8')
    states = previous.read(folder / 'diagnostic-states.csv')
    exported = previous.read(folder / 'app-trace.csv')
    app_frames = [r for r in exported if r['event'] == 'frame']
    assert len(states) == len(app_frames) == info['total_frames']
    assert all((a['t_ms'], a['count']) == (b['t_ms'], b['count']) for a, b in zip(states, app_frames))
    events = previous.read(folder / 'diagnostic-events.csv')
    proposals = previous.read(folder / 'diagnostic-proposals.csv')
    count = int(exported[-1]['count'])
    assert int(events[-1]['count']) == count
    result = dict(filename=stem + '.mp4', variant=variant, filename_reference=lock['references'][stem], count=count,
                  net_difference_from_filename_reference=count - lock['references'][stem],
                  source_duration_ms=meta['media_duration_ms'], source_nominal_fps=meta['source_nominal_fps'],
                  selected_frames=meta['selected_frames'], effective_input_fps=(len(app_frames)-1)*1000/(int(app_frames[-1]['t_ms'])-int(app_frames[0]['t_ms'])),
                  confidence=info, decisions=dict(Counter(e['reason'] for e in events)),
                  proposals=dict(Counter(p['channel'] for p in proposals)),
                  actual_compiled_app_and_diagnostic_match_every_frame=True,
                  input_sha256=previous.sha(folder / 'input.csv'), app_trace_sha256=previous.sha(folder / 'app-trace.csv'))
    (folder / 'result.json').write_text(json.dumps(result, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(f'{variant} {stem}: count={count}, filename_reference={result["filename_reference"]}, frames={len(app_frames)}', flush=True)
    return result


def main():
    lock, files = freeze()
    previous.OUT = OUT
    cp, compiled_hashes = previous.build()
    last = json.loads((ROOT / 'reports/2026-11-17-interrupted-v020-baseline/run/results.json').read_text(encoding='utf-8'))
    assert compiled_hashes == last['compiled_class_sha256'], 'Compiled APP classes changed since the previous baseline'
    print('Frozen three videos; actual compiled APP, pose model, and counting sources unchanged. Starting six configurations.', flush=True)
    results = []
    with ThreadPoolExecutor(max_workers=2) as pool:
        tasks = [pool.submit(evaluate, stem, fps, cp, lock) for fps in RATES for stem in STEMS]
        for task in as_completed(tasks):
            results.append(task.result())
    assert all(previous.sha(p) == lock['sources'][p.name] for p in files)
    assert all(previous.sha(ROOT / 'videos' / (s + '.mp4')) == h for s, h in lock['videos'].items())
    assert previous.sha(ROOT.parent / 'deliverables/JumpCounter-v0.2.0-test.apk') == lock['delivered_apk_sha256']
    report = dict(scope='Current APP fixed baseline only; no algorithm/model/APK changes; desktop CPU poses, full media timelines',
                  compiled_class_sha256=compiled_hashes, rows=sorted(results, key=lambda r: (r['filename'], r['variant'])),
                  integrity=dict(all_frozen_sources_unchanged=True, original_videos_unchanged=True,
                      delivered_apk_unchanged=True, actual_app_matches_diagnostics_every_frame_and_settlement=True))
    (OUT / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print('PASS: six configurations complete; original videos, model, APP sources and APK unchanged; all-frame replay agreement.', flush=True)


if __name__ == '__main__':
    main()
