"""Deterministic feature checks: causality, normalization, missing evidence and time gaps."""
import copy
import math
from joint_features import compute_features


def frame(t):
    ps=[dict(x=.5,y=.5,visibility=1.,presence=1.) for _ in range(33)]
    for i in (11,12):ps[i]['y']=.25
    for i in (23,24):ps[i]['y']=.45
    for i in (27,28):ps[i]['y']=.78+.02*math.sin(t/200*math.pi*2)
    for i in (15,16):ps[i]['y']=.4
    return dict(t_ms=t,width=360,height=640,points=ps)


def equal(a,b):
    assert a.keys()==b.keys()
    for k in a:
        assert (math.isnan(a[k]) and math.isnan(b[k])) or math.isclose(a[k],b[k],abs_tol=1e-8), (k,a[k],b[k])


def run():
    history=[frame(t) for t in range(0,267,33)]
    a=compute_features(history,200,264)
    future=copy.deepcopy(history)
    for t in (300,333,366):
        x=frame(t);x['points'][27]['y']=.9;future.append(x)
    equal(a,compute_features(future,200,264))
    shifted=copy.deepcopy(history)
    for f in shifted:
        for p in f['points']:
            p['x']=.1+.7*p['x'];p['y']=.1+.7*p['y']
    equal(a,compute_features(shifted,200,264))
    missing=copy.deepcopy(history)
    for f in missing:f['points'][15]['visibility']=0
    b=compute_features(missing,200,264)
    assert b['wrist_frames']==0 and math.isnan(b['left_hand_lift']) and b['foot_frames']==a['foot_frames']
    for f in missing:f['points'][27]['visibility']=0
    c=compute_features(missing,200,264)
    assert c['foot_frames']==0 and c['window_ms']==0
    gap=[]
    for t in (0,33,200,233):
        f=frame(t);f['points'][27]['y']+=.1;gap.append(f)
    assert compute_features(gap,200,233)['asym_high_ms']==33
    print('PASS 5 feature scenarios: future exclusion, scale/translation invariance, missing hands, missing feet, time gap')


if __name__=='__main__':run()
