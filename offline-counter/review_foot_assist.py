"""Audit and original-frame evidence for three isolated foot-assistance experiments."""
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
from validate_combined_counter import ROOT,APP,STEMS,sha,load_csv

OUT=ROOT/'reports/2026-11-16-foot-assist-v3'
PARENT=ROOT/'reports/2026-11-16-combined-precise-sampling-v2'
VERSIONS={v:ROOT/'reports'/('2026-11-16-foot-assist-'+v) for v in ('v1','v2','v3')}
ORDER=('full-native','full-20fps','full-15fps','full-10fps','lite-native')
LABELS={'full-native':'Full 原帧率≈30fps','full-20fps':'Full 20fps','full-15fps':'Full 15fps','full-10fps':'Full 10fps','lite-native':'Lite 原帧率≈30fps'}


def all_results(folder):
    return [r for group in ('dev','regression') for r in json.loads((folder/(group+'-results.json')).read_text(encoding='utf-8'))['rows']]


def audit():
    allrows={v:all_results(p) for v,p in VERSIONS.items()};details=[];effective=[]
    for version,rows in allrows.items():
        root=VERSIONS[version];lock=json.loads((root/'freeze.json').read_text(encoding='utf-8'))
        assert len(rows)==20 and all(r['original_proposals_and_gate_match'] for r in rows)
        for name,h in lock['source_sha256'].items():
            path=ROOT/'java'/name if name.endswith('.java') else ROOT/name
            assert sha(path)==h and sha(root/'source'/name)==h
        assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
        for row in rows:
            stem=Path(row['filename']).stem;folder=root/row['variant']/stem
            for mode in ('control','assist','guarded'):
                events=load_csv(folder/(mode+'-events.csv'));count=0
                for e in events:
                    assert int(e['proposed_ms'])<=int(e['decision_ms'])
                    if e['reason'].startswith('count_'):count+=1
                    assert count==int(e['count']), (version,row['variant'],stem,mode)
                assert count==row['modes'][mode]['count']
            if version=='v3':
                control=load_csv(folder/'control-events.csv');new=load_csv(folder/'guarded-events.csv')
                oldbody={e['body_peak_ms'] for e in control if e['reason'].startswith('count_')}
                newbody={e['body_peak_ms'] for e in new if e['reason'].startswith('count_') or e['reason']=='replace_recent_foot_with_body'}
                deleted=[e for e in new if e['body_peak_ms'] in oldbody-newbody]
                assert all(e['reason']=='reject_inactive_body_without_foot_cycle' for e in deleted)
                assert not deleted or (stem=='30s_123' and len(deleted)==1 and deleted[0]['body_peak_ms']=='4667')
                replaced={e['count'] for e in new if e['reason']=='replace_recent_foot_with_body'}
                extras=[e for e in new if e['reason']=='count_foot_assist' and e['count'] not in replaced]
                assert row['modes']['guarded']['count']==row['modes']['control']['count']-len(deleted)+len(extras)
                effective.append(dict(filename=row['filename'],variant=row['variant'],events=extras))
                details.append(dict(filename=row['filename'],variant=row['variant'],count=count,
                    original_accepted_body_removed=deleted,effective_foot_additions=len(extras),
                    body_replacements=len(replaced),event_sha256=sha(folder/'guarded-events.csv')))
    lock=json.loads((OUT/'freeze.json').read_text(encoding='utf-8'))
    for stem,h in lock['video_sha256'].items():assert sha(ROOT/'videos'/(stem+'.mp4'))==h
    for model,h in lock['model_sha256'].items():assert sha(APP/'app/src/main/assets'/f'pose_landmarker_{model}.task')==h
    (OUT/'integrity-checks.json').write_text(json.dumps(dict(experiment_versions=3,configurations_per_version=20,
        modes_per_configuration=3,all_body_proposals_and_original_walking_gates_match=True,
        no_original_accepted_body_erased_by_v3_fusion=True,original_sources_models_videos_and_app_unchanged=True,
        v3_cases=details),ensure_ascii=False,indent=2),encoding='utf-8')
    (OUT/'effective-foot-additions.json').write_text(json.dumps(effective,ensure_ascii=False,indent=2),encoding='utf-8')
    return allrows,effective


