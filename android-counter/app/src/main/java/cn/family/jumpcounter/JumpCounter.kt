package cn.family.jumpcounter

import kotlin.math.*

/** Causal image-space bounce counter. Counts movement cycles, not verified rope passes. */
class JumpCounter(var sensitivity: Double = 0.045) {
    var count = 0; private set
    var phase = "寻找起跳"; private set
    var signal = 0.0; private set
    private var lastTime = -1L
    private var filtered = Double.NaN
    private var valley = 0.0
    private var peak = 0.0
    private var stage = 0
    private var started = 0L
    private var lastCount = -1000L

    fun reset() { count = 0; lastCount = -1000; breakCycle() }
    fun breakCycle() { lastTime = -1; filtered = Double.NaN; stage = 0; phase = "寻找起跳" }

    fun update(timeMs: Long, bodyY: Double, bodyScale: Double, reliable: Boolean): Boolean {
        if (!reliable || !bodyY.isFinite() || !bodyScale.isFinite() || bodyScale < 0.03) {
            breakCycle(); phase = "全身未入镜"; return false
        }
        if (timeMs <= lastTime) return false
        val gap = if (lastTime < 0) 0 else timeMs - lastTime
        // Missing a sizeable part of a fast cycle must never join two unrelated movements.
        if (lastTime < 0 || gap > 250) {
            filtered = bodyY; valley = bodyY; peak = bodyY; stage = 0
            lastTime = timeMs; signal = 0.0; return false
        }
        val alpha = 1.0 - exp(-gap / 30.0)
        filtered += alpha * (bodyY - filtered)
        lastTime = timeMs
        val amplitude = sensitivity * bodyScale
        signal = (valley - filtered) / bodyScale
        when (stage) {
            0 -> {
                phase = "寻找起跳"
                valley = max(valley, filtered)
                // Follow a slowly moving standing baseline instead of keeping an obsolete valley.
                if (valley - filtered < amplitude) valley += (filtered - valley) * 0.015
                // Track the next ascent immediately. Debouncing ascent against the previous
                // landing suppresses the first part of a perfectly valid fast jump.
                if (valley - filtered >= amplitude) {
                    stage = 1; peak = filtered; started = timeMs
                }
            }
            1 -> {
                phase = "上升 / 顶点"
                peak = min(peak, filtered)
                if (timeMs - started > 1100) {
                    stage = 0; valley = filtered
                } else {
                    val returned = filtered - peak
                    if (returned >= amplitude * 0.55) phase = "回落确认"
                    if (returned >= max(amplitude * 0.55, (valley - peak) * 0.72) && timeMs - started >= 60) {
                        // This sample may already confirm a complete return. Requiring a
                        // separate FALLING frame can miss it and merge the next jump.
                        stage = 0; valley = filtered
                        if (timeMs - lastCount >= 170) {
                            count++; lastCount = timeMs; phase = "完成一次"; return true
                        }
                    }
                }
            }
        }
        return false
    }
}
