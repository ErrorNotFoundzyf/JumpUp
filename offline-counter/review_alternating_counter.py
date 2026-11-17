"""Audit, evidence movies and a report for the seven-video compatibility candidate."""
from pathlib import Path
from fractions import Fraction
from collections import Counter
import bisect,csv,json,statistics
import av,cv2,numpy as np
from PIL import Image,ImageDraw,ImageFont
from validate_combined_counter import ROOT,APP,sha,load_csv
from run_alternating_counter_v3 import OLD,ADDED,parent,pose_folder

OUT=ROOT/'reports/2026-11-16-alternating-counter-v3'
REVIEW=ROOT/'reports/2026-11-16-alternating-review'
STEMS=('10s_20','16s_40','16s_50','30s_110','30s_123','36s_100','60s_206')
ORDER=('full-native','lite-native','full-20fps','full-15fps','full-10fps')
LABELS={'full-native':'Full 原帧率≈30fps','lite-native':'Lite 原帧率≈30fps','full-20fps':'Full20fps','full-15fps':'Full15fps','full-10fps':'Full10fps'}


def rows():return [r for group in ('dev','regression') for r in json.loads((OUT/(group+'-results.json')).read_text(encoding='utf-8'))['rows']]


def audit(allrows):
    lock=json.loads((OUT/'freeze.json').read_text(encoding='utf-8'));details=[];windows=[]
    assert len(allrows)==35
    for r in allrows:
        stem=Path(r['filename']).stem;folder=OUT/r['variant']/stem;events=load_csv(folder/'candidate-events.csv')
        total=0
        for e in events:
            total+=e['reason'].startswith('count_');assert total==int(e['count'])
            assert int(e['decision_ms'])>=int(e['proposed_ms']) and int(e['decision_ms'])>=int(e['peak_ms'])
        assert total==r['count']
        baseline=load_csv(parent(stem)/r['variant']/stem/'guarded-proposals.csv')
        expected=[(p['t_ms'],p['peak_ms']) for p in baseline if p['channel']=='body']
        strict=load_csv(folder/'candidate-strict-reference.csv')
        assert expected==[(p['t_ms'],p['peak_ms']) for p in strict]
        oldkey=r['variant']+'/'+stem
        assert sha(parent(stem)/r['variant']/stem/'input.csv')==lock['input_sha256'][oldkey]
        assert sha(pose_folder(stem,r['variant'])/'landmarks.jsonl')==lock['landmark_sha256'][oldkey]
        details.append(dict(filename=r['filename'],variant=r['variant'],count=r['count'],strict_reference_matches_v3=True,
            event_arithmetic_valid=True,event_sha256=sha(folder/'candidate-events.csv'),body_valid_foot_uncertain_frames=r['body_valid_but_foot_uncertain_frames']))
        if stem=='30s_123':
            w={}
            for name,a,b in [('preparation',0,3000),('suspect_initial',4300,4800),('known_walking',35000,35867)]:
                accepted=[e for e in events if e['reason'].startswith('count_') and a<=int(e['peak_ms'])<b]
                w[name]=len(accepted)
            windows.append(dict(variant=r['variant'],**w))
    for n,h in lock['sources'].items():
        p=ROOT/'java'/n if n.endswith('.java') else ROOT/n
        assert sha(p)==h and sha(OUT/'source'/n)==h
    for s,h in lock['videos'].items():assert sha(ROOT/'videos'/(s+'.mp4'))==h
    for m,h in lock['models'].items():assert sha(APP/'app/src/main/assets'/f'pose_landmarker_{m}.task')==h
    for n,h in lock['v3_sha256'].items():assert sha(ROOT/'java'/n if n.endswith('.java') else ROOT/n)==h
    assert sha(APP/'app/src/main/java/cn/family/jumpcounter/JumpCounter.kt')==lock['app_core_sha256']
    result=dict(configurations=35,all_complete=True,frozen_sources_models_videos_v3_and_app_unchanged=True,cases=details,green_negative_windows=windows)
    (OUT/'integrity-checks.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
    return windows


def movie(stem,start,end,name):
    new=load_csv(OUT/'full-native'/stem/'candidate-states.csv');nt=[int(e['t_ms']) for e in new]
    old=load_csv(parent(stem)/'full-native'/stem/'guarded-states.csv');ot=[int(e['t_ms']) for e in old]
    n=0;path=OUT/name;rate=Fraction(15,2)
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as target:
        enc=target.add_stream('libx264',rate=rate);enc.width=360;enc.height=780;enc.pix_fmt='yuv420p';enc.options={'crf':'23','preset':'fast'}
        first=None
        for f in source.decode(video=0):
            if first is None:first=f.time
            t=round((f.time-first)*1000)
            if t<round(start*1000):continue
            if t>round(end*1000):break
            a=bisect.bisect_right(nt,t)-1;b=bisect.bisect_right(ot,t)-1
            nr=new[a] if a>=0 else None;oldr=old[b] if b>=0 else None
            text=[f'{stem} original {t/1000:.3f}s',f"V3 {oldr['count'] if oldr else 0}  New {nr['count'] if nr else 0}",
                f"Old body {oldr['body_proposals'] if oldr else 0}  New body {nr['strong_proposals'] if nr else 0}",
                'New candidate waits 180ms / ~4x slow','Actual rope passes require separate review']
            canvas=np.zeros((780,360,3),np.uint8)
            for i,s in enumerate(text):cv2.putText(canvas,s,(4,18+i*24),cv2.FONT_HERSHEY_SIMPLEX,.4,(245,245,245),1,cv2.LINE_AA)
            canvas[140:]=cv2.resize(f.to_ndarray(format='rgb24'),(360,640),interpolation=cv2.INTER_AREA)
            frame=av.VideoFrame.from_ndarray(canvas,format='rgb24');frame.pts=n;frame.time_base=1/rate
            for packet in enc.encode(frame):target.mux(packet)
            n+=1
        for packet in enc.encode():target.mux(packet)
    with av.open(str(path)) as c:decoded=sum(1 for _ in c.decode(video=0))
    assert decoded==n and n>0
    return dict(file=name,frames=n,output_fps=7.5,audio=False,source=stem,source_interval_s=[start,end])


def numbered_review():
    stem='16s_50';manifest=json.loads((REVIEW/stem/'events.json').read_text(encoding='utf-8'))
    times=[e['peak_ms'] for e in manifest];rate=Fraction(15,2);path=OUT/'16s_50-numbered-motion-review.mp4';n=0
    font=ImageFont.truetype('C:/Windows/Fonts/msyh.ttc',24)
    with av.open(str(ROOT/'videos'/(stem+'.mp4'))) as source,av.open(str(path),'w') as target:
        enc=target.add_stream('libx264',rate=rate);enc.width=720;enc.height=1408;enc.pix_fmt='yuv420p';enc.options={'crf':'19','preset':'fast'}
        first=None
        for f in source.decode(video=0):
            if first is None:first=f.time
            t=round((f.time-first)*1000);idx=bisect.bisect_right(times,t)
            image=Image.new('RGB',(720,1408),'black');image.paste(Image.fromarray(f.to_ndarray(format='rgb24')),(0,128))
            draw=ImageDraw.Draw(image)
            draw.text((12,8),f'身体起落编号 {idx} / 52；人工有效过绳参考：50',font=font,fill='white')
            draw.text((12,44),f'原视频时间 {t/1000:.3f} 秒；约四倍慢放',font=font,fill='white')
            draw.text((12,80),'编号仅辅助核对，不表示该次已确认成功过绳',font=font,fill='white')
            frame=av.VideoFrame.from_ndarray(np.asarray(image),format='rgb24');frame.pts=n;frame.time_base=1/rate
            for packet in enc.encode(frame):target.mux(packet)
            n+=1
        for packet in enc.encode():target.mux(packet)
    with av.open(str(path)) as c:decoded=sum(1 for _ in c.decode(video=0))
    assert decoded==n==483
    return dict(file=path.name,frames=n,output_fps=7.5,audio=False,source=stem,
        annotation='Offline motion IDs aligned to body peaks, not certified rope-pass labels or online count times')


def report(allrows,windows,reviews):
    by={(r['variant'],Path(r['filename']).stem):r for r in allrows}
    table='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(by[v,s]['count']) for s in STEMS)+' |' for v in ORDER)
    comparison='\n'.join('| '+s+'.mp4 | '+str(by['full-native',s]['filename_reference'])+' | '+str(by['full-native',s]['v3'])+' | '+str(by['full-native',s]['count'])+' |' for s in STEMS)
    negatives='\n'.join('| '+LABELS[v]+' | '+' | '.join(str(next(w for w in windows if w['variant']==v)[k]) for k in ('preparation','suspect_initial','known_walking'))+' |' for v in ORDER)
    bodyconf=by['lite-native','16s_40']['body_valid_but_foot_uncertain_frames']
    text=f'''# 双脚跳与跑步式兼容候选：第三次修订

日期：2026-11-16。用户授权开发并回测七段录像。已完成逐事件运动复核、新候选与七段 × 五配置的 35 组测试。原 V3、模型和 Android APP 未改动，没有新 APK。

## 结论与当前限制

跑步式不再因左右交替直接被清零。Full 原帧率的新增三段为 20 / 40 / 52；Lite 原帧率也为 20 / 40 / 52。16s_40 恢复此前全部被拦的起落，并补回约 13.06 秒那次弱身体事件。

**16s_50 保留人工参考 50，新候选输出 52，差 2 已由用户明确接受，不再阻塞本轮离线验证。** 用户补充参考数也可能录入有误，但未确认更正，因此不重标为 52。原画面可对应连续起落，尚未逐一认证所有成功过绳；完整高清编号慢放继续保留作可选核对。验收说明见 `acceptance-policy.json`，接受该段差异不等于已证明任意场景误差均不超过 2。

旧绿色准备与走动窗口在本批均未计入；此前截到 35.200 秒强制结算多算迈步的具体前缀也不再增加该次。但这只说明已知例子改善，不表示所有结束/无绳动作边界已解决。

## Full 原帧率与旧 V3 对照

| 视频 | 文件名参考 | 旧 V3 | 新候选 |
| --- | ---: | ---: | ---: |
{comparison}

原有四段录像的参考主要来自字幕/原片计数，没有独立整段真值。新增 16s_50 的 50 由用户确认人工计数，52 与其差 2 已接受；20/40 按命名参考保留。表中总数接近不自动证明每次有效过绳正确。30s_110 的两个新增弱身体候选也需要进一步核验，不因 111 比 110 多一就随意删掉。

## 全部 35 配置

| 配置 | 10s_20 | 16s_40 | 16s_50 | 30s_110 | 30s_123 | 36s_100 | 60s_206 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
{table}

所有文件处理完整时长，不按标题秒数裁切。沿用精确源 PTS 的模型缓存；本轮不重跑/替换模型、不抽样已经推理的关键点冒充低帧率。不同采样条件的关键点先前已分别在取帧后重新推理。

10fps 仍有回退和漏计：16s_40 为 39（参考 40），成人片为 198（参考 206），且部分计数脚部证据不足。新候选没有在所有配置全面胜过旧版，不能据此直接部署到手机。

## 逐事件核对与计数单位

`../2026-11-16-alternating-review/` 保存新增三段所有 20 / 39 / 52 个原身体候选的原画面三联图，另有 16s_40 的 12.7～13.48 秒连续帧。该间隔约 13.06 秒可见一处原强通道漏掉的起落；弱通道记录高点 13.128 秒，在 13.162 秒提出，并由脚部证据支持。记录在 `manual-motion-review.json`，候选时间只用于对齐，不伪装成独立人工精确时标。

直接统计左右脚局部起伏会明显过多：16s_40 左脚 37、右脚 46，合计 83；较低脚踝局部周期也有 50。腿部摆动和支撑切换不等于一次过绳。因此左右脚均只作证据，不直接相加，计数候选来自身体的完整起落。

两个身体通道：强通道保持 2.8% 躯干尺度/30ms 平滑；弱通道使用原门槛下限 1.2%/30ms 平滑，弱事件只有脚部证据支持才计入。左右脚与较低脚踝 `max(leftY,rightY)` 各自跟踪，允许同步及交替模式，负相关/不对称不再作为走动的充分理由。

两身体提案峰值相距 ≤80ms 时合并，保留强通道；公共间隔 170ms，强通道可替代冲突弱事件而累计数不变。等待 180ms 汇集已经收到的证据，不按频率推算新事件。所有输出只使用决策时刻及之前信息。

## 置信度与活动状态

肩髋可靠时身体通道继续跟踪，脚踝不可靠只打断脚部通道。Lite 的 16s_40 有 {bodyconf} 帧属于“身体可靠、脚踝不确定”；原 V3 会把身体候选一起清掉，新候选不这样处理，没有插值或补造姿态。

另按原全身可靠条件同时回放强身体参考，35 组的参考提案时间和数量逐一匹配 V3，以确认变化来自置信度分流/新判定，而非偷偷修改旧周期核心。

1000ms 无可信脚部证据后进入等待；弱事件仍要求观察到脚部支持，从静止等待模式要求完整脚部周期。文件起始未知、或短时脚部样本不足时，部分强身体候选被保留并标为脚部不确定，不能把这些内部计数都称为已验证过绳。未来手机已完成入镜准备时可使用严格启动；此处没有改 APP 流程。

## 保留的准备/走动检查

已知绿色视频三个窗口，按代表高点统计：

| 配置 | 准备 0～3s | 可疑准备 4.3～4.8s | 走动 35.0～35.867s |
| --- | ---: | ---: | ---: |
{negatives}

新的行进拒绝需要多项同时成立：尺度增长、较低脚位置大体单向下移、其净位移明显大于身体周期范围。它是有限静止镜头条件下的规则，不是完整走路分类器。原地无绳跳、侧向移动、多人、强相机抖动等尚缺足够真人负例，不能宣称普遍可靠。

## 修订记录与证据

初版兼容候选恢复跑步式，但端点方向假设会误删一处正常跳跃并放过旧迈步，全部开发/回归结果保留在 `alternating-counter-v1`。第二次修订改用脚部行进连续性，仍有局部误拒，开发结果保留在 `alternating-counter-v2`。当前第三次修订增加相对身体运动的限制并分开置信度，参数/源码在回归前冻结。

- [跑步式恢复：旧 V3 与新候选](running40-recovery-slow.mp4)
- [13.06 秒的漏计恢复窗口](running40-missed-cycle-slow.mp4)
- [旧绿色准备动作检查](green-preparation-slow.mp4)
- [旧绿色片尾走动检查](green-walking-slow.mp4)
- [16s_50 完整起落编号慢放：人工参考仍为 50](16s_50-numbered-motion-review.mp4)
- [三段逐事件复核记录](../2026-11-16-alternating-review/manual-motion-review.json)

编号副本是离线对齐的起落编号，不是实时输出，也不是“52 次有效过绳”的人工真值。原视频未改；视频副本约四倍慢放且无音轨。

## 核验

- 45 个合成场景通过：同步/交替、强弱身体信号、模式切换、静止踏步、重复时间戳、缺失、脚踝短时低置信度与输出因果性；不是 45 段真人精度样本。
- 35 配置的输入/源码/模型/原视频哈希及原 V3/APP 未变，旧严格身体参考逐事件相同，计数累计与替代算术通过审计。
- 所有样本此前已被查看，开发集为新增三段及绿色已知负例，其余三段为回归；不能称独立盲测。需要新的未参与调参样例来验收。
- {len(reviews)} 个诊断/编号视频共 {sum(r['frames'] for r in reviews)} 帧重新解码检查通过。计数不使用这些副本。

人工 50 与输出 52 的差异已在当前样例上获得用户接受，不再要求先定位两个编号才能推进。剩余重点是低帧率、独立负例和妈妈手机实测。当前交付是完成本轮回归的兼容候选，尚未完成手机端准确率验收。
'''
    (OUT/'summary.md').write_text(text,encoding='utf-8')


def main():
    allrows=rows();windows=audit(allrows)
    reviews=[movie('16s_40',.2,3.2,'running40-recovery-slow.mp4'),
        movie('16s_40',12.7,13.6,'running40-missed-cycle-slow.mp4'),
        movie('30s_123',4.2,5.4,'green-preparation-slow.mp4'),
        movie('30s_123',34.7,35.6,'green-walking-slow.mp4'),numbered_review()]
    (OUT/'review-checks.json').write_text(json.dumps(reviews,ensure_ascii=False,indent=2),encoding='utf-8')
    report(allrows,windows,reviews)
    print('Audited 35 cases; produced report, 4 comparison clips and full numbered review',flush=True)


if __name__=='__main__':main()
