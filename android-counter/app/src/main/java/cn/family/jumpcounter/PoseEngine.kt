package cn.family.jumpcounter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3
import kotlin.math.hypot

data class PosePoint(val x: Float, val y: Float, val visible: Boolean)
data class PoseFrame(
    val at: Long, val points: List<PosePoint>, val width: Int, val height: Int,
    val bodyY: Double, val scale: Double, val bodyReliable: Boolean, val feetReliable: Boolean, val inferenceMs: Long
) {
    val reliable: Boolean get() = bodyReliable && feetReliable
    fun counterFrame() = AlternatingJumpCounterV3.Frame(at, bodyY, scale, bodyReliable,
        points.getOrNull(23)?.y?.toDouble() ?: 0.0, points.getOrNull(24)?.y?.toDouble() ?: 0.0,
        points.getOrNull(27)?.y?.toDouble() ?: 0.0, points.getOrNull(28)?.y?.toDouble() ?: 0.0, feetReliable)
}

/** Created, called and closed on the same dedicated analysis thread (GPU requirement). */
class PoseEngine(context: Context, model: String, useGpu: Boolean) : AutoCloseable {
    val delegateName: String
    private val landmarker: PoseLandmarker
    private var lastTimestamp = -1L

    init {
        fun create(delegate: Delegate): PoseLandmarker {
            val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath(model).setDelegate(delegate).build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .setMinPoseDetectionConfidence(0.5f)
                .setMinPosePresenceConfidence(0.5f)
                .setMinTrackingConfidence(0.5f)
                .build()
            return PoseLandmarker.createFromOptions(context, options)
        }
        if (useGpu) {
            var gpu = true
            landmarker = try { create(Delegate.GPU) } catch (_: RuntimeException) {
                gpu = false; create(Delegate.CPU)
            }
            delegateName = if (gpu) "GPU" else "CPU（GPU 不可用）"
        } else { landmarker = create(Delegate.CPU); delegateName = "CPU" }
    }

    fun process(proxy: ImageProxy, front: Boolean, at: Long): PoseFrame {
        val started = SystemClock.uptimeMillis()
        // CameraX handles row/pixel strides in toBitmap; no assumption of tightly packed RGBA.
        val raw = proxy.toBitmap()
        val matrix = Matrix().apply {
            postRotate(proxy.imageInfo.rotationDegrees.toFloat())
            if (front) postScale(-1f, 1f)
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        val timestamp = maxOf(at, lastTimestamp + 1)
        lastTimestamp = timestamp
        try {
            val image = BitmapImageBuilder(upright).build()
            val result = try { landmarker.detectForVideo(image, timestamp) } finally { image.close() }
            val points = result.landmarks().firstOrNull()?.map {
                PosePoint(it.x(), it.y(), it.visibility().orElse(0f) >= 0.55f && it.presence().orElse(0f) >= 0.5f)
            }.orEmpty()
            fun valid(i: Int) = points.getOrNull(i)?.let { it.visible && it.x in .02f..0.98f && it.y in .02f..0.98f } == true
            // A briefly occluded ankle must not discard an otherwise reliable body cycle.
            val bodyReliable = listOf(11, 12, 23, 24).all(::valid)
            val feetReliable = listOf(27, 28).all(::valid)
            val hipY = if (points.isNotEmpty()) (points[23].y + points[24].y) / 2.0 else 0.0
            val shoulderY = if (points.isNotEmpty()) (points[11].y + points[12].y) / 2.0 else 0.0
            val dx = if (points.isNotEmpty()) ((points[23].x + points[24].x - points[11].x - points[12].x) / 2.0) * upright.width / upright.height else 0.0
            val scale = hypot(dx, hipY - shoulderY)
            return PoseFrame(at, points, upright.width, upright.height,
                hipY * .7 + shoulderY * .3, scale, bodyReliable, feetReliable,
                SystemClock.uptimeMillis() - started)
        } finally {
            if (upright !== raw) upright.recycle()
            raw.recycle()
        }
    }
    override fun close() = landmarker.close()
}
