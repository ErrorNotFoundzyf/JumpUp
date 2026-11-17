package cn.family.jumpcounter

import cn.family.jumpcounter.counter.AlternatingJumpCounterV3.Frame

/** Explicit segment markers make pause/resume replayable even for empty/very short segments. */
object CounterTrace {
    const val ALGORITHM = "alternating-body-foot-v3"
    const val HEADER = "event,segment,t_ms,body_y,scale,body_reliable,hip_l,hip_r,ankle_l,ankle_r,feet_reliable,inference_ms,count,result_fps,phase\n"
    fun marker(event: String, segment: Int, t: Long, count: Int): String =
        listOf(event, segment, t, "", "", "", "", "", "", "", "", "", count, "", "").joinToString(",") + "\n"
    fun sample(segment: Int, start: Long, f: Frame, inferenceMs: Long, count: Int, fps: Double, phase: String): String =
        listOf("frame", segment, f.t() - start, f.body(), f.scale(), f.reliable(), f.hipL(), f.hipR(),
            f.ankleL(), f.ankleR(), f.feetReliable(), inferenceMs, count, fps, phase).joinToString(",") + "\n"
}
