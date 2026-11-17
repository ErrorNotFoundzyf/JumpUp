"""Original-frame review and audit of fixed V3 on the three added samples."""
from pathlib import Path
from fractions import Fraction
from collections import Counter
import bisect
import csv
import json
import statistics
import av
import cv2
import numpy as np
from validate_combined_counter import ROOT,APP,sha,load_csv
from extract_video_precise_sampling import exact_timeline
from extract_video import FrameSampler

OUT=ROOT/'reports/2026-11-16-added-samples-v3'
STEMS=('10s_20','16s_40','16s_50')
ORDER=('full-native','lite-native','full-20fps','full-15fps','full-10fps')
LABELS={'full-native':'Full 原帧率≈30fps','lite-native':'Lite 原帧率≈30fps','full-20fps':'Full 20fps',
        'full-15fps':'Full 15fps','full-10fps':'Full 10fps'}


def audit(rows):
    lock=json.loads((OUT/'freeze.json').read_text(encoding='utf-8'));checks=[]
    timelines={s:exact_timeline(ROOT/'videos'/(s+'.mp4')) for s in STEMS}
    for r in rows:
        stem=Path(r['filename']).stem;folder=OUT/r['folder'];pose=folder/'pose'
        sampler=FrameSampler(r['requested_fps'])
        expected=[i for i,t in enumerate(timelines[stem].values()) if sampler.accept(t)]
        poses=[json.loads(line) for line in (pose/'landmarks.jsonl').read_text(encoding='utf-8').splitlines()]
        assert [x['frame_index'] for x in poses]==expected
        modes=[]
        for mode in ('control','assist','guarded'):
            events=load_csv(folder/(mode+'-events.csv'));count=0
            for e in events:
                count+=e['reason'].startswith('count_')
                assert count==int(e['count'])
                assert int(e['proposed_ms'])<=int(e['decision_ms'])
            assert count==r['modes'][mode]['count']
            body=[p for p in load_csv(folder/(mode+'-proposals.csv')) if p['channel']=='body']
            assert len(body)==r['body_raw_count']
            modes.append([(x['t_ms'],x['peak_ms'],x['old_gate']) for x in body])
        assert modes[0]==modes[1]==modes[2]
        for n,h in r['input_sha256'].items():assert sha(pose/n)==h
        checks.append(dict(filename=r['filename'],variant=r['variant'],selected_source_indices_match=True,
            body_and_gate_equal_across_modes=True,count_arithmetic_valid=True,decisions_sha256=sha(folder/'guarded-events.csv')))
    for n,h in lock['sources'].items():
        p=ROOT/'java'/n if n.endswith('.java') else ROOT/n
        assert sha(p)==h and sha(OUT/'source'/n)==h
    for s,h in lock['videos'].items():assert sha(ROOT/'videos'/(s+'.mp4'))==h
    for m,h in lock['models'].items():assert sha(APP/'app/src/main/assets'/f'pose_landmarker_{m}.task')==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    result=dict(configurations=len(rows),all_complete=len(rows)==15,sources_models_videos_and_app_unchanged=True,cases=checks)
    (OUT/'integrity-checks.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')


def evidence():
    data={}
    for stem in STEMS:
        folder=OUT/'full-native'/stem
        proposals=load_csv(folder/'guarded-proposals.csv');events=load_csv(folder/'guarded-events.csv')
        body=[p for p in proposals if p['channel']=='body']
        lowbody=[p for p in load_csv(OUT/'full-10fps'/stem/'guarded-proposals.csv') if p['channel']=='body']
        data[stem]=dict(first_body_proposal=body[0] if body else None,
            original_body_gate_counts=dict(Counter(p['old_gate'] for p in body)),
            rejected_body_examples=[e for e in events if e['body_peak_ms']!='-1' and e['reason'].startswith('reject')][:4],
            lowfps_body_count=len(lowbody),lowfps_under5frames=sum(int(p['frames'])<5 for p in lowbody),
            lowfps_body_gate_counts=dict(Counter(p['old_gate'] for p in lowbody)))
    (OUT/'diagnosis.json').write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding='utf-8')
    return data


