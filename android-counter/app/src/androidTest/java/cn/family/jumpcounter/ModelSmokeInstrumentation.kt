package cn.family.jumpcounter

import android.app.Instrumentation
import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker

/** Device-side integration check: packaged native libs + both real model bundles + known pose. */
class ModelSmokeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    override fun onStart() {
        val messages = mutableListOf<String>()
        try {
            val bitmap = context.assets.open("pose.jpg").use { BitmapFactory.decodeStream(it) }
                ?: error("Pose fixture missing")
            try {
                for (model in listOf("pose_landmarker_full.task", "pose_landmarker_lite.task")) {
                    val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(model).setDelegate(Delegate.CPU).build())
                        .setRunningMode(RunningMode.IMAGE).build()
                    PoseLandmarker.createFromOptions(targetContext, options).use { detector ->
                        val image = BitmapImageBuilder(bitmap).build()
                        val result = try { detector.detect(image) } finally { image.close() }
                        check(result.landmarks().size == 1) { "$model did not detect the fixture person" }
                        check(result.landmarks()[0].size == 33) { "$model landmark count differs" }
                        messages += "$model: detected 1 person / 33 landmarks"
                    }
                }
            } finally { bitmap.recycle() }
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\nPASS\n" + messages.joinToString("\n")) })
        } catch (e: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "\nFAIL: ${e.stackTraceToString()}") })
        }
    }
}
