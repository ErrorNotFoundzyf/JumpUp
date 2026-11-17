package cn.family.jumpcounter

import cn.family.jumpcounter.counter.AlternatingJumpCounterV3

/** UI-thread adapter. Each active segment has fresh motion history and a fixed time window. */
class LiveJumpCounter {
    private var engine: AlternatingJumpCounterV3? = null
    private var completed = 0
    private var from = Long.MAX_VALUE
    private var until = Long.MIN_VALUE
    val count: Int get() = completed + (engine?.count ?: 0)
    val phase: String get() = engine?.lastReason ?: "segment_closed"
    val hint: String get() = when {
        phase.startsWith("count_") -> "已确认起落 · 双脚跳 / 交替脚均可"
        phase == "reject_opposed_approach_motion" -> "检测到向手机移动，请保持原地跳绳"
        phase == "reject_inactive_without_complete_foot_cycle" -> "等待清楚的起落与脚部动作"
        else -> "正在分析身体起落与脚部动作"
    }

    fun beginSegment(start: Long, end: Long) {
        check(engine == null) { "Previous segment must be settled before resuming" }
        require(end > start)
        from = start; until = end
        // Normal start, exactly as validated offline. Disable unbounded diagnostic lists on phones.
        engine = AlternatingJumpCounterV3(false, false)
    }

    fun closeWindow(cutoff: Long) { until = minOf(until, cutoff) }

    fun update(frame: AlternatingJumpCounterV3.Frame): Boolean {
        val current = engine ?: return false
        if (frame.t() < from || frame.t() >= until) return false
        current.update(frame)
        return true
    }

    /** Resolve only already-confirmed proposals with evidence captured inside this segment. */
    fun finishSegment() {
        val current = engine ?: return
        current.flush()
        completed += current.count
        engine = null
        from = Long.MAX_VALUE; until = Long.MIN_VALUE
    }

    fun reset() {
        engine = null; completed = 0
        from = Long.MAX_VALUE; until = Long.MIN_VALUE
    }
}