def review_video(stem,start,end,name):
    traces={v:load_csv(OUT/v/stem/'guarded-states.csv') for v in ('full-native','full-10fps')}
    ts={v:[int(x['t_ms']) for x in rows] for v,rows in traces.items()}
    events=load_csv(OUT/'full-native'/stem/'guarded-events.csv');et=[int(e['decision_ms']) for e in events]
    count=0;path=OUT/name
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as target:
        stream=source.streams.video[0];rate=Fraction(15,2)
        encoder=target.add_stream('libx264',rate=rate);encoder.width=360;encoder.height=800;encoder.pix_fmt='yuv420p'
        encoder.options={'crf':'23','preset':'fast'}
        first=None
        for frame in source.decode(stream):
            if first is None:first=frame.time
            t=round((frame.time-first)*1000)
            if t<round(start*1000):continue
            if t>round(end*1000):break
            messages=[f'{stem} source {t/1000:.3f}s']
            for variant,label in [('full-native','Full native'),('full-10fps','Full 10fps')]:
                idx=bisect.bisect_right(ts[variant],t)-1
                row=traces[variant][idx] if idx>=0 else None
                messages.append(f"{label}: body {row['body_proposals'] if row else 0}  V3 {row['count'] if row else 0}")
            idx=bisect.bisect_right(et,t)-1
            action=events[idx]['reason'] if idx>=0 else 'preparing'
            messages.extend([action,'Fixed V3 / no parameter tuning','Approx. 4x slow / original pixels below'])
            canvas=np.zeros((800,360,3),dtype=np.uint8)
            for i,text in enumerate(messages):
                cv2.putText(canvas,text,(5,18+i*24),cv2.FONT_HERSHEY_SIMPLEX,.39,(245,245,245),1,cv2.LINE_AA)
            raw=np.ascontiguousarray(np.rot90(frame.to_ndarray(format='rgb24'),round(frame.rotation/90)))
            canvas[160:]=cv2.resize(raw,(360,640),interpolation=cv2.INTER_AREA)
            output=av.VideoFrame.from_ndarray(canvas,format='rgb24');output.pts=count;output.time_base=1/rate
            for packet in encoder.encode(output):target.mux(packet)
            count+=1
        for packet in encoder.encode():target.mux(packet)
    with av.open(str(path)) as c:decoded=sum(1 for _ in c.decode(video=0))
    assert count==decoded and count>0
    return dict(file=name,source=stem,start_s=start,end_s=end,decoded_frames=decoded,output_fps=7.5,audio=False,
        note='Diagnostic copy only; fixed playback FPS, source media timestamps displayed; not used as input to counting')


def contact(stem,name):
    times=[.3,.4,.5,.6,.7,.8,.9,1.,1.1,1.2,1.3,1.4];panels=[]
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as c:
        for target in times:
            c.seek(round(max(0,target-.1)*1000000))
            for f in c.decode(video=0):
                if round(f.time*1000)>=round(target*1000):break
            raw=f.to_ndarray(format='rgb24');raw=np.ascontiguousarray(np.rot90(raw,round(f.rotation/90)))
            h,w=raw.shape[:2];crop=raw[round(.4*h):round(.94*h),round(.15*w):round(.85*w)]
            panel=np.zeros((370,240,3),dtype=np.uint8)
            panel[38:]=cv2.resize(crop,(240,332),interpolation=cv2.INTER_AREA)
            cv2.putText(panel,f'{stem} {f.time:.3f}s',(4,25),cv2.FONT_HERSHEY_SIMPLEX,.48,(245,245,245),1,cv2.LINE_AA)
            panels.append(panel)
    canvas=np.concatenate([np.concatenate(panels[i:i+4],axis=1) for i in range(0,len(panels),4)],axis=0)
    assert cv2.imwrite(str(OUT/name),cv2.cvtColor(canvas,cv2.COLOR_RGB2BGR))


