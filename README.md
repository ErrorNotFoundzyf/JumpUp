# JumpUp

为家庭自用开发的原生安卓跳绳计数 APP。使用 CameraX 和本地 MediaPipe Pose Landmarker 实时分析身体动作，提供定时计数、入镜后倒数、暂停/继续及测试日志导出。核心运行无需账号或服务器，不录制、上传摄像头画面。

当前版本为 **1.2.12**，应用名称「跳绳助手」。首页提供计时跳、分组跳和计时最佳记录，训练记录页支持日期筛选、手动补记、编辑与删除，语音和 SQLite 均在手机本地运行。

计数引擎使用 `app-v1-2026-11-18` 冻结基线，包含动作分类、手脚与中断判断、单侧恢复和异常人体区域重检测。Java 计数引擎的 26 组本地关键点回放与冻结版一致。详细说明见 [Android 工程说明](android-counter/README.md)。

产品范围见 [产品需求文档](docs/jump-rope-app-prd.md)。

## 目录

| 路径 | 内容 |
| --- | --- |
| [android-counter/](android-counter/) | Android 工程、Full/Lite 模型、单元测试及日志回放工具 |
| [offline-counter/](offline-counter/) | 视频关键点提取、固定算法回放及历史候选实验源码 |
| [docs/](docs/) | 产品需求、试用指南、验证记录和优化设计 |
| [deliverables/](deliverables/) | 本地试用说明和 APK 校验记录；APK 文件本身不入库 |

## 构建 Android APP

使用 Android Studio 打开 `android-counter/`。项目按 JDK 17、Android SDK 37、Gradle 9.4.1 配置；SDK 路径由 Android Studio 生成的 `local.properties` 指定，不提交本机 SDK 路径。

Windows 命令行构建：

```powershell
cd android-counter
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

构建产物为 `android-counter/app/build/outputs/apk/debug/app-debug.apk`。模型已随源码提供；首次构建需下载 Gradle 和依赖，APP 安装后核心功能可离线运行。

若本机已有 `android-counter/.keys/debug.keystore`，构建继续使用该密钥，以便覆盖安装旧测试版。新克隆且没有该文件时，使用 Android 的默认调试签名；它不能直接覆盖由原家庭测试密钥签名的安装包。原密钥请在本地单独备份，不上传仓库。

详细功能、运行限制与设备测试说明见 [Android 工程说明](android-counter/README.md)和[手机试用指南](docs/counter-test-guide.md)。

## 离线分析

```powershell
python -m venv offline-counter/.venv
.\offline-counter\.venv\Scripts\python.exe -m pip install -r offline-counter/requirements.txt
```

再按 [离线分析说明](offline-counter/README.md)准备自己的录像并执行相应工具。原始视频、手机 CSV、模型推理缓存和历史实验报告均保留在本地，不随源码上传。因此，依赖这些历史文件的完整回归脚本需要相应本地数据才能运行，仓库本身不构成完整数据集。

关键点模型使用 APP 内同一份 Full/Lite 文件；离线电脑 CPU 推理与目标手机 GPU 输出、采样节奏可能不同，最终效果仍需真机验证。

第三方模型声明见 [MediaPipe 许可证](android-counter/app/src/main/assets/MEDIAPIPE-LICENSE.txt)。
