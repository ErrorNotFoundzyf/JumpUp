package cn.family.jumpcounter

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val session = TrainingSession()
    private val counter = LiveJumpCounter()
    private val prefs by lazy { getSharedPreferences("counter-test", MODE_PRIVATE) }
    private var engine: PoseEngine? = null // only touched on worker
    private var provider: ProcessCameraProvider? = null
    private var resumed = false
    private var loading = false
    private var cameraAvailable = false
    private var ready = false
    @Volatile private var epoch = 0L
    private var cameraGeneration = 0
    private var goodSince = 0L
    private var lastGood = 0L
    private var lastBodyGood = 0L
    private var lastPose = 0L
    private var lastDraw = 0L
    private var previousFrameAt = 0L
    private var smoothedFps = 0.0
    private var invalidFrames = 0
    private var totalFrames = 0
    private var modelName = ""
    private var computeName = ""
    private var countdownSecond = -1
    private var segment = 0
    private var segmentActive = false
    private var settlementTicket = 0L
    private var testStartedAt = ""
    private var testModel = ""
    private var testCompute = ""
    private var finalizing = false
    private var reloadAfterSettlement = false
    private var resultShown = false
    private var tone: ToneGenerator? = null
    private var trace = StringBuilder()
    private var traceRows = 0
    private var front = true
    private lateinit var preview: PreviewView
    private lateinit var overlay: PoseOverlay
    private lateinit var countText: TextView
    private lateinit var status: TextView
    private lateinit var timer: TextView
    private lateinit var diagnostics: TextView
    private lateinit var start: Button
    private lateinit var reset: Button
    private lateinit var export: Button
    private lateinit var switchCamera: Button
    private lateinit var model: Spinner
    private lateinit var backend: Spinner
    private lateinit var duration: Spinner
    private lateinit var actual: EditText
    private var pendingExport: String? = null

    private val requestCamera = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) loadModel() else {
            status.text = "需要相机权限才能计数；点击下方重新授权"
            start.text = "授权相机"; start.isEnabled = true
        }
    }
    private val saveCsv = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val content = pendingExport; pendingExport = null
        if (uri != null && content != null) worker.execute {
            val error = runCatching {
                contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write("\uFEFF$content") }
                    ?: error("无法打开文件")
            }.exceptionOrNull()
            runOnUiThread { Toast.makeText(this, if (error == null) "测试数据已导出，不含视频" else "导出失败：${error.message}", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_MUSIC
        tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 85) }.getOrNull()
        buildUi()
        if (prefs.contains("last_count")) {
            diagnostics.text = "上次保存：${prefs.getInt("last_count", 0)} 次；${prefs.getString("last_status", "")}" 
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(10))
            setBackgroundColor(Color.rgb(247, 249, 247))
        }
        fun label(text: String, size: Float) = TextView(this).apply { this.text = text; textSize = size; setTextColor(Color.rgb(20, 49, 42)) }
        root.addView(label("跳绳计数 · 0.2.0 试用版", 22f))
        root.addView(label("只分析画面，不录像 · 先比较人工次数和识别次数", 12f))
        val options = LinearLayout(this)
        fun spinner(items: List<String>, key: String): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(prefs.getInt(key, 0).coerceIn(items.indices))
        }
        model = spinner(listOf("Full 模型", "Lite 模型"), "model")
        backend = spinner(listOf("GPU 优先", "CPU"), "backend")
        options.addView(model, LinearLayout.LayoutParams(0, dp(44), 1f))
        options.addView(backend, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(options)
        val settings = LinearLayout(this)
        duration = spinner(listOf("30 秒", "60 秒", "120 秒", "180 秒"), "duration")
        settings.addView(duration, LinearLayout.LayoutParams(0, dp(44), 1f))
        settings.addView(label("双脚跳 / 跑步式 · 兼容计数", 12f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, dp(44), 1.6f))
        root.addView(settings)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        overlay = PoseOverlay(this)
        frame.addView(preview, FrameLayout.LayoutParams(-1, -1)); frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        val numbers = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        countText = label("0 次", 46f)
        timer = label("待开始", 26f).apply { gravity = Gravity.END }
        numbers.addView(countText, LinearLayout.LayoutParams(0, -2, 1f))
        numbers.addView(timer, LinearLayout.LayoutParams(0, -2, 1f)); root.addView(numbers)
        status = label("正在加载模型…", 15f); root.addView(status)
        diagnostics = label("先点击开始，再退后站好；入镜后自动倒数，无需再碰手机。", 12f).apply { minLines = 2 }; root.addView(diagnostics)
        val actions = LinearLayout(this)
        start = Button(this).apply { text = "加载中"; isEnabled = false; setOnClickListener { onStartClick() } }
        reset = Button(this).apply { text = "重置"; setOnClickListener { confirmReset() } }
        switchCamera = Button(this).apply { text = "切换镜头"; setOnClickListener { front = !front; rebindCamera() } }
        for (v in listOf(start, reset, switchCamera)) actions.addView(v, LinearLayout.LayoutParams(0, dp(50), 1f))
        root.addView(actions)
        val feedback = LinearLayout(this)
        actual = EditText(this).apply { hint = "人工次数（选填）"; textSize = 14f; inputType = android.text.InputType.TYPE_CLASS_NUMBER; maxLines = 1 }
        export = Button(this).apply { text = "导出测试"; isEnabled = false; setOnClickListener { exportTrace() } }
        feedback.addView(actual, LinearLayout.LayoutParams(0, dp(48), 1f)); feedback.addView(export, LinearLayout.LayoutParams(dp(112), dp(48)))
        root.addView(feedback)
        root.addView(label("提示：姿态算法可能把空跳计入；当前准确率尚未验证。", 11f))
        setContentView(root)
        // Explicit insets keep controls clear of status/navigation bars with target SDK 35.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(16) + bars.left, dp(8) + bars.top, dp(16) + bars.right, dp(10) + bars.bottom)
            insets
        }
        for ((control, key) in listOf(model to "model", backend to "backend", duration to "duration")) {
            control.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                private var initial = true
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt(key, position).apply()
                    if (initial) { initial = false; return }
                    if ((control === model || control === backend) && resumed && !isTraining()) loadModel()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume(); resumed = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            if (!finalizing) loadModel() else reloadAfterSettlement = true
        }
        else requestCamera.launch(Manifest.permission.CAMERA)
        handler.post(ticker)
    }
    override fun onStop() {
        resumed = false
        pauseTraining("已暂停：离开应用或屏幕关闭")
        provider?.unbindAll(); overlay.frame = null; ready = false; cameraAvailable = false
        handler.removeCallbacks(ticker)
        super.onStop()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        worker.execute { engine?.close(); engine = null }
        worker.shutdown(); tone?.release(); super.onDestroy()
    }

    private fun loadModel() {
        if (loading || !resumed) return
        loading = true; ready = false; cameraAvailable = false; epoch++; cameraGeneration++
        provider?.unbindAll(); overlay.frame = null
        start.isEnabled = false; start.text = "加载中"; status.text = "正在加载本地模型…"
        setOptionsEnabled(false)
        val file = if (model.selectedItemPosition == 0) "pose_landmarker_full.task" else "pose_landmarker_lite.task"
        val gpu = backend.selectedItemPosition == 0
        worker.execute {
            val error = runCatching {
                engine?.close(); engine = null
                engine = PoseEngine(this, file, gpu)
            }.exceptionOrNull()
            val delegate = engine?.delegateName.orEmpty()
            runOnUiThread {
                loading = false
                if (isDestroyed) return@runOnUiThread
                if (error != null) {
                    status.text = "模型加载失败，请切 CPU 或 Lite 重试：${error.message}"
                    setOptionsEnabled(true); start.text = "重试加载"; start.isEnabled = true
                } else {
                    modelName = file; computeName = delegate
                    if (resumed) openCamera()
                }
            }
        }
    }

    private fun openCamera() {
        if (!resumed) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!resumed || isDestroyed) return@addListener
            try { provider = future.get(); rebindCamera() }
            catch (e: Exception) { cameraError(e.message ?: "摄像头不可用") }
        }, ContextCompat.getMainExecutor(this))
    }
    private fun rebindCamera() {
        val p = provider ?: return
        cameraAvailable = false
        ready = false; goodSince = 0; lastGood = 0; lastPose = 0; previousFrameAt = 0; smoothedFps = 0.0
        cameraGeneration++
        val generation = cameraGeneration
        var selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        try {
            if (!p.hasCamera(selector)) {
                front = !front
                selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            }
            val lensIsFront = front
            val resolution = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(android.util.Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
            val previewUseCase = Preview.Builder().setResolutionSelector(resolution).build().also { it.surfaceProvider = preview.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(resolution)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            analysis.setAnalyzer(worker) { image ->
                val now = SystemClock.uptimeMillis()
                val ageMs = (SystemClock.elapsedRealtimeNanos() - image.imageInfo.timestamp) / 1_000_000
                val capturedAt = if (ageMs in 0..2000) now - ageMs else now
                // Token read at analysis admission prevents callbacks from old sessions/configurations.
                val token = epoch
                try {
                    val frame = engine?.process(image, lensIsFront, capturedAt)
                    if (frame != null) runOnUiThread {
                        // A pre-pause frame can finish while the app is in the background.
                        if (!isDestroyed && generation == cameraGeneration && token == epoch) onPose(frame)
                    }
                } catch (e: Exception) {
                    runOnUiThread { if (resumed && generation == cameraGeneration) cameraError("识别失败：${e.message}；可切 CPU / Lite 重试") }
                } finally { image.close() }
            }
            p.unbindAll(); p.bindToLifecycle(this, selector, previewUseCase, analysis)
            cameraAvailable = true
            status.text = "先点${buttonLabel()}，再退后站好；全身入镜后自动倒数"
            start.text = buttonLabel(); start.isEnabled = true
            setOptionsEnabled(!isTraining())
        } catch (e: Exception) { cameraError("无法打开摄像头：${e.message}") }
    }
    private fun cameraError(message: String) {
        pauseTraining(message); ready = false; cameraAvailable = false; status.text = message
        start.text = "重试相机"; start.isEnabled = true; setOptionsEnabled(!isTraining())
        provider?.unbindAll()
    }

    private fun onPose(frame: PoseFrame) {
        lastPose = SystemClock.uptimeMillis()
        if (previousFrameAt > 0 && frame.at - previousFrameAt > 500) goodSince = 0
        if (previousFrameAt > 0 && frame.at > previousFrameAt) {
            val fps = 1000.0 / (frame.at - previousFrameAt)
            smoothedFps = if (smoothedFps == 0.0) fps else smoothedFps * .85 + fps * .15
        }
        previousFrameAt = frame.at
        if (frame.bodyReliable) lastBodyGood = frame.at
        if (frame.reliable) {
            lastGood = frame.at
            if (goodSince == 0L) goodSince = frame.at
            ready = frame.at - goodSince >= 500
        } else { goodSince = 0; ready = false }
        if (segmentActive && session.acceptsFrame(frame.at)) {
            val sample = frame.counterFrame()
            totalFrames++; if (!frame.bodyReliable) invalidFrames++
            counter.update(sample)
            session.setCount(counter.count)
            if (traceRows < 20000) {
                trace.append(CounterTrace.sample(segment, session.activeFrom, sample,
                    frame.inferenceMs, counter.count, smoothedFps, counter.phase))
                traceRows++
            }
        }
        if (frame.at - lastDraw >= 100) {
            lastDraw = frame.at; overlay.frame = frame
            countText.text = "${session.count} 次"
            diagnostics.text = String.format(Locale.CHINA, "%s · %s · %.1f 次识别/秒 · %d ms\n%s",
                if (modelName.contains("full")) "Full" else "Lite", computeName, smoothedFps, frame.inferenceMs,
                when {
                    !frame.bodyReliable -> "请让肩部和髋部清楚入镜"
                    !frame.feetReliable -> "脚部暂不清楚，保留身体计数；请调整站位"
                    smoothedFps in .1..14.9 -> "识别偏慢，下一轮可切 Lite 提高频率"
                    else -> counter.hint
                })
            if (session.state == TrainingSession.State.IDLE) status.text = "先点击开始，再退后站好；全身入镜后自动倒数"
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!resumed) return
            val now = SystemClock.uptimeMillis()
            val poseReady = ready && now - lastPose in 0..800 && now - lastGood in 0..800
            if (session.tick(now, poseReady)) {
                counter.beginSegment(session.activeFrom, session.activeUntil)
                segment++; segmentActive = true
                trace.append(CounterTrace.marker("begin", segment, 0, counter.count))
                countdownSecond = -1; beep(false)
                status.text = "正在计数；绊绳后可继续跳"; start.text = "暂停"
                lastGood = now; lastBodyGood = now
            }
            if (session.state == TrainingSession.State.RUNNING && now - lastBodyGood > 3000) {
                pauseTraining("已暂停：超过 3 秒未可靠识别，请调整站位")
            } else if (session.state == TrainingSession.State.RUNNING && lastPose > 0 && now - lastPose > 2000) {
                pauseTraining("已暂停：摄像头或识别结果中断")
            }
            when (session.state) {
                TrainingSession.State.PREPARING -> {
                    when (session.preparationStage) {
                        TrainingSession.PreparationStage.POSITIONING -> {
                            val seconds = ((session.preparationRemaining(now) + 999) / 1000).toInt()
                            timer.text = "就位 $seconds"
                            status.text = "请退后站好；入镜后自动倒数，不用再点手机"
                            countdownSecond = -1
                        }
                        TrainingSession.PreparationStage.WAITING_FOR_POSE -> {
                            timer.text = "等待入镜"
                            status.text = "请让全身和双脚清楚入镜，站好后会自动倒数"
                            countdownSecond = -1
                        }
                        TrainingSession.PreparationStage.COUNTDOWN -> {
                            val seconds = ((session.preparationRemaining(now) + 999) / 1000).toInt()
                            timer.text = "准备 $seconds"
                            status.text = "已入镜，听到开始音后再跳"
                            if (seconds in 1..3 && seconds != countdownSecond) beep(false)
                            countdownSecond = seconds
                        }
                    }
                }
                TrainingSession.State.RUNNING -> {
                    val sec = ((session.remaining + 999) / 1000).toInt()
                    timer.text = "%02d:%02d".format(sec / 60, sec % 60)
                }
                TrainingSession.State.DONE -> {
                    timer.text = "已结束"
                    if (!resultShown && !finalizing) {
                        beep(true)
                        status.text = "时间到，正在结算最后一帧…"
                        settleSegment("正常结束", "本轮完成，请填写人工次数并导出测试。")
                    }
                }
                TrainingSession.State.PAUSED -> timer.text = "暂停 ${((session.remaining + 999) / 1000)}秒"
                else -> Unit
            }
            handler.postDelayed(this, 80)
        }
    }

    private fun onStartClick() {
        if (finalizing) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCamera.launch(Manifest.permission.CAMERA); return
        }
        if (start.text == "重试加载") { loadModel(); return }
        if (start.text == "重试相机") { openCamera(); return }
        if (loading || !cameraAvailable) {
            Toast.makeText(this, "相机还未准备好，请稍等或重试", Toast.LENGTH_SHORT).show(); return
        }
        when (session.state) {
            TrainingSession.State.RUNNING, TrainingSession.State.PREPARING -> pauseTraining("已手动暂停，点击继续接着本轮")
            TrainingSession.State.PAUSED -> {
                epoch++; session.resume(SystemClock.uptimeMillis())
                start.text = "暂停"; countdownSecond = -1; setOptionsEnabled(false)
            }
            else -> {
                if (session.state == TrainingSession.State.DONE && traceRows > 0) {
                    AlertDialog.Builder(this).setTitle("开始新一轮？").setMessage("上一轮简要成绩已保存。详细测试数据将被替换，需要的话请先导出。")
                        .setPositiveButton("开始") { _, _ -> startNew() }.setNegativeButton("返回", null).show()
                } else startNew()
            }
        }
    }
    private fun startNew() {
        resultShown = false; finalizing = false
        epoch++; settlementTicket++; counter.reset(); segment = 0; segmentActive = false
        testStartedAt = java.time.OffsetDateTime.now().toString()
        testModel = modelName; testCompute = computeName
        trace = StringBuilder(CounterTrace.HEADER)
        traceRows = 0; invalidFrames = 0; totalFrames = 0; actual.text.clear()
        session.start(SystemClock.uptimeMillis(), listOf(30000L, 60000L, 120000L, 180000L)[duration.selectedItemPosition])
        countText.text = "0 次"; start.text = "暂停"; export.isEnabled = false; countdownSecond = -1
        setOptionsEnabled(false)
    }
    private fun pauseTraining(message: String, afterSettled: (() -> Unit)? = null) {
        if (session.state != TrainingSession.State.RUNNING && session.state != TrainingSession.State.PREPARING) return
        session.pause(SystemClock.uptimeMillis())
        status.text = message
        if (session.state == TrainingSession.State.DONE) beep(true)
        settleSegment(if (session.state == TrainingSession.State.DONE) "正常结束" else "暂停", message, afterSettled)
    }

    private fun settleSegment(reason: String, message: String, afterSettled: (() -> Unit)? = null) {
        if (finalizing) return
        finalizing = true; start.isEnabled = false; export.isEnabled = false
        counter.closeWindow(session.activeUntil)
        val ticket = ++settlementTicket
        // Give CameraX its last queued sample, then wait behind inference on its single worker.
        // Only capture timestamps inside the closed interval are admitted, even if inference is slow.
        handler.postDelayed({
            if (ticket != settlementTicket || isDestroyed) return@postDelayed
            worker.execute {
                runOnUiThread {
                    if (ticket == settlementTicket && !isDestroyed) {
                        counter.finishSegment(); session.setCount(counter.count)
                        if (segmentActive) trace.append(CounterTrace.marker("end", segment,
                            session.activeUntil - session.activeFrom, counter.count))
                        segmentActive = false; epoch++; finalizing = false
                        resultShown = session.state == TrainingSession.State.DONE
                        countText.text = "${session.count} 次"
                        status.text = if (resultShown) "本轮完成：${session.count} 次。请填写人工次数并导出测试。" else message
                        start.text = if (resultShown) "再测一次" else "继续"
                        start.isEnabled = cameraAvailable; export.isEnabled = traceRows > 0
                        setOptionsEnabled(resultShown); saveSummary(reason)
                        if (reloadAfterSettlement && resumed && !loading) {
                            reloadAfterSettlement = false; loadModel()
                        }
                        afterSettled?.invoke()
                    }
                }
            }
        }, 200)
    }
    private fun confirmReset() {
        if (session.state == TrainingSession.State.IDLE) return
        AlertDialog.Builder(this).setTitle("结束并重置？").setMessage("已有简要成绩会保留，但详细测试数据会清空。需要的话请取消并先导出。")
            .setPositiveButton("重置") { _, _ ->
                saveSummary("手动结束"); session.reset(); epoch++; settlementTicket++; counter.reset(); segmentActive = false
                testStartedAt = ""; trace = StringBuilder(); traceRows = 0
                export.isEnabled = false; finalizing = false; resultShown = false
                countText.text = "0 次"; timer.text = "待开始"; start.text = "开始"; start.isEnabled = cameraAvailable
                status.text = "已重置"; setOptionsEnabled(true)
            }.setNegativeButton("取消", null).show()
    }
    private fun exportTrace() {
        if (finalizing) return
        // Stop progress while the Android document picker takes the foreground.
        if (session.state in listOf(TrainingSession.State.RUNNING, TrainingSession.State.PREPARING)) {
            pauseTraining("已暂停以导出测试数据") { launchTraceExport() }
        } else launchTraceExport()
    }
    private fun launchTraceExport() {
        val actualNumber = actual.text.toString().toIntOrNull()
        pendingExport = buildString {
            append("# JumpCounter ${BuildConfig.VERSION_NAME}; algorithm=${CounterTrace.ALGORITHM}; not verified rope passes\n")
            append("# started=$testStartedAt; device=${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}; Android=${android.os.Build.VERSION.RELEASE}\n")
            append("# model=$testModel; delegate=$testCompute; parameters=frozen-v3; schema=2\n")
            append("# predicted=${session.count}; actual=${actualNumber ?: "unknown"}; invalid_frames=$invalidFrames; total_frames=$totalFrames; state=${session.state}\n")
            append("# no video included; explicit begin/end segments; timestamps relative to each active segment; cutoff exclusive\n")
            append(trace)
        }
        saveCsv.launch("jump-test-${System.currentTimeMillis()}.csv")
    }
    private fun saveSummary(reason: String) {
        if (testStartedAt.isBlank()) return
        prefs.edit().putInt("last_count", session.count).putString("last_status", reason)
            .putString("last_started", testStartedAt).apply()
    }
    private fun isTraining() = finalizing || session.state in listOf(TrainingSession.State.PREPARING, TrainingSession.State.RUNNING, TrainingSession.State.PAUSED)
    private fun buttonLabel() = if (session.state == TrainingSession.State.PAUSED) "继续" else "开始"
    private fun setOptionsEnabled(enabled: Boolean) {
        for (v in listOf(model, backend, duration, switchCamera)) v.isEnabled = enabled
    }
    private fun beep(end: Boolean) { tone?.startTone(if (end) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_PROP_BEEP, if (end) 800 else 120) }
    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()
}
