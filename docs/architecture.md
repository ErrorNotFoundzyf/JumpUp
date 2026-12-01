# JumpUp 技术设计

JumpUp 面向一个人能在家完成的跳绳训练。训练期间，手机要离人足够远才能拍到全身，所以站位确认、倒数、节奏反馈和结束提醒都由应用自动完成。记录和推理均在手机上完成。

```mermaid
flowchart LR
    Camera[CameraX 相机帧] --> Pose[MediaPipe Pose Landmarker]
    Pose --> Counter[动作候选与计数]
    Counter --> Workout[训练状态机]
    Workout --> UI[训练界面]
    Workout --> Voice[离线语音]
    Workout --> Store[(SQLite)]
    Store --> History[训练记录与计时最佳]
```

## 组件职责

| 组件 | 职责 |
| --- | --- |
| [PoseEngine](../android-counter/app/src/main/java/cn/family/jumpcounter/PoseEngine.kt) | 运行设备端姿态推理，检查关键点可见性。初始化优先使用 GPU，GPU 不可用时使用 CPU。 |
| [FrozenJumpCounter](../android-counter/app/src/main/java/cn/family/jumpcounter/counter/FrozenJumpCounter.java) | 在短窗口内分析身体起落、脚部和手部轨迹。对动作候选结合分类分数和上下文做确认。 |
| [WorkoutController](../android-counter/app/src/main/java/cn/family/jumpcounter/Workout.kt) | 管理入镜、倒数、训练、休息、暂停和结算。按时间或计数结束本组，并界定哪些帧能计入当前训练。 |
| [VoiceCoach](../android-counter/app/src/main/java/cn/family/jumpcounter/VoiceCoach.kt) | 播放内置中文提示音，包括倒数、次数与训练阶段提示。 |
| [WorkoutStore](../android-counter/app/src/main/java/cn/family/jumpcounter/WorkoutStore.kt) | 持久化结果、分组明细、修正次数和进度快照。JSON 恢复按记录标识去重。 |

## 关键取舍

- **优先处理当前画面。** 相机分析队列只保留最新帧，避免推理跟不上相机时累积延迟。计数使用帧的时间戳划定有效训练范围。
- **训练节奏与计数分开。** 训练状态机处理时间与阶段，计数器专注识别动作。暂停、切换组别和结算时可以明确封闭本段的计数范围。
- **用实际记录做统计。** 完整的计时训练按设定时长比较最高次数，分组训练和手动补记进入历史记录。手动修正保留原始自动次数。
- **默认只在设备上处理。** 应用不保存相机画面，训练记录写入本地数据库。用户可主动导出备份；排查计数问题时也可开启并导出关键点日志。

姿态计数只能依据可见的人体动作推断跳绳，无法直接确认绳子是否每次经过脚下。将镜头对准全身，可以为小幅跳跃及交替脚跳提供更完整的证据。
