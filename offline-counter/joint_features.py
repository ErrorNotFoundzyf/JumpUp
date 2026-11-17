"""Causal per-proposal diagnostics. No labels, video timers or filenames affect features."""
from __future__ import annotations
import math
import statistics


def median(xs): return statistics.median(xs) if xs else math.nan


def good(points,index):
    if len(points)!=33:return False
    p=points[index]
    return p.get('visibility',0)>=.55 and p.get('presence',0)>=.5 and .02<=p['x']<=.98 and .02<=p['y']<=.98


def correlation(a,b):
    if len(a)<3:return math.nan
    ma,mb=sum(a)/len(a),sum(b)/len(b)
    va=sum((x-ma)**2 for x in a);vb=sum((x-mb)**2 for x in b)
    if va<1e-12 or vb<1e-12:return math.nan
    return sum((x-ma)*(y-mb) for x,y in zip(a,b))/math.sqrt(va*vb)


def compute_features(history, peak_ms, confirmation_ms):
    """history must end at confirmation_ms. No observation after that time is used."""
    data=[x for x in history if peak_ms-200<=x['t_ms']<=confirmation_ms]
    records=[]
    for f in data:
        points=f['points']
        if not all(good(points,i) for i in (11,12,23,24,27,28)):continue
        hip=(points[23]['y']+points[24]['y'])/2
        shoulder=(points[11]['y']+points[12]['y'])/2
        dx=(points[23]['x']+points[24]['x']-points[11]['x']-points[12]['x'])/2*f['width']/f['height']
        scale=math.hypot(dx,hip-shoulder)
        if scale<.03:continue
        asym=abs((points[27]['y']-points[23]['y'])-(points[28]['y']-points[24]['y']))/scale
        wr=good(points,15) and good(points,16)
        records.append(dict(t=f['t_ms'],scale=scale,left=points[27]['y'],right=points[28]['y'],asym=asym,
            lh=(hip-points[15]['y'])/scale if wr else math.nan,
            rh=(hip-points[16]['y'])/scale if wr else math.nan,wr=wr))
    left_v=[];right_v=[]
    high_start=None;last_high=None;longest=0
    for x in records:
        if x['asym']>=.18:
            if high_start is None or x['t']-last_high>100:high_start=x['t']
            last_high=x['t'];longest=max(longest,x['t']-high_start)
        else:high_start=last_high=None
    for a,b in zip(records,records[1:]):
        dt=(b['t']-a['t'])/1000
        if not 0<dt<=.1:continue
        scale=(a['scale']+b['scale'])/2
        left_v.append((b['left']-a['left'])/dt/scale)
        right_v.append((b['right']-a['right'])/dt/scale)
    left_amp=max((r['left'] for r in records),default=0)-min((r['left'] for r in records),default=0)
    right_amp=max((r['right'] for r in records),default=0)-min((r['right'] for r in records),default=0)
    dominance=abs(left_amp-right_amp)/(left_amp+right_amp) if left_amp+right_amp>1e-9 else 0
    wrist=[r for r in records if r['wr']]
    growth=median([r['scale'] for r in records[-2:]])/median([r['scale'] for r in records[:2]])-1 if len(records)>=4 else math.nan
    return dict(foot_frames=len(records),window_ms=records[-1]['t']-records[0]['t'] if records else 0,
        asym_median=median([r['asym'] for r in records]),asym_high_ms=longest,
        foot_corr=correlation(left_v,right_v),foot_dominance=dominance,
        left_hand_lift=median([r['lh'] for r in wrist]),right_hand_lift=median([r['rh'] for r in wrist]),
        wrist_frames=len(wrist),scale_growth=growth,
        foot_amplitude_ratio=(left_amp+right_amp)/2/median([r['scale'] for r in records]) if records else math.nan)
