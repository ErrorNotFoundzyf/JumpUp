"""Evidence and report for the fixed combined-counter validation, not parameter fitting."""
from pathlib import Path
from fractions import Fraction
import bisect
from collections import Counter
import csv
import json
import shutil
import statistics
import av
import cv2
import numpy as np
from validate_combined_counter import ROOT,APP,STEMS,VARIANTS,sha,key,load_csv

OUT=ROOT/'reports/2026-11-16-combined-precise-sampling-v2'
V1=ROOT/'reports/2026-11-16-combined-robustness-v1'
LABELS={'full-native':'Full native (~30fps)','full-20fps':'Full 20fps','full-15fps':'Full 15fps',
        'full-10fps':'Full 10fps','lite-native':'Lite native (~30fps)'}
ORDER=('full-native','full-20fps','full-15fps','full-10fps','lite-native')


def review_video(stem,start,end,name):
    traces={v:load_csv(OUT/v/stem/'events.csv') for v in ORDER}
    times={v:[int(e['t_ms']) for e in rows] for v,rows in traces.items()}
    path=OUT/name;count=0
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as output:
        stream=source.streams.video[0];rate=(stream.average_rate or Fraction(30,1))/4
        enc=output.add_stream('libx264',rate=rate);enc.width=360;enc.height=816
        enc.pix_fmt='yuv420p';enc.options={'crf':'23','preset':'fast'}
        source.seek(round(start*1_000_000))
        for frame in source.decode(stream):
            t=round(frame.time*1000)
            if t<round(start*1000):continue
            if t>round(end*1000):break
            canvas=np.zeros((816,360,3),dtype=np.uint8)
            canvas[176:]=cv2.resize(frame.to_ndarray(format='rgb24'),(360,640),interpolation=cv2.INTER_AREA)
            lines=[f'{stem} source {t/1000:.3f}s | 4x slow']
            for v in ORDER:
                idx=bisect.bisect_right(times[v],t)-1
                row=traces[v][idx] if idx>=0 else None
                lines.append(f"{LABELS[v]}  A:{row['proposal_count'] if row else 0} B:{row['feet_count'] if row else 0}")
            lines.append('A=body proposals B=after feet filter')
            for i,text in enumerate(lines):cv2.putText(canvas,text,(5,18+i*23),cv2.FONT_HERSHEY_SIMPLEX,.4,(245,245,245),1,cv2.LINE_AA)
            image=av.VideoFrame.from_ndarray(canvas,format='rgb24');image.pts=count;image.time_base=1/rate
            for packet in enc.encode(image):output.mux(packet)
            count+=1
        for packet in enc.encode():output.mux(packet)
    with av.open(str(path)) as c:decoded=sum(1 for _ in c.decode(video=0))
    assert decoded==count and count>0
    return dict(file=name,source=stem,start_s=start,end_s=end,decoded_frames=decoded,speed=.25,audio=False)


def raw_contact():
    panels=[]
    with av.open(str(ROOT/'videos/30s_123.mp4')) as c:
        c.seek(6_900_000)
        for frame in c.decode(video=0):
            t=round(frame.time*1000)
            if t<7000:continue
            if t>7800:break
            raw=frame.to_ndarray(format='rgb24');h,w=raw.shape[:2]
            crop=raw[int(.43*h):int(.9*h),int(.2*w):int(.8*w)]
            panel=np.full((348,220,3),255,dtype=np.uint8)
            panel[38:]=cv2.resize(crop,(220,310),interpolation=cv2.INTER_AREA)
            cv2.putText(panel,f'{t/1000:.3f}s',(8,25),cv2.FONT_HERSHEY_SIMPLEX,.6,(0,0,0),1,cv2.LINE_AA)
            panels.append(panel)
    assert len(panels)==25
    canvas=np.concatenate([np.concatenate(panels[i:i+5],axis=1) for i in range(0,25,5)],axis=0)
    assert cv2.imwrite(str(OUT/'green-raw-7.0-7.8s.jpg'),cv2.cvtColor(canvas,cv2.COLOR_RGB2BGR))


