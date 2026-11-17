"""Read-only audit of the three supplied Android traces; does not alter the counter or APK.

References and mixed-style labels come from the user's messages, not CSV metadata.
Compiles the current Android Java counter and the frozen diagnostic evaluator unchanged.
"""
from pathlib import Path
from collections import Counter
import csv
import hashlib
import json
import statistics
import subprocess

ROOT = Path(__file__).resolve().parent
APP = ROOT.parent / 'android-counter'
OUT = ROOT / 'reports/2026-11-16-phone-overcount-audit'
JDK = Path('E:/Java/jdk-17/jdk-17.0.21.21-hotspot/bin')
REFERENCES = {
    'jump-test-1794835627244(1).csv': 64,
    'jump-test-1794835859920(1).csv': 44,
    'jump-test-1794836089625(1).csv': 75,
}


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def run(*args):
    return subprocess.run([str(x) for x in args], check=True, capture_output=True, text=True, encoding='utf-8').stdout.strip()


def read_csv(path):
    with path.open(encoding='utf-8') as f:
        return list(csv.DictReader(f))


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    classes = OUT / 'classes'
    classes.mkdir(exist_ok=True)
    sources = sorted((APP / 'app/src/main/java/cn/family/jumpcounter/counter').glob('*.java'))
    evaluator = ROOT / 'reports/2026-11-16-alternating-counter-v3/source/EvaluateAlternatingCounterV3.java'
    ported_evaluator = OUT / evaluator.name
    ported_evaluator.write_text('import cn.family.jumpcounter.counter.*;\n' + evaluator.read_text(encoding='utf-8'), encoding='utf-8')
    run(JDK / 'javac.exe', '-encoding', 'UTF-8', '-d', classes, *sources, ported_evaluator)
    summaries = []
    for filename, reference in REFERENCES.items():
        source = ROOT / 'test-csv' / filename
        lines = source.read_text(encoding='utf-8-sig').splitlines()
        rows = list(csv.DictReader(s for s in lines if not s.startswith('#')))
        frames = [r for r in rows if r['event'] == 'frame']
        assert [r['event'] for r in rows if r['event'] != 'frame'] == ['begin', 'end']
        assert {r['segment'] for r in rows} == {'1'}, 'This audit expects the supplied single-segment rounds'
        folder = OUT / source.stem
        folder.mkdir(exist_ok=True)
        inp = folder / 'input.csv'
        keys = ('t_ms', 'body_y', 'scale', 'body_reliable', 'hip_l', 'hip_r', 'ankle_l', 'ankle_r', 'feet_reliable')
        with inp.open('w', encoding='utf-8', newline='') as f:
            writer = csv.writer(f)
            writer.writerow(['t_ms', 'body_y', 'scale', 'reliable', 'hip_l', 'hip_r', 'ankle_l', 'ankle_r', 'feet_reliable'])
            writer.writerows([row[k] for k in keys] for row in frames)
        result = run(JDK / 'java.exe', '-cp', classes, 'EvaluateAlternatingCounterV3', inp, folder / 'baseline')
        (folder / 'run.txt').write_text(result + '\n', encoding='utf-8')
        states = read_csv(folder / 'baseline-states.csv')
        events = read_csv(folder / 'baseline-events.csv')
        proposals = read_csv(folder / 'baseline-proposals.csv')
        assert len(states) == len(frames)
        assert all((a['t_ms'], a['count']) == (b['t_ms'], b['count']) for a, b in zip(frames, states))
        predicted = int(rows[-1]['count'])
        assert int(events[-1]['count']) == predicted
        accepted = [e for e in events if e['reason'].startswith('count_')]
        gaps = [int(b['peak_ms']) - int(a['peak_ms']) for a, b in zip(accepted, accepted[1:])]
        intervals = [int(b['t_ms']) - int(a['t_ms']) for a, b in zip(frames, frames[1:])]
        summary = {
            'file': filename, 'input_sha256': sha(source), 'manual_reference': reference,
            'reference_source': 'User-supplied round total; not per-jump video annotations',
            'jump_style': 'Mixed synchronous and alternating, confirmed by user',
            'interruption_windows': 'Not annotated; do not infer valid/invalid events from target total',
            'metadata': [s for s in lines if s.startswith('#')],
            'frames': len(frames), 'predicted': predicted, 'signed_difference': predicted - reference,
            'all_logged_frame_counts_and_final_count_match': True,
            'proposals': dict(Counter(p['channel'] for p in proposals)),
            'decisions': dict(Counter(e['reason'] for e in events)),
            'accepted_channels': dict(Counter(e['channels'] for e in accepted)),
            'diagnostic_gaits': dict(Counter(e['gait'] for e in accepted)),
            'body_invalid_frames': sum(r['body_reliable'] != 'true' for r in frames),
            'body_valid_feet_uncertain_frames': sum(r['body_reliable'] == 'true' and r['feet_reliable'] != 'true' for r in frames),
            'effective_results_per_second': (len(frames)-1)*1000 / (int(frames[-1]['t_ms'])-int(frames[0]['t_ms'])),
            'sample_interval_ms': {'median': statistics.median(intervals), 'max': max(intervals)},
            'accepted_peak_interval_ms': {'min': min(gaps), 'median': statistics.median(gaps), 'max': max(gaps)},
            'weak_only_accepted_peaks_ms': [int(e['peak_ms']) for e in accepted if e['reason'] == 'count_supported_weak'],
            'accepted_without_foot_support': [int(e['peak_ms']) for e in accepted if e['support'] == 'false'],
        }
        summaries.append(summary)
        print(json.dumps({k: summary[k] for k in ('file', 'manual_reference', 'predicted', 'signed_difference', 'proposals', 'decisions', 'effective_results_per_second', 'body_valid_feet_uncertain_frames')}, ensure_ascii=False))
    report = {
        'scope': 'Analysis only. Algorithm, APK and original CSV files unchanged. Totals do not label walking intervals.',
        'sources_sha256': {p.name: sha(p) for p in sources},
        'diagnostic_evaluator_sha256': sha(evaluator),
        'delivered_apk_sha256': sha(ROOT.parent / 'deliverables/JumpCounter-v0.2.0-test.apk'),
        'rounds': summaries,
    }
    (OUT / 'summary.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    print('PASS: all three traces reproduce every logged frame count and final result; original data unchanged')


if __name__ == '__main__':
    main()
