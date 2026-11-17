# 跳绳录像离线分析

当前只处理手机录好的视频，暂不修改实时摄像头和 APP 界面。

**当前 APP 已是 0.2.0-test。** 下文按时间保留旧基线与候选实验；早期 `analyze.ps1` / `run_baseline.py` 调用旧 `JumpCounter`，用于历史复现，不能当成当前 APP 算法。2026-11-17 两段中断重跳的新录像已通过 `test_interrupted_v020.py` 调用实际编译的 `LiveJumpCounter` 测试，结果见[当前 APP 中断录像基线](reports/2026-11-17-interrupted-v020-baseline/summary.md)。

同日新增交替、多次中断及正面单脚三段录像，用 `test_three_styles_v020.py` 原样复用上述打包/回放器测试，Full 原帧率为 113 / 73 / 103，20fps 为 112 / 76 / 99。详见[三种跳法当前 APP 基线](reports/2026-11-17-three-styles-v020-baseline/summary.md)，本轮同样未修改 APP 算法。

用户已更正交替 `34s_100` 的实际总数为 **113**，另外两段确认仍为 61、109。整段用户确认值记录在 `video-references.json`，当前对照见该报告的 `evaluation-current.json`；冻结运行输出保留原文件名参考口径。后续评估应按视频哈希优先读取用户确认参考，不能再次将旧文件名 100 当成真值。`45s_61` 约 35 秒“脚小跑、手不甩绳”的新复核也已加入报告和优化计划。

## 视频与实际次数

原始视频放在 `videos/`。文件名没有硬性要求，推荐使用 `慢速01.mp4`、`正常01.mp4`、`快速01.mp4`。

实际次数可以直接在聊天中按文件名告知，或填写 `samples.csv` 的 `actual_count`。不确定时留空或注明待核对，不填估计值。

2026-11-16 用户采用 `30s_123.mp4` 命名：最后的 `123` 为整段视频的实际次数，前面的时间仅作标签，不用于裁切。批量基线工具 `run_baseline.py` 按这个规则读取次数，只用于结果对照，不向模型或计数器提供标签。

采样建议见 [录像采样说明](../docs/video-sampling-guide.md)。

## 已准备的工具

- 工程内 `.venv` 已安装 MediaPipe 0.10.32、PyAV 16.0.1 等依赖，不修改全局 Python 环境。
- `extract_video.py` 使用 APP 里已有的 Full / Lite 模型文件，按视频显示时间戳运行，不以电脑处理耗时充当视频时间。
- 关键点中心、身体尺度、置信度规则按当前 `PoseEngine.kt` 对齐；计数通过 `android-counter/tools/replay-csv.ps1` 调用 APP 已编译的 Kotlin `JumpCounter`，没有另写一套 Python 计数器。
- 降采样发生在姿态推理之前，每个采样配置重新运行模型，便于区分原视频采样与低采样率下的表现。
- 输出 `frames.csv`、每帧关键点与失败原因 `landmarks.jsonl`、首帧方向检查图、提取信息 `extraction.json`、计数摘要 `counting.txt`。

示例（从仓库根目录执行）：

```powershell
.\offline-counter\analyze.ps1 -VideoPath '.\offline-counter\videos\快速01.mp4' -ActualCount 60
.\offline-counter\analyze.ps1 -VideoPath '.\offline-counter\videos\快速01.mp4' -Model lite -SampleFps 15 -ActualCount 60
```

这里的 60 仅为命令格式示例，必须替换为实测次数；不知道时省略 `-ActualCount`。输出默认放入 `reports/` 的独立运行目录，不覆盖已有结果。

固定计数核心，批量比较 Full / Lite 与标准 / 最高灵敏度：

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_baseline.py --out .\offline-counter\reports\2026-11-16-baseline --workers 2
```

该工具读取完整原视频，不应用 APP 的准备倒数或训练截止时间，不改变计数核心。`results.json` 区分处理完成与失败配置，并记录源码、视频和模型哈希。相同运行目录只可复用匹配源文件与配置的提取结果。

## 验证与限制

已用官方姿态照片生成的静态开发测试片，检查视频解码、模型加载、33 点输出、时间轴、CSV 和 Kotlin 回放连通性。这不是用户的跳绳样本，也不是准确率验收。

Windows CPU 与 Android GPU 的推理表现可能不同，均匀降采样也不能完整模拟实时丢帧。离线调参后仍需在未参与调参的录像上检验，最终再回到目标手机验证。

原始录像不改动、不上传；视频和分析输出默认不纳入版本控制。若视频缺少可靠时间戳，工具会中止并要求检查，而不会假造时间轴。

## 固定基线的事件诊断

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\diagnose_baseline.py
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\build_diagnostic_clips.py
```

读取 `2026-11-16-baseline` 的 Full / 最高灵敏度轨迹。`TraceCounter.java` 观察实际编译核心的状态，不替换算法；最终计数必须与基线相同。结果位于 `reports/2026-11-16-diagnosis`，包含计数事件、候选拒绝原因、连续画面和 4 倍慢放副本。副本省略音轨，原始视频不变。具体片段与结论见该目录 `summary.md`。

## 方案一离线候选

