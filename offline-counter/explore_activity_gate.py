"""Exploratory causal activity gates, separate from Android and frozen counters.

Tests whether current CSV features can suppress walking without damaging jump counts.
Phone round totals are evaluation-only; walking windows in those logs are unlabelled.
"""
from pathlib import Path
from collections import deque
import csv
import hashlib
import json
import math
import statistics

import numpy as np

ROOT = Path(__file__).resolve().parent
OLD = ROOT / 'reports/2026-11-16-alternating-counter-v3'
PHONE = ROOT / 'reports/2026-11-16-phone-overcount-audit'
OUT = ROOT / 'reports/2026-11-16-activity-gate-exploration-v1'
# Exploratory hypotheses, not thresholds accepted for deployment.
THRESHOLDS = (0.0, 0.004, 0.008)


def read(path):
    with path.open(encoding='utf-8') as f:
        return list(csv.DictReader(f))


def features(folder, prefix):
    rows = read(folder / 'input.csv')
    events = [e for e in read(folder / (prefix + '-events.csv')) if e['reason'].startswith('count_')]
    good = [r for r in rows if r['reliable'] == 'true' and r['feet_reliable'] == 'true']
    times = np.array([int(r['t_ms']) for r in good])
    feet = np.array([max(float(r['ankle_l']), float(r['ankle_r'])) for r in good])
    body = np.array([float(r['body_y']) for r in good])
    scales = np.array([float(r['scale']) for r in good])
    result = []
    for e in events:
        p, at = int(e['peak_ms']), int(e['decision_ms'])
        # Only information already received at the original decision time is used.
        mask = (times >= p - 200) & (times <= min(at, p + 180))
        t, lo, b = times[mask], feet[mask], body[mask]
        complete = len(t) >= 5 and t[-1] - t[0] >= 200 and p - t[0] >= 100 and t[-1] - p >= 80 and max(np.diff(t)) <= 150
        fa = ba = math.nan
        if complete:
            phase = (t - t[0]) / (t[-1] - t[0])
            foot_base = lo[0] + (lo[-1] - lo[0]) * phase
            body_base = b[0] + (b[-1] - b[0]) * phase
            near = abs(t - p) <= 100
            scale = float(np.median(scales[mask]))
            fa = float(max((foot_base - lo)[near]) / scale)
            ba = float(max((body_base - b)[near]) / scale)
        result.append(dict(peak=p, at=at, foot_arch=fa, body_arch=ba, complete=bool(complete), original_reason=e['reason']))
    return result


def stable(sequence):
    gaps = [b['peak'] - a['peak'] for a, b in zip(sequence, sequence[1:])]
    return bool(gaps) and min(gaps) >= 170 and max(gaps) <= 800 and max(gaps) / min(gaps) <= 1.5


def gate(events, threshold):
    """Three observed candidates to enter; keep one undecided until its next neighbour.

    An isolated ambiguous foot observation can pass between consistent observed hops.
    A break discards unsupported candidates. Never predicts a missing hop.
    """
    pending = deque()
    active = False
    accepted = []
    last_flight = -1
    emitted = set()
    decisions = []

    def flight(e):
        return e['complete'] and e['foot_arch'] > threshold and e['body_arch'] > 0.008

    def emit(e, now, reason):
        if e['peak'] in emitted:
            return
        emitted.add(e['peak'])
        accepted.append(e)
        decisions.append(dict(at=now, peak=e['peak'], reason=reason, count=len(accepted)))

    for e in events:
        if flight(e):
            last_flight = e['at']
        pending.append(e)
        if len(pending) < 3:
            continue
        group = list(pending)[-3:]
        positives = sum(flight(x) for x in group)
        # Missing feet are not fabricated. Permit a bounded ambiguous interval only in
        # an established, temporally consistent run; reliable flat feet do not get this grace.
        occluded = any(not x['complete'] for x in group)
        valid = stable(group) and (positives >= 2 or (active and occluded and e['at'] - last_flight <= 1500))
        if valid:
            if not active:
                for x in group:
                    emit(x, e['at'], 'observed_run_confirmed')
            else:
                emit(group[1], e['at'], 'consistent_neighbours')
            active = True
        else:
            active = False
        while len(pending) > 2:
            pending.popleft()
    # Boundary settlement uses already-observed complete candidates only.
    if active:
        for e in pending:
            if flight(e):
                emit(e, events[-1]['at'], 'confirmed_tail')
    accepted.sort(key=lambda e: e['peak'])
    return accepted, decisions


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / 'source.py').write_text(Path(__file__).read_text(encoding='utf-8'), encoding='utf-8')
    cases = [(str(p.parent.relative_to(OLD)), p.parent, 'candidate', None) for p in sorted(OLD.glob('*/*/input.csv'))]
    refs = {r['file']: r['manual_reference'] for r in json.loads((PHONE / 'summary.json').read_text(encoding='utf-8'))['rounds']}
    cases += [('phone/' + p.stem, PHONE / p.stem, 'baseline', refs[p.name]) for p in sorted((ROOT / 'test-csv').glob('*.csv'))]
    rows = []
    for name, folder, prefix, reference in cases:
        events = features(folder, prefix)
        for threshold in THRESHOLDS:
            accepted, decisions = gate(events, threshold)
            kept = {e['peak'] for e in accepted}
            row = dict(case=name, foot_arch_threshold=threshold, baseline=len(events), candidate=len(accepted), reference=reference,
                       removed_peaks=[e['peak'] for e in events if e['peak'] not in kept])
            rows.append(row)
            destination = OUT / str(threshold) / name
            destination.mkdir(parents=True, exist_ok=True)
            (destination / 'decisions.json').write_text(json.dumps(decisions, indent=2), encoding='utf-8')
        destination = OUT / 'features' / name
        destination.mkdir(parents=True, exist_ok=True)
        (destination / 'features.json').write_text(json.dumps(events, indent=2), encoding='utf-8')
    report = dict(scope='Exploration only; not wired into Android; mixed phone logs have round totals only, no walking-window truth',
                  source_sha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
                  parameters=dict(foot_arch_thresholds=THRESHOLDS, body_arch_threshold=.008, window=[-200, 180], enter_observed_candidates=3,
                                  maximum_interval=800, minimum_interval=170, maximum_interval_ratio=1.5, missing_feet_grace_ms=1500), rows=rows)
    (OUT / 'summary.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    for threshold in THRESHOLDS:
        subset = [r for r in rows if r['foot_arch_threshold'] == threshold]
        old = [r for r in subset if not r['case'].startswith('phone/')]
        print('threshold', threshold, 'unchanged historical', sum(r['baseline'] == r['candidate'] for r in old), '/35',
              'removed historical events', sum(r['baseline'] - r['candidate'] for r in old))
        for r in subset:
            if r['case'].startswith('phone/'):
                print(r['case'], 'baseline', r['baseline'], 'candidate', r['candidate'], 'reference', r['reference'])


if __name__ == '__main__':
    main()
