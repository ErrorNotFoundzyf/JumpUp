# Android 工程

JumpUp 是原生 Android 应用。启动入口为 `JumpUpActivity`，构建配置位于 [`app/build.gradle.kts`](app/build.gradle.kts)。

## 环境

- JDK 17，Gradle 使用仓库自带的 Wrapper。
- Android SDK Platform 37.0 和 Build-Tools 37.0.0。
- 运行设备需要 Android 8.0（API 26）或以上及可用摄像头。

用 Android Studio 打开本目录并同步 Gradle，或在本目录运行：

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Windows 将 `./gradlew` 换成 `.\gradlew.bat`。安装包在 `app/build/outputs/apk/debug/app-debug.apk`。首次构建需要下载工具和依赖，模型与语音文件随源码提供。

## 验证

| 检查 | 命令和覆盖范围 |
| --- | --- |
| JVM 单元测试 | `:app:testDebugUnitTest`，覆盖训练状态、倒数节奏、暂停恢复和统计规则。 |
| 静态检查 | `:app:lintDebug`。 |
| 设备集成检查 | 连接测试设备后运行 `:app:connectedDebugAndroidTest`，检查姿态模型、语音资源、本地数据库和界面流程。 |

GitHub Actions 在提交时构建应用和设备测试包，并运行 JVM 单元测试及 lint。

## 本地数据

全新安装没有预置的训练记录。若从早期开发版覆盖安装，升级数据库会一次性清理旧的训练记录和未完成训练。需要保留的历史可在升级前从「设置 → 导出备份」保存，之后再导入。

[MediaPipe 模型许可](app/src/main/assets/MEDIAPIPE-LICENSE.txt)和[语音资源说明](app/src/main/assets/voice/README.md)随工程提供。

设备集成检查使用 [MediaPipe 官方姿态示例图](https://storage.googleapis.com/mediapipe-assets/pose.jpg)。