`java/AdaptivePeakCounter.java` 是独立局部峰谷候选，未连接 Android APP。`run_peak_experiment.py` 编译候选与检查程序，按事先登记的 dev / regression / holdout 分组运行；holdout 要求候选源码匹配 `freeze.json`。

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_peak_experiment.py --out .\offline-counter\reports\2026-11-16-peak-experiment-v1 --group dev
```

冻结后各组结果、全部事件、源代码快照和对照片保存在该试验目录。用户已确认文件名次数来自字幕或视频自带计数；这些数字是参考标签，不是人工逐跳核验真值。完整结论见试验目录 `summary.md`，不能把静态/合成检查或总数接近直接称为真实准确率。

## 方案二离线候选

`joint_features.py` 从每个方案一局部峰谷事件的历史关键点计算特征；`java/JointMotionGate.java` 在不新增跳跃事件的前提下，比较脚部过滤与手部/尺度证据必需的保守版本。不确定事件保留并单独统计。原 APP 和方案一核心保持不变，方案一回放器只收集自身三个 Java 文件，以免后续实验文件进入原试验的源码快照。

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\audit_joint_features.py
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_joint_experiment.py --group dev
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_joint_experiment.py --group regression
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\build_joint_reviews.py
```

脚部版本批结果为 109 / 129 / 102 / 206，拦下 1 次已确认走路；保守联合版没拦住该事件。21 个不确定事件仍被保留，不代表已通过准确率验收。完整结论见 [方案二报告](reports/2026-11-16-joint-experiment-v1/summary.md)，包含源码快照、冻结参数、逐事件轨迹、未解决问题与原画面四倍慢放。

## 组合继续验证：模型与采样率

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\validate_combined_counter.py --workers 2
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\validate_combined_precise.py
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\review_combined_validation.py
```

第一条保留原采样工具的历史结果；第二条用精确源 PTS 取帧复测相同 20 配置；第三条核对完整性并生成报告、原画面与计数四倍慢放。新轮复测仅复用源帧序号完全一致的推理缓存，其余重新推理。

新做降采样实验请使用 `extract_video_precise_sampling.py`（命令参数与原 `extract_video.py` 相同）。原工具在部分 30fps 视频请求 15fps 时，先取整毫秒再选帧会引入 33/67/100ms 间隔波动，继续保留它是为了复现历史实验。精确取帧只改变采样决定，模型接收的仍是原有整数毫秒时间戳。

当前组合在快跳、较低输入帧率下仍有明显事件减少，主要发生在身体起跳未被触发，而非脚部过滤误删。不能直接把字幕总数作为准确率验收。完整结果见 [组合精确采样验证报告](reports/2026-11-16-combined-precise-sampling-v2/summary.md)。APP、模型文件及计数和过滤核心未改动。

## 弱身体信号的脚部周期辅助

`java/FootAssistedCounterV3.java` 是独立新候选，保留原身体和走动过滤，另检测脚踝周期并核对共同运动；用 180ms 观察窗口合并，防止重复及误删原身体事件。准备保护使用活动状态，历史失败的相对范围保护已关闭。v1/v2 及其结果保留，未修改旧核心。

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_foot_assist_v3.py --group dev
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_foot_assist_v3.py --group regression
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\review_foot_assist.py
```

报告工具同时审计三版历史，需保留 v1/v2 的实验目录；新一轮运行遇到冻结哈希变化时必须新建输出目录，不能覆盖旧快照。新增事件均有脚部轨迹，不按节奏推算，仍未逐跳人工核验全部有效过绳。

当前 10fps 和文件/计时结束的待确认事件仍有失败，不应直接复用 `flush()` 到正式训练结束流程。完整表格、事件来源与原画面慢放见 [脚部辅助 v3 报告](reports/2026-11-16-foot-assist-v3/summary.md)。本轮没有生成 APK。

## 新增跑步式样例的固定版本测试

用户新增 `10s_20.mp4`、`16s_40.mp4`、`16s_50.mp4`，确认后两段为跑步式。使用冻结 V3，不调参数、不更换模型，按完整文件测试五个配置：Full/Lite 原帧率、Full20/15/10fps。

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\test_added_samples_v3.py
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\review_added_samples_v3.py
```

Full 原帧率的最终结果为 20 / 0 / 0；两个跑步式分别已有 39 / 52 个身体周期候选，主要被走动过滤及活动检查拒绝。10fps 的 20 / 38 / 51 不能解读成更可靠，因为脚部历史不足使过滤层保留了更多不确定事件。完整计数阶段分解、15 配置、原画面慢放与冻结审计见 [新增样例报告](reports/2026-11-16-added-samples-v3/summary.md)。本轮只测试，未修改计数算法与 APP。

## 当前兼容候选：双脚跳与跑步式

当前独立候选为 `java/AlternatingJumpCounterV3.java`，与历史 `FootAssistedCounterV3.java` 分开保存。它跟踪左右脚和较低脚踝作为证据，由强/弱身体周期提出计数，允许交替脚，分开身体/脚部置信度。

```powershell
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_alternating_counter_v3.py --group dev
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\run_alternating_counter_v3.py --group regression
.\offline-counter\.venv\Scripts\python.exe .\offline-counter\review_alternating_counter.py
```

35 配置回归完成、45 个合成场景通过。Full/Lite 原帧率下新增三段均为 20 / 40 / 52；用户接受最后一段相对人工参考 50 的差 2 次，参考未改。旧绿色准备/走动窗口仍为 0，具体旧截止前缀误计已消除；10fps 仍有偏差，手机端尚未验收。

完整结果、冻结记录、用户验收范围和编号慢放见 [当前兼容候选报告](reports/2026-11-16-alternating-counter-v3/summary.md)。APP 尚未接入该候选，没有新 APK。
