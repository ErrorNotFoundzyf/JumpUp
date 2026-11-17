# 跳绳计数 · 原生安卓验证版

这是原生 Kotlin / CameraX / MediaPipe APP，不是网页或 WebView。用于先验证妈妈手机上的实时计数表现，暂不实现完整多组训练和历史数据库。

当前版本：0.2.0-test。接入经过七段录像验证的「身体周期＋脚部辅助」V3 兼容方案，支持双脚跳和跑步式。安卓移植与离线计数已核对一致，妈妈手机上的实际准确率与速度仍待试跳。

## 当前功能

- 本地 Full / Lite 模型切换；GPU 优先（初始化失败回落 CPU）或手动 CPU。
- 前后摄像头切换、人体关键点叠加、全身入镜检查。
- 30 / 60 / 120 / 180 秒单轮训练，结束提示音。
- 单人操作：靠近手机先点开始，预留 5 秒走到位置；全身稳定入镜后自动倒数 3 秒开始。尚未入镜则一直等待，不消耗训练时间；倒数中出框会回到等待并重新倒数。
- 手动暂停与接续；继续也采用「先点击 → 5 秒就位 → 等待稳定入镜 → 3 秒倒数」流程，保留剩余时间和次数。切后台或锁屏自动暂停。
- 使用离线验证的固定计数参数，移除旧版灵敏度三档。
- 显示实际识别频率、处理耗时；填写人工次数并导出 CSV（不含视频）。
- 保存最近一次简要成绩与选择的设置。当前训练只在进程内接续；进程被终止后不会自动恢复。
- 模型与运行库随 APK 提供；最终清单移除 INTERNET / ACCESS_NETWORK_STATE 权限，不申请麦克风、不录像。

## 运行范围与限制

Android 8.0（API 26）及以上；APK 包含依赖提供的 arm64-v8a / armeabi-v7a / x86_64 原生库，具体以构建产物检查为准。

按单人、固定手机、全身清楚入镜、普通双脚或跑步式单摇设计。摄像头附近保持良好光线，不要逆光；站位以画面和绿色骨架为准，而非固定距离。脚踝短暂置信度不足时，身体周期独立保留；开始前仍要求全身和双脚稳定入镜。

**算法统计人体起伏周期，尚不能独立确认绳子成功过脚；空跳、屈膝、走动可能误计数。合成单测或模型加载通过都不代表真实跳绳准确率通过。**

准备、暂停与休息（后续功能）不参与计数。身体候选在回落确认后等待约 180ms 合并脚部证据。到点先响提示音，关闭采样时间窗口，等待约 200ms 及分析线程中的在途结果，再结算已确认候选；不使用截止后的动作补全未完成周期。暂停同样结算，继续时重建运动历史并累加原次数。慢设备可能等待更久；不会重跑视频。所有声音均为提示音，未加入数字语音播报。

## 构建

Android Studio 打开本目录，通过 SDK Manager 准备 SDK 37，并由 IDE 生成本机的 `local.properties`。项目按 JDK 17 配置；原开发机曾使用 E 盘工具链，`build-local.ps1` 仅作为该机器的便利脚本，新机器可直接使用 Gradle wrapper。

本机命令行可执行：

```powershell
.\build-local.ps1
```

脚本优先复用 E 盘 Gradle 9.4.1 与 JDK 17，将可写 Gradle 缓存放在工程内。首次构建需下载依赖，若本机代理需要则加 `-ProxyPort 7897`。应用运行不依赖该代理。

通用环境可用 Gradle wrapper：

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

需要在 `local.properties` 指定 SDK，使用 JDK 17；不要提交本机绝对路径或签名密钥。发布给妈妈使用的 APK 位于仓库根目录 `deliverables/`（交付后生成），常规构建产物在 `app/build/outputs/apk/debug/`。

当前使用 Android 调试签名，仅供家庭验证。同一签名可覆盖安装；签名文件已保存在本工程 `.keys/debug.keystore`（已忽略，不提交），请保留，后续不要换签名后要求妈妈卸载重装。这是标准调试密钥，不用于商业发布。

仓库不包含上述本地密钥。新克隆没有 `.keys/debug.keystore` 时，Gradle 使用默认 Android 调试签名即可构建；原开发机存在该文件时仍使用原密钥。两种签名不同，新机器生成的默认签名 APK 不能直接覆盖由原密钥签名的旧安装包。

## 验证

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

- JVM 测试：23 项通过，覆盖原有计时准备流程及新方案的双脚/交替脚、弱身体信号、脚踝暂时遮挡、暂停接续、迟到帧、截止与待结算候选。
- `tools/verify-offline-parity.py`：实际安卓 Java 源码通过 45 个合成场景，35/35 视频配置的逐帧状态、候选和决策与冻结实验一致，两个截断探针通过。复用离线工程冻结数据，无需再次推理模型。
- `tools/verify-live-replay.ps1`：用构建出的实际 Java/Kotlin 类验证实时适配器与导出器，35/35 配置逐帧次数、结算总数以及导出再回放均一致；另覆盖空分段、暂停接续、未完成周期和脚踝置信度丢失。
- 设备集成测试：`cn.family.jumpcounter.ModelSmokeInstrumentation`，用官方公开姿态图片分别验证 Full / Lite 本地模型加载与 33 点输出。测试 APK 不发给妈妈。
- 模型文件来源：Google 官方 `mediapipe-models/pose_landmarker/.../float16/1/`；许可证在 `app/src/main/assets/MEDIAPIPE-LICENSE.txt`。
- Android 测试图片来源：`https://storage.googleapis.com/mediapipe-assets/pose.jpg`，仅作开发集成检查，不在主 APK 中。

详细人工测试步骤见 [真机试用指南](../docs/counter-test-guide.md)。

## 在电脑回放测试日志

用户导出 CSV 后，可直接回放同一批已识别的运动数据，不需要反复安装 APK，也不需要视频：

```powershell
.\tools\replay-csv.ps1 -CsvPath 'D:\path\jump-test.csv'
```

先构建当前代码；工具按日志版本调用实际编译的计数器。新版日志明确记录 begin/end 分段、身体与脚部独立可靠性、髋/踝位置及完整精度，并检查每帧次数和结算总数一致。旧版日志仍按旧 `JumpCounter` 回放，分段通过时间归零推断。CSV 只能验证计数逻辑，不能重跑姿态模型；只有总数标签也不能区分每次漏数与多算。

本版交付和验证记录见 [0.2.0 验证记录](../docs/counter-validation-v0.2.0.md)。冻结离线目录保持不变，原 `JumpCounter.kt` 留作历史基线。