def video(variant,stem,start,end,name):
    old=load_csv(PARENT/variant/stem/'events.csv');new=load_csv(OUT/variant/stem/'guarded-states.csv')
    ot=[int(e['t_ms']) for e in old];nt=[int(e['t_ms']) for e in new];n=0
    path=OUT/name
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as dest:
        stream=source.streams.video[0];rate=(stream.average_rate or Fraction(30,1))/4
        enc=dest.add_stream('libx264',rate=rate);enc.width=360;enc.height=780;enc.pix_fmt='yuv420p';enc.options={'crf':'23','preset':'fast'}
        source.seek(round(start*1_000_000))
        for f in source.decode(stream):
            t=round(f.time*1000)
            if t<round(start*1000):continue
            if t>round(end*1000):break
            oi=bisect.bisect_right(ot,t)-1;ni=bisect.bisect_right(nt,t)-1
            a=old[oi]['feet_count'] if oi>=0 else 0;b=new[ni]['count'] if ni>=0 else 0
            image=np.zeros((780,360,3),dtype=np.uint8)
            image[140:]=cv2.resize(f.to_ndarray(format='rgb24'),(360,640),interpolation=cv2.INTER_AREA)
            lines=[f'{stem} {variant} source {t/1000:.3f}s',f'Previous combo {a}   Candidate v3 {b}',
                'v3 waits 180ms to merge/check evidence','Original pixels below / 4x slow','Caption is an unverified reference']
            for i,s in enumerate(lines):cv2.putText(image,s,(5,19+i*24),cv2.FONT_HERSHEY_SIMPLEX,.4,(245,245,245),1,cv2.LINE_AA)
            frame=av.VideoFrame.from_ndarray(image,format='rgb24');frame.pts=n;frame.time_base=1/rate
            for packet in enc.encode(frame):dest.mux(packet)
            n+=1
        for packet in enc.encode():dest.mux(packet)
    with av.open(str(path)) as c:decoded=sum(1 for _ in c.decode(video=0))
    assert n==decoded and n>0
    return dict(file=name,source=stem,variant=variant,start_s=start,end_s=end,frames=n,speed=.25,audio=False)


def contact(stem,times,name):
    panels=[]
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as c:
        for requested in times:
            c.seek(round(max(0,requested-.1)*1_000_000))
            for f in c.decode(video=0):
                t=round(f.time*1000)
                if t>=round(requested*1000):break
            raw=f.to_ndarray(format='rgb24');h,w=raw.shape[:2]
            crop=raw[round(h*.4):round(h*.9),round(w*.2):round(w*.8)]
            image=np.zeros((390,240,3),dtype=np.uint8)
            image[34:]=cv2.resize(crop,(240,356),interpolation=cv2.INTER_AREA)
            cv2.putText(image,f'{stem} {t/1000:.3f}s',(4,23),cv2.FONT_HERSHEY_SIMPLEX,.48,(245,245,245),1,cv2.LINE_AA)
            panels.append(image)
    canvas=np.concatenate([np.concatenate(panels[i:i+4],axis=1) for i in range(0,len(panels),4)],axis=0)
    assert cv2.imwrite(str(OUT/name),cv2.cvtColor(canvas,cv2.COLOR_RGB2BGR))