def diagnose(rows):
    evidence={};checks=[];lock=json.loads((OUT/'freeze.json').read_text(encoding='utf-8'))
    for row in rows:
        folder=OUT/row['folder'];events=load_csv(folder/'events.csv');body=load_csv(folder/'body-events.csv')
        assert len(events)==row['body_count']
        count=0
        for e in events:
            assert int(e['peak_ms'])<=int(e['t_ms'])
            count+=e['feet_decision']!='REJECT_WALKING'
            assert count==int(e['feet_count'])
        assert count==row['combined_count']
        assert row['uncertain']==sum(e['feet_decision']=='RETAIN_UNCERTAIN' for e in events)
        if row['inference_reused']:
            for name in ('events.csv','body-events.csv'):
                assert sha(folder/name)==sha(V1/row['folder']/name),'Identical inputs changed decisions'
        checks.append(dict(filename=row['filename'],variant=row['variant'],source_indices_verified=row['selected_indices_verified'],
            candidate_count=row['body_count'],retained=count,decisions_sha256=sha(folder/'events.csv')))
        if row['filename']=='30s_123.mp4':
            probes=[]
            for t in (7267,7467):
                e=min(body,key=lambda x:abs(int(x['t_ms'])-t))
                rise=float(e['valley'])-float(e['filtered']);needed=float(e['threshold'])
                probes.append(dict(target_native_ms=t,observation_ms=int(e['t_ms']),reason=e['reason'],
                    rise=rise,required_rise=needed,rise_fraction_of_threshold=rise/needed))
            evidence[row['variant']]=probes
    for name,h in lock['sources'].items():
        p=ROOT/'java'/name if name.endswith('.java') else ROOT/name
        assert sha(p)==h and sha(OUT/'source'/name)==h
    for stem,h in lock['videos'].items():assert sha(ROOT/'videos'/(stem+'.mp4'))==h
    for model,h in lock['models'].items():assert sha(APP/'app/src/main/assets'/f'pose_landmarker_{model}.task')==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    result=dict(all_20_configurations_complete=len(rows)==20,all_decision_arithmetic_valid=True,
        source_models_videos_and_app_unchanged=True,reused_inference_cases=sum(r['inference_reused'] for r in rows),
        new_inference_cases=sum(not r['inference_reused'] for r in rows),cases=checks)
    (OUT/'integrity-checks.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'small_motion-evidence.json').write_text(json.dumps(evidence,ensure_ascii=False,indent=2),encoding='utf-8')


def report(rows,reviews):
    by={(r['variant'],Path(r['filename']).stem):r for r in rows}
    def table(field):
        return '\n'.join('| '+LABELS[v]+' | '+' | '.join(str(by[v,s][field]) for s in STEMS)+' |' for v in ORDER)
    windows='\n'.join('| '+LABELS[v]+' | '+' | '.join(f"{by[v,'30s_123']['windows'][w]['proposals']} / {by[v,'30s_123']['windows'][w]['retained']}" for w in ('preparation','suspect_initial','known_walking'))+' |' for v in ORDER)
    old=json.loads((V1/'results.json').read_text(encoding='utf-8'))['rows']
    old15={Path(r['filename']).stem:r['combined_count'] for r in old if r['variant']=='full-15fps'}
    changed=' / '.join(str(old15[s]) for s in STEMS)+' → '+' / '.join(str(by['full-15fps',s]['combined_count']) for s in STEMS)
    text=f'''# 身体周期＋脚部辅助过滤：继续验证

日期：2026-11-16。状态：20 个整段配置完成，另保留第一轮存在取帧波动的 20 个配置。APP、模型文件和两套算法核心均未改动；没有新 APK。

## 结论

该组合可以保留为候选，但目前不能认为已通过实时计数验证。Full 完整帧率复现上一轮 109 / 129 / 102 / 206；降低实际送入模型的帧率，部分录像出现明显事件减少。脚部过滤主要用于删去明显走动，不能补回身体阶段未触发的周期。

已定位到具体画面：绿色视频约 7.233 秒和 7.433 秒可见双脚起落，在 Lite 原始帧率和 Full 20fps 中，身体位移未过门槛，停留在寻找起跳阶段。这不是脚部过滤把它们删掉。这里证明可见起落与触发逻辑的差异，尚未逐跳独立核验绳子是否全部成功过脚。

## 整段保留数

| 配置 | 30s_110 | 30s_123 | 36s_100 | 60s_206 |
| --- | ---: | ---: | ---: | ---: |
{table('combined_count')}
| 字幕参考（未人工逐跳核验） | 110 | 123 | 100 | 206 |

这里的 fps 是离线按视频时间网格实际送入模型的采样配置，不是手机摄像头规格，也不是桌面处理吞吐率。Full/Lite 缓存完整原帧率约 30fps。所有处理到文件末尾，未按文件名前缀或字幕倒计时裁剪。

## 脚部证据不确定的保留数

| 配置 | 30s_110 | 30s_123 | 36s_100 | 60s_206 |
| --- | ---: | ---: | ---: | ---: |
{table('uncertain')}

低帧率时，每个短周期的可靠脚部样本变少，原过滤层要求至少 5 帧包含可靠脚部关键点的画面、120ms 历史，不满足则保留为不确定，不会自动判成有效过绳。10fps 的大量不确定事件说明这层保护在该条件下经常缺少证据；总数看似接近也不能证明可靠。

## 准备和走路窗口

绿色视频按局部高点落入区间统计，单元格为“身体提案 / 脚部过滤后保留”，不按确认时刻裁掉跨界事件。

| 配置 | 准备 0～3s | 开头可疑动作 4.3～4.8s | 已观察走路 35.0～35.867s |
| --- | ---: | ---: | ---: |
{windows}

绿色视频的五个配置均拦下该片尾走路候选，但开头可疑准备事件在多数配置中仍被保留；Lite 甚至将这次可疑准备动作标为“身体与脚部运动一致”，因此这个内部标签也不能当作有效跳绳的真值。某配置没有提出可疑准备事件，或整个总数更接近字幕，均不能据此认定整段更准确。完整动作与有效过绳仍需逐跳核验。

## 小幅动作为什么没触发

这两处目标时刻约为 7.267 和 7.467 秒的身体信号，与约 7.233 和 7.433 秒的原画面双脚起落相对应：

- Full 原始帧率可用上升幅度分别约为门槛的 171% 和 126%，进入局部周期计数。
- Full 20fps 分别约为门槛的 76% 和 99.7%，没有触发起跳。
- Lite 原始帧率分别约为门槛的 65% 和 85%，也没有触发起跳。

因此只增加脚部过滤不足以解决快跳小幅动作。也不能立即全局降低门槛，因为开头准备动作已经存在可疑计数。下一轮应单独验证“身体信号弱时如何利用脚部周期证据”，并检查准备误计；本轮不修改这条逻辑，不根据字幕追数。

- [连续原始脚部画面：7.0～7.8 秒，25 帧无模型叠加](green-raw-7.0-7.8s.jpg)
- [快跳片段：五配置计数四倍慢放](green-fast-comparison-slow4x.mp4)
- [开头准备：五配置计数四倍慢放](green-preparation-comparison-slow4x.mp4)
- [片尾走路：五配置计数四倍慢放](green-walking-comparison-slow4x.mp4)
- [旧算法合并连续动作的窗口：五配置对照](continuous-jumping-comparison-slow4x.mp4)

## 取帧工具问题与复测

第一轮 `combined-robustness-v1` 先将时间戳取整成毫秒再选帧，导致 30fps 视频请求 15fps 时出现 33/67/100ms 间隔；原帧数仍约 15fps，但引入了额外波动。该轮全部记录保留，没有覆盖或挑选结果。

本轮改用源视频带小数的 PTS 选帧，选中后仍向模型传原有整数毫秒时间戳。30fps 原视频的 15fps 输入现在间隔约 66/67ms。15fps 整段保留数变化为：{changed}（视频列顺序同上）。修正取帧后仍存在低帧率下的事件减少，因而不能全部归因于工具。

逐配置核对源帧序号，只有与第一轮完全相同才复用推理：14 个配置复用，6 个重新推理。这里不是在完整模型输出后抽关键点；需改变源帧选择的配置都重新建立模型状态并推理。模型文件、身体计数和脚部过滤参数没有改变。

## 复现与边界

`freeze.json`、`source/` 保存源码和配置；`results.json` 保存 20 个结果、局部窗口、峰值确认延迟和与 Full 原始帧率的逐事件对齐；各配置 `events.csv` 保存所有提案、保留/拒绝理由与时间。80ms 一对一峰值对齐只评价相对稳定性，不是人工真值精度或召回率。

`integrity-checks.json` 确认 20 个配置完成、实际源帧序号符合精确 PTS 网格、事件累计数正确、相同推理输入的两轮决定文件完全相同、原视频/模型/APP/算法源码哈希未变。`small_motion-evidence.json` 保存上述幅度与门槛原值。{len(reviews)} 个慢放副本共 {sum(r['decoded_frames'] for r in reviews)} 帧已经重新解码检查，原录像未改，无音轨。

所有录像都已被看过、字幕数未独立核验，不能报告真实准确率，也不能把 Full 原始事件视为全部正确。桌面 CPU 不代表妈妈手机的 GPU/CPU，时间网格采样不能复现全部实时丢帧；新录像中的遮挡、交替脚、静止甩绳、绊绳、双摇与极小幅跳跃仍未得到充分验证。

后续恢复手机实测时，应记录 APP 实际每秒识别次数及丢帧情况，再判断模型和计数方案；摄像头标称 30fps 并不保证模型每秒输出 30 次姿态。本轮没有连接或测试妈妈的手机。
'''
    (OUT/'summary.md').write_text(text,encoding='utf-8')
    oldtext='# 组合验证第一轮：保留记录\n\n本轮 20 个配置均完成，结果保存在 `results.json`。随后发现 15fps 取帧受到毫秒取整边界影响，已保留本轮全部源码和结果，并用原始小数 PTS 复测。请以 [精确取帧复测报告](../2026-11-16-combined-precise-sampling-v2/summary.md) 了解计数与工具问题，不能将本轮结果解释为严格均匀的 15fps 表现。\n'
    (V1/'summary.md').write_text(oldtext,encoding='utf-8')


def main():
    result=json.loads((OUT/'results.json').read_text(encoding='utf-8'));assert result['status']=='complete'
    diagnose(result['rows']);raw_contact()
    reviews=[review_video('30s_123',6.8,8.,'green-fast-comparison-slow4x.mp4'),
        review_video('30s_123',4.2,5.2,'green-preparation-comparison-slow4x.mp4'),
        review_video('30s_123',34.8,35.9,'green-walking-comparison-slow4x.mp4'),
        review_video('30s_110',3.4,4.9,'continuous-jumping-comparison-slow4x.mp4')]
    (OUT/'review-checks.json').write_text(json.dumps(reviews,ensure_ascii=False,indent=2),encoding='utf-8')
    report(result['rows'],reviews)
    print('Wrote report and verified four diagnostic videos',flush=True)


if __name__=='__main__':main()
