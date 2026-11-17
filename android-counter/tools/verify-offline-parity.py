"""Replay the *app's Java sources* against all frozen candidates, including every decision.

No inference or video decoding; this checks the Android port, not phone accuracy.
"""
from pathlib import Path
import csv
import hashlib
import json
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'android-counter'
FROZEN = ROOT / 'offline-counter/reports/2026-11-16-alternating-counter-v3'
OUT = APP / 'build/offline-parity'
JDK = Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin')


def run(*args):
    return subprocess.run([str(x) for x in args], check=True, capture_output=True, text=True, encoding='utf-8').stdout.strip()


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    sys.path.insert(0, str(ROOT / 'offline-counter'))
    from run_alternating_counter_v3 import parent, pose_folder, pack_independent
    classes = OUT / 'classes'
    classes.mkdir(parents=True, exist_ok=True)
    sources = list((APP / 'app/src/main/java/cn/family/jumpcounter/counter').glob('*.java'))
    for name in ('EvaluateAlternatingCounterV3.java', 'CheckAlternatingCounterV3.java'):
        path = OUT / name
        path.write_text('import cn.family.jumpcounter.counter.*;\n' + (FROZEN / 'source' / name).read_text(encoding='utf-8'), encoding='utf-8')
        sources.append(path)
    run(JDK / 'javac.exe', '-encoding', 'UTF-8', '-d', classes, *sources)
    checks = run(JDK / 'java.exe', '-cp', classes, 'CheckAlternatingCounterV3')
    print(checks)
    freeze = json.loads((FROZEN / 'freeze.json').read_text(encoding='utf-8'))
    rows = []
    for inp in sorted(FROZEN.glob('*/*/input.csv')):
        key = inp.parent.relative_to(FROZEN).as_posix()
        folder = OUT / key
        folder.mkdir(parents=True, exist_ok=True)
        variant, stem = key.split('/')
        # freeze.json hashes the predecessor's joint-confidence input, before independent
        # body/foot confidence is packed. Reproduce that packing and verify both inputs.
        original = parent(stem) / variant / stem / 'input.csv'
        assert sha(original) == freeze['input_sha256'][key], f'Predecessor input modified: {key}'
        assert sha(pose_folder(stem, variant) / 'landmarks.jsonl') == freeze['landmark_sha256'][key]
        repacked = folder / 'input-repacked.csv'
        pack_independent(stem, variant, original, repacked)
        assert sha(inp) == sha(repacked), f'Independent-confidence input modified: {key}'
        result = run(JDK / 'java.exe', '-cp', classes, 'EvaluateAlternatingCounterV3', inp, folder / 'app')
        for suffix in ('events', 'proposals', 'states', 'strict-reference'):
            actual = (folder / f'app-{suffix}.csv').read_text(encoding='utf-8')
            expected = (inp.parent / f'candidate-{suffix}.csv').read_text(encoding='utf-8')
            assert actual == expected, f'{key}: {suffix} differs from frozen decisions'
        rows.append({'case': key, 'result': result, 'all_decisions_match': True})
    assert len(rows) == 35
    boundaries = []
    for inp in sorted((FROZEN / 'boundary-probes').glob('prefix-*.csv')):
        if inp.stem.endswith(('-events', '-states', '-proposals', '-strict-reference')):
            continue
        result = run(JDK / 'java.exe', '-cp', classes, 'EvaluateAlternatingCounterV3', inp, OUT / inp.stem)
        cutoff = int(inp.stem.split('-')[1])
        expected = {7700: 12, 35200: 128}[cutoff]
        assert result.endswith(f'combined={expected}'), result
        boundaries.append({'cutoff_ms': cutoff, 'expected': expected, 'result': result})
    report = {'synthetic': checks, 'sources_sha256': {p.name: sha(p) for p in sources[:2]},
              'matrix': rows, 'boundary_probes': boundaries,
              'scope': 'Java port parity on frozen samples; not on-device accuracy validation'}
    (OUT / 'summary.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print(f'PASS: {len(rows)}/35 exact per-frame states, proposals and decisions; {len(boundaries)} cutoff probes')
    print(OUT / 'summary.json')


if __name__ == '__main__':
    main()