def write_report(allrows,reviews,effective):
    by={v:{(r['variant'],Path(r['filename']).stem):r for r in rows} for v,rows in allrows.items()};current=by['v3']
    matrix='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(current[v,s]['modes']['control']['count'])+' → '+str(current[v,s]['modes']['guarded']['count']) for s in STEMS)+' |' for v in ORDER)
    development='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(current[v,'30s_123']['modes'][m]['count']) for m in ('control','assist','guarded'))+' |' for v in ORDER)
    negative='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(current[v,'30s_123']['modes']['guarded']['windows'][w]['count']) for w in ('preparation','suspect_initial','known_walking'))+' |' for v in ORDER)
    extra=sum(len(r['events']) for r in effective)
    delay=[]
    for row in allrows['v3']:
        folder=OUT/row['variant']/Path(row['filename']).stem
        delay.extend(int(e['decision_ms'])-int(e['peak_ms']) for e in load_csv(folder/'guarded-events.csv') if e['reason'].startswith('count_'))
    summary=f'''# 脚部周期辅助计数：离线试验 v3

日期：2026-11-16。完成三个保留版本，每版 20 个模型/帧率配置、三个消融模式。模型关键点均来自上一轮精确 PTS 缓存，没有更换模型、重新挑帧或修改 Android APP。

## 本轮结论

双脚周期可以为弱身体信号提供实际新增事件，活动状态检查能拦住已观察到的开头可疑准备动作；在本批完整录像中，v3 保留了原组合已经接受的身体事件（仅额外去掉绿色准备事件），并排除了已知走路及 v1 新引入的过渡迈步。

但这还不是可以直接接回 APP 的稳定版本。Full 20fps 仍未恢复两处目标起落中的一处，10fps 仍明显不稳定；若在走动过渡中提前结束输入并强制结算待确认脚部事件，仍可多计一次。未人工核验整段有效过绳，字幕相同不代表准确。

## 整段次数：原组合 → v3

| 配置 | 30s_110 | 30s_123 | 36s_100 | 60s_206 |
| --- | ---: | ---: | ---: | ---: |
{matrix}
| 未独立核验的字幕参考 | 110 | 123 | 100 | 206 |

所有配置处理完整文件，不按前缀时长或原片计时器裁剪。总数增减不能自动解释为真实恢复或误计减少。比如 Full 20fps 的 123 虽与字幕相同，约 7.233 秒的可见起落仍未计入，不能因此宣布该配置准确。

## 方法与三模式对照

身体通道保留原 local-fixed 2.8% 门槛、30ms 平滑；脚部通道处理左右脚踝平均高度，使用 1.2% 躯干尺度门槛、20ms 平滑。两通道都要求观察到真实局部起落，不按节奏自动补数。

单独脚部事件必须有双脚同步与身体证据：至少 4 帧/120ms，双脚速度相关性 ≥0.4、幅度差比例 ≤0.6、不对称中位数 <0.12、身体实际范围 ≥躯干尺度 0.8%、身体与脚部速度相关性 ≥0.25。手腕不作硬门槛。

两路高点差 ≤80ms 时合并；存在身体事件时保留身体时间。公共防重复间隔为 170ms，若较早脚部事件与后来身体事件冲突，则让身体替代脚部、总数保持不变，避免吞掉身体周期。替代记录不算新补回的跳跃。

等待 180ms 用于接收另一路和走动证据；单独脚部事件输出时，如此刻已收到峰值相距 <170ms 的走动身体提案，则拒绝。只使用决策时刻已经收到的信息，不在输出后偷看未来回填。

准备动作保护不再采用失败的幅度比例硬门槛。若 1000ms 内没有已接受周期或可信双脚周期，进入等待脚部活动；此状态下的身体提案需要可信脚部周期配对。文件开头可能已经在跳，因此首秒保持未知/沿用原身体行为。这也意味着尚不能排除所有首秒或短暂停顿中的准备动作。

绿色视频三模式对照：

| 配置 | 原身体＋过滤 | 加脚部周期 | 再加活动状态检查 |
| --- | ---: | ---: | ---: |
{development}

## 实际画面复核

绿色约 7.233/7.433 秒可见起落，Lite 原帧率原组合在对应身体高点 7.267/7.467 秒均没有事件。v3 分别由脚部提案补充，新增事件来源可追溯至这两个高点，并在 7.500/7.733 秒输出。这证明有实际脚部轨迹支持，不能理解为根据字幕或预计频率填数。

Full 20fps 在这两处只补回后一处，前一处脚部平均轨迹本身也没形成足够可信的完整局部周期。Full 15fps/10fps 原本在此区间已有事件，不能把区间最终为两次也称为新恢复两次。

- [Lite 快跳：原组合与 v3 四倍慢放](lite-fast-recovery-slow4x.mp4)
- [Full 20fps：只恢复一处的对照](full20-partial-recovery-slow4x.mp4)
- [连续原始脚部画面，不叠加模型结果](green-raw-7.0-7.8s.jpg)
- [绿色开头准备对照](preparation-state-slow4x.mp4)
- [绿色片尾走动对照](walking-recheck-slow4x.mp4)

本轮 20 配置共新增 {extra} 个最终保留的独立脚部事件，另删除四个配置中的同一准备事件；未将后来被身体替代的暂时脚部计数算成新增。只逐画面抽查部分新增事件，没有核验全部新增为有效过绳。

另外抽查 Lite 的 30s_110 在 31.233 秒新增事件，以及 Full10fps 的 60s_206 在 4.905、10.110、12.913 秒新增事件，连续画面均可见起落；这仍不等于逐跳确认全部成功过绳。

- [Lite 110 视频新增事件原画面](kid-extra-event-contact.jpg)
- [成人低帧率前三个新增事件原画面](adult-low-fps-additions-contact.jpg)

## 开头与走动窗口

按事件代表高点落入区间统计，下表只针对完整绿色录像：

| 配置 | 准备 0～3s | 可疑准备 4.3～4.8s | 走动 35.0～35.867s |
| --- | ---: | ---: | ---: |
{negative}

## 保留的失败版本

v1 在 Full 原帧率增加了 35.033 秒的迈步事件，同时合并时挤掉了 12.700 秒的身体事件，二者相抵使总数看起来不变。相对位移准备保护也误拦了回归视频的部分候选。

v2 修正合并时间与走动复核，但相对位移比例仍不能可靠覆盖绿色准备动作，并会拒绝 36s_100 在 14.200 秒的原有身体事件。原画面需要保留评估；不能因为 102 降到 101 更接近字幕就认定改善。因此 v3 关闭该硬门槛，改用活动状态检查。两版源码、结果和失败事件均保留在各自目录，没有覆盖或删除。

- [14.2 秒附近的原始脚部画面](rejected-by-range-guard-contact.jpg)
- [v1 迈步误计与 v3 修正的原画面范围](walking-recheck-slow4x.mp4)

## 结束边界仍有实测失败

额外将同一因果输入流截到 35.200 秒，模拟在过渡迈步中结束：完整输入时该脚部提案会等到后续走动身体证据而被拒绝；但当前 `flush()` 在文件结束时强制结算，尚未收到该证据，仍把 35.033 秒脚部提案算入一次。前缀最后总数 129，完整输入在该位置尚未增加这次，并最终维持 128。

另检查 7.700 秒正常动作截断，待确认的身体/脚部配对是真实候选，不能为了规避上一问题就一律丢弃所有末尾待决事件。两个输入前缀及输出在 `boundary-probes/`。截断只用于诊断，没有改变四段原视频或主结果。

因此恢复实时训练前，必须单独明确“计时结束后如何处理待决事件”：不能直接把当前强制结算当作已通过验证的最终结果。可以继续观察短窗口来确认截止前提案，或明确未确认项，但需另外实现和测试。本轮不掩盖这个边界失败。

## 核验与限制

- v3 通过 39 个合成场景检查，包含弱身体、同跳合并、静止噪声、等待活动、缺失、重复时间戳、未来不改变已输出前缀及不同相位下不吞身体周期。它们不是 39 段真实录像。
- 每版 20 配置均逐事件复现冻结原组合的身体提案与旧脚部过滤结果，排除新 Java 特征实现不一致造成的表面改善。
- 20 配置的累计数、来源替代及原身体保留关系通过审计；v3 未因融合删去原身体事件。原视频、模型、APP 和冻结源码哈希核对一致。
- 新版已计事件从代表高点到输出的总体中位延迟约 {statistics.median(delay):.0f}ms。相比直接身体计数，多等待约 180ms；不能把它描述成零延迟。
- {len(reviews)} 个诊断副本共 {sum(r['frames'] for r in reviews)} 帧已重新解码验证，无音轨，原视频未修改。原画面只裁切/缩小展示，不使用生成图片。

`freeze.json`/`source/` 保存配置源码，`dev-results.json`/`regression-results.json` 保存三模式对照，逐帧状态与全部提案/合并/拒绝在各配置 CSV；`integrity-checks.json` 和 `effective-foot-additions.json` 保存审计与最终脚部来源。

本批已被反复观察，不是独立盲测；字幕数没有独立人工核验，不报告准确率。仍缺少足够的慢跳、静止甩绳、短暂停顿、脚部遮挡、交替脚、双摇及跳绳失败样本，未在妈妈手机测实际推理帧率。尤其 10fps 与截止边界不能视为已解决。本轮只推荐保留 v3 为下一轮候选，不生成新 APK。
'''
    (OUT/'summary.md').write_text(summary,encoding='utf-8')
    for version in ('v1','v2'):
        text=f'# 脚部周期辅助 {version}：保留的试验记录\n\n20 配置、三模式的源码快照与结果已保留。该版出现合并、走动或相对位移准备保护问题，未接入 APP。具体失败与后续对照见 [v3 报告](../2026-11-16-foot-assist-v3/summary.md)。\n'
        (VERSIONS[version]/'summary.md').write_text(text,encoding='utf-8')


