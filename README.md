<div align="center">
  <img src="android-counter/app/src/main/res/drawable-nodpi/jumpup_logo.png" width="104" alt="JumpUp 应用图标">
  <h1>JumpUp · 跳绳助手</h1>
  <p><strong>立好手机，走进画面，听到「开始」就开跳。</strong></p>
  <p>用手机摄像头完成跳绳计数、语音训练和记录回顾的原生 Android 应用。</p>
  <p><a href="https://github.com/ErrorNotFoundzyf/JumpUp/releases/latest"><strong>下载 Android APK</strong></a> &nbsp;·&nbsp; <a href="#三步开始">使用方法</a> &nbsp;·&nbsp; <a href="docs/architecture.md">技术设计</a> &nbsp;·&nbsp; <a href="android-counter/README.md">构建说明</a></p>
  <p>Android 8.0+ · 中文语音 · 离线运行 · 无需账号</p>
  <a href="https://github.com/ErrorNotFoundzyf/JumpUp/actions/workflows/android.yml"><img src="https://github.com/ErrorNotFoundzyf/JumpUp/actions/workflows/android.yml/badge.svg?branch=main" alt="Android 构建检查"></a>
</div>

## 三步开始

1. **选训练方式。**「计时跳」到点结束，适合挑战固定时长。「分组跳」按每组次数达标，可设置组数及组间休息。
2. **让全身入镜。** 将手机立稳，镜头拍到头和脚。站稳后，应用语音倒数并开始训练，无需走回手机旁操作。
3. **回顾结果。** 查看用时、次数和每组明细，按日期筛选记录，并和自己相同时长的最佳成绩比较。

| 功能 | 体验 |
| --- | --- |
| 训练助手 | 实时显示次数和时间。可选每 10 或 50 次报数，组间休息结束前有语音提醒。 |
| 暂停与恢复 | 暂停保留本组次数和用时。恢复训练前重新确认站位，应用意外退出后可找回最近保存的进度。 |
| 记录管理 | 支持手动补记、修改和删除。自动训练的修正结果与原始次数分开保存。换手机时可手动导入 JSON 备份。 |

## 从摄像头到训练记录

**CameraX 取帧 → MediaPipe 提取姿态 → 动作候选与确认 → 训练结算 → SQLite**

计数器根据身体的周期性起落提出候选，结合脚部、手腕和相邻动作的证据确认，降低走动或整理绳子时的误计。训练状态机独立管理倒数、训练、休息和暂停，统一控制界面、语音和记录保存。[查看组件职责和数据流](docs/architecture.md)。

相机画面在设备上处理，应用不录制或上传视频。计数依赖姿态和站位，遮挡、取景不全或光线不足时可能漏计或误计。

## 下载与构建

- **直接体验：** 在 [GitHub Releases](https://github.com/ErrorNotFoundzyf/JumpUp/releases/latest) 下载 APK。全新安装从空训练记录开始。
- **从源码构建：** 用 Android Studio 打开 [`android-counter/`](android-counter/)。工程包含所需的模型和语音资源。[开发环境与验证命令](android-counter/README.md)。