def report(rows,diagnosis,reviews):
    by={(r['variant'],Path(r['filename']).stem):r for r in rows}
    finaltable='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(by[v,s]['final_count']) for s in STEMS)+' |' for v in ORDER)
    stages='\n'.join('| '+s+'.mp4 | '+str(by['full-native',s]['filename_reference'])+' | '+str(by['full-native',s]['body_raw_count'])+' | '+str(by['full-native',s]['modes']['control']['count'])+' | '+str(by['full-native',s]['final_count'])+' |' for s in STEMS)
    confidence='\n'.join('| '+s+'.mp4 | '+str(by['full-native',s]['unreliable_frames'])+' / '+str(by['full-native',s]['selected_frames'])+' |' for s in STEMS)
    text=f'''# 三段新增样例：冻结 V3 测试

日期：2026-11-16。完整处理 `10s_20.mp4`、`16s_40.mp4`、`16s_50.mp4`。用户已确认后两段为跑步式跳法，第一段作对照。本轮只测试和诊断，未修改任何计数参数、模型或 APP，没有生成 APK。

## 结论

真实跑步式样例证实了此前的结构性风险：当前 V3 不能可靠兼容。Full 原始帧率下，16s_40 的 39 个身体候选全部被判为走路；16s_50 的 52 个候选中，49 个被走动过滤拦下，另 3 个被等待脚部活动规则拒绝，最终均为 0。

10s_20 在 Full 原始帧率得到 20，与文件名参考数一致；它不能证明所有跳法兼容。其脚部证据中 18 个身体候选被保留为不确定，仅 2 个标为运动一致。

## Full 原始帧率的阶段分解

| 文件 | 文件名参考数 | 身体周期候选 | 仅加原走动过滤 | 完整 V3 |
| --- | ---: | ---: | ---: | ---: |
{stages}

“身体周期候选”是 local-fixed 提出的起落，不是已经人工确认成功过绳的跳数，也不是原 APK 的计数结果。39/52 与 40/50 仍有差异，不能简单关掉过滤就宣布准确。文件名数字用于对照，没有输入模型或计数器。本轮尚未独立人工逐跳核验，不擅自认定这三个参考数来自字幕或人工。

## 全部 15 个配置的最终 V3 计数

| 配置 | 10s_20 | 16s_40（跑步式） | 16s_50（跑步式） |
| --- | ---: | ---: | ---: |
{finaltable}
| 文件名参考数 | 20 | 40 | 50 |

原文件实际约 10.124 / 15.964 / 16.105 秒；没有按文件名前缀裁切。原帧率约 30fps。Full 20/15/10fps 均在姿态模型推理前按源视频小数 PTS 取帧并重新推理，未从完整模型输出后抽关键点。

## 错误发生在哪一层

16s_40 第一个身体候选高点为 0.531 秒、提案为 0.630 秒。其左右脚速度相关性约 -0.731，双腿相对高度明显不一致持续 64ms。既有规则把“持续不对称＋低相关性”当作走动证据，因此拒绝了这次实际跳绳画面中的起落。其后同段 39 个身体提案均为 `REJECT_WALKING`。

16s_50 第一个身体候选高点为 0.498 秒、提案为 0.565 秒，脚部相关性约 -0.632，不对称持续 67ms，同样被拒绝。完整段 49 个身体提案被旧走动门控拒绝。由于双脚活动恢复也要求较同步，余下三个未判走路的提案又触发 `reject_inactive_body_without_foot_cycle`。

这说明当前同步/对称条件不适合作为通用跳绳必要条件；跑步式的交替动作被当成负证据，脚部辅助也无法正常救回。不同步幅、抬腿幅度和采样时刻会影响是否越过这些门槛，因此某个样例能数到并不表示已兼容该跳法。

Full 原帧率的必要关键点置信度检查情况：

| 文件 | 不可靠帧 / 输入帧 |
| --- | ---: |
{confidence}

这些数字只能说明本轮必要关键点置信度检查通过，不保证每个坐标准确。但在跑步式已经有大量身体周期候选的情况下，最终被过滤到零的直接原因已可以从规则日志定位。Lite 的 16s_40 另有 19 帧脚踝置信度不足（左脚踝 15、右脚踝 4），身体候选降到 34，最后保留 2；不能把全部模型和采样条件都归因于同一个因素。

## 为什么 10fps 看上去反而好

Full10fps 的两个跑步式最终为 38 / 51。16s_40 的 40 个身体提案中，有 36 个局部窗口不足 5 帧；16s_50 的 52 个提案中，有 45 个不足 5 帧。原门控在历史不足时保留为不确定，跳过强走动拒绝，因此许多身体候选被放行。

两段的最终旧门控不确定保留分别为 38 / 51，并非全部都直接因帧数不足；但样本不足确实使主要过滤失效。这是高低帧率行为不一致，不能解读成 10fps 更可靠或作为正式解决办法。此前旧样例中 10fps 的漏计问题也仍存在。

## 原画面与计数诊断

- [三段原片初始画面](all-source-review.jpg)
- [16s_40 跑步式：身体候选增加、最终计数被拦](running40-comparison-slow.mp4)
- [16s_50 跑步式：Full 原帧率与 10fps 对照](running50-comparison-slow.mp4)
- [10s_20 对照样例](comparison20-slow.mp4)
- [16s_40 连续脚部画面](running40-raw-contact.jpg)
- [16s_50 连续脚部画面](running50-raw-contact.jpg)

诊断视频只用于查看，固定 7.5fps、约四倍慢放、无音轨；标题显示原始视频时间。计数使用原始视频时间戳，不使用慢放副本；原视频未修改。

## 冻结与审计

算法在看到这三段前已冻结，本轮验证其原样行为，没有按新参考数调参。`freeze.json` 与 `source/` 保存源码/模型/视频哈希和快照；`sample-labels.json` 保存用户确认的跳法，标签不传给计数器；`results.json` 包含完整 15 配置和三个模式的结果。

`integrity-checks.json` 核对全部 15 配置完成、实际源帧序号符合精确 PTS 采样、三个模式的身体提案/原门控一致、累计计数正确、源码/原视频/模型/APP 哈希未变。`diagnosis.json` 保存首个错误提案的原始特征与低帧率历史不足情况。{len(reviews)} 个诊断视频共 {sum(r['decoded_frames'] for r in reviews)} 帧已重新解码检查。

## 后续方向

应先改造跑步式与走动的区分：分别跟踪左右脚的交替事件，再与身体和转绳证据合并；不把不同步直接等同于走动。普通单摇按一次有效过绳计数，不能把左右来回一轮只计一次，也不能把无绳踏步直接当跳绳。

这三段保留为固定回归，同时继续保留原来的走动/准备负例。不能直接关闭过滤、降低帧率或用文件名数字补数。结束结算的已知边界问题另需处理。本轮结果不支持把现有 V3 作为通用跳法方案接回 APP。
'''
    (OUT/'summary.md').write_text(text,encoding='utf-8')


def main():
    result=json.loads((OUT/'results.json').read_text(encoding='utf-8'));assert result['status']=='complete'
    audit(result['rows']);diagnosis=evidence()
    reviews=[review_video('16s_40',.2,3.2,'running40-comparison-slow.mp4'),
        review_video('16s_50',.2,3.2,'running50-comparison-slow.mp4'),
        review_video('10s_20',0,2.4,'comparison20-slow.mp4')]
    contact('16s_40','running40-raw-contact.jpg');contact('16s_50','running50-raw-contact.jpg')
    (OUT/'review-checks.json').write_text(json.dumps(reviews,ensure_ascii=False,indent=2),encoding='utf-8')
    report(result['rows'],diagnosis,reviews)
    print('Wrote report; all 15 configurations audited and three review videos decoded',flush=True)


if __name__=='__main__':main()