def main():
    rows,effective=audit()
    shutil.copyfile(PARENT/'green-raw-7.0-7.8s.jpg',OUT/'green-raw-7.0-7.8s.jpg')
    reviews=[video('lite-native','30s_123',6.8,8.,'lite-fast-recovery-slow4x.mp4'),
        video('full-20fps','30s_123',6.8,8.,'full20-partial-recovery-slow4x.mp4'),
        video('full-native','30s_123',4.2,5.4,'preparation-state-slow4x.mp4'),
        video('full-native','30s_123',34.8,35.9,'walking-recheck-slow4x.mp4')]
    contact('36s_100',[13.967,14.033,14.1,14.167,14.2,14.233,14.267,14.3,14.333,14.4,14.433,14.5],
            'rejected-by-range-guard-contact.jpg')
    for stem,variant,name in [('30s_110','lite-native','kid-extra-event-contact.jpg'),
                              ('60s_206','full-10fps','adult-low-fps-additions-contact.jpg')]:
        row=next(r for r in effective if r['filename']==stem+'.mp4' and r['variant']==variant)
        times=[]
        for event in row['events'][:3]:
            peak=int(event['peak_ms'])/1000
            times.extend([peak-.1,peak-.033,peak+.033,peak+.1])
        contact(stem,times,name)
    (OUT/'review-checks.json').write_text(json.dumps(reviews,ensure_ascii=False,indent=2),encoding='utf-8')
    write_report(rows,reviews,effective)
    print('Audited all three versions; wrote report and four validated review clips',flush=True)


if __name__=='__main__':main()
