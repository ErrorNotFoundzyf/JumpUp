package cn.family.jumpcounter

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import cn.family.jumpcounter.counter.FrozenJumpCounter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

@SuppressLint("SetTextI18n")
class JumpUpActivity: ComponentActivity() {
    private val ink=Color.rgb(32,40,32)
    private val muted=Color.rgb(113,119,111)
    private val green=Color.rgb(40,112,75)
    private val pale=Color.rgb(237,245,237)
    private val border=Color.rgb(230,233,229)
    private val handler=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val files=Executors.newSingleThreadExecutor()
    private lateinit var store: WorkoutStore
    private lateinit var voice: VoiceCoach
    internal val workout=WorkoutController()
    private lateinit var shell: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var navigation: LinearLayout
    private var page="startup"
    private var mode=WorkoutMode.TIMED
    private var resumed=false
    private var requestingPermission=false
    private var pendingProgress: WorkoutProgress?=null
    private var result: WorkoutRecord?=null
    private var resultFromHistory=false
    private var resultSaved=true
    private var formDuration: EditText?=null
    private var formTarget: EditText?=null
    private var formSets: EditText?=null
    private var formRest: EditText?=null
    private var selectedPlan=WorkoutPlan()
    private var preview: PreviewView?=null
    private var overlay: PoseOverlay?=null
    private var trainingStatus: TextView?=null
    private var trainingHint: TextView?=null
    private var bigCount: TextView?=null
    private var metricCaption: TextView?=null
    private var bigTime: TextView?=null
    private var trainingMeta: TextView?=null
    private var countdown: TextView?=null
    private var primary: Button?=null
    private var endButton: Button?=null
    private var restActions: LinearLayout?=null
    private var switchButton: View?=null
    private var confirmingExit=false
    private var cameraMessage="正在准备相机…"
    private var provider: ProcessCameraProvider?=null
    private var engine: PoseEngine?=null
    private var loading=false
    private var cameraReady=false
    private var cameraGeneration=0
    private var front=true
    private var ready=false
    private var goodSince=0L
    private var lastPoseAt=0L
    private var lastReliableAt=0L
    private var lastUnclearVoice=0L
    private var fps=0.0
    private var previousAt=0L
    private var inferenceMs=0L
    private var compute=""
    private var counter: FrozenJumpCounter?=null
    private var segmentBase=0
    private var segmentNumber=0
    private var settling=false
    private var settleCallback: (() -> Unit)?=null
    private var lastCheckpoint=0L
    private var lastReport=0
    private var pendingExport=""
    private var trace=StringBuilder()
    private var traceRows=0
    private var traceSession=""
    private var traceEnabled=false
    private var barTop=0
    private var barBottom=0
    private var imeBottom=0
    private var historyDate: LocalDate?=null
    private var pauseShade: View?=null
    private var pausePanel: LinearLayout?=null
    private var runningControls: LinearLayout?=null
    private var pauseReasonText: TextView?=null
    private var resumeButton: Button?=null
    private var manualDateLabel: TextView?=null

    private val permission=registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        requestingPermission=false
        if(granted && page=="training") loadCamera() else if(!granted) {
            cameraMessage="需要相机权限才能计数，点击下方重新授权";updateTraining()
        }
    }
    private val createBackup=registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri!=null) files.execute {
            val outcome=runCatching {val data=store.backup();contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {it.write(data)}?:error("无法打开文件")}
            runOnUiThread {toast(if(outcome.isSuccess) "备份已导出，建议另存一份到电脑" else "导出失败：${outcome.exceptionOrNull()?.message}")}
        }
    }
    private val openBackup=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) files.execute {
            val outcome=runCatching {
                val text=contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {reader ->
                    val out=StringBuilder();val chunk=CharArray(8192);while(true){val n=reader.read(chunk);if(n<0)break;require(out.length+n<=10_000_000){"备份文件过大"};out.append(chunk,0,n)};out.toString()
                }?:error("无法打开文件")
                store.previewBackup(text)
            }
            runOnUiThread {
                outcome.onSuccess { data ->
                    AlertDialog.Builder(this).setTitle("导入 ${data.records.size} 条训练记录？").setMessage("相同标识的已有记录会保留；新记录合并导入，同时恢复训练设置。")
                        .setNegativeButton("取消",null).setPositiveButton("导入") { _,_ -> files.execute {
                            val imported=runCatching {store.importBackup(data)}
                            runOnUiThread {imported.onSuccess {toast("已新增 $it 条记录");showSettings()}.onFailure {toast("导入失败：${it.message}")}}
                        }}.show()
                }.onFailure {toast("备份无法导入：${it.message}")}
            }
        }
    }
    private val createTrace=registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val text=pendingExport;pendingExport=""
        if(uri!=null && text.isNotEmpty()) files.execute {
            val outcome=runCatching {contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {it.write(text)}?:error("无法打开文件")}
            runOnUiThread {toast(if(outcome.isSuccess) "识别数据已导出，不含视频" else "导出失败")}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream=AudioManager.STREAM_MUSIC
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowInsetsControllerCompat(window,window.decorView).apply {isAppearanceLightStatusBars=true;isAppearanceLightNavigationBars=true}
        shell=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.WHITE)}
        content=FrameLayout(this);shell.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        navigation=LinearLayout(this).apply {setBackgroundColor(Color.WHITE)}
        shell.addView(navigation,LinearLayout.LayoutParams(-1,-2));setContentView(shell)
        navigation.visibility=View.GONE
        content.addView(LaunchLoadingView(this),FrameLayout.LayoutParams(-1,-1))
        store=WorkoutStore(this);voice=VoiceCoach(this);voice.onError={message->runOnUiThread {toast(message)}}
        ViewCompat.setOnApplyWindowInsetsListener(shell) {_,insets->val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars());barTop=bars.top;barBottom=bars.bottom;imeBottom=insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;applyChrome(page=="training");insets}
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){
            if(page=="training"&&workout.busy){confirmFinish()}
            else if(page=="startup")finish()
            else if(page=="voice"){voice.stop();showSettings()} else if(page=="manual"||page=="result"&&resultFromHistory)showHistory() else if(page!="home")showHome() else finish()
        }})
        // Keep database work off the first frame so the loading dots remain responsive.
        files.execute {
            val progress=runCatching {store.progress()}
            runOnUiThread {
                if(isDestroyed||isFinishing)return@runOnUiThread
                front=store.setting("front",1)==1;mode=if(store.setting("mode",0)==0)WorkoutMode.TIMED else WorkoutMode.COUNTED
                pendingProgress=progress.getOrElse {toast("未完成进度读取失败，请在设置中处理");null}
                showHome()
                if(pendingProgress!=null)handler.post {if(resumed&&!isFinishing)offerRecovery()}
            }
        }
    }
    override fun onResume() {
        super.onResume();resumed=true;handler.post(ticker)
        if(page=="training")loadCamera()
    }
    override fun onStop() {
        if(page=="training")pauseWorkout("离开应用或屏幕关闭，训练已暂停")
        resumed=false;cameraGeneration++;loading=false;handler.removeCallbacks(ticker);voice.stop();provider?.unbindAll();cameraReady=false;ready=false
        worker.execute {closeEngine()}
        super.onStop()
    }
    override fun onPause() {
        if(!requestingPermission&&page=="training")pauseWorkout("离开应用或屏幕关闭，训练已暂停")
        voice.stop();super.onPause()
    }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null);voice.close();worker.execute {closeEngine()};worker.shutdown();files.shutdown()
        // SQLite closes with the process; queued backup/settlement writes must be allowed to finish.
        super.onDestroy()
    }
    private fun now()=SystemClock.elapsedRealtime()

    private fun begin(plan: WorkoutPlan) {
        if(pendingProgress!=null){offerRecovery();return}
        selectedPlan=plan;workout.start(plan,now());result=null;segmentNumber=0;lastReport=0
        traceEnabled=store.setting("diagnostic",0)==1;traceRows=0;traceSession=workout.id
        trace=StringBuilder("# JumpUp ${BuildConfig.VERSION_NAME}; algorithm=${FrozenJumpCounter.VERSION}; schema=3\n# session=$traceSession; started=${workout.startedAt}; plan=${plan.json()}\n# Full landmark confidence; no video; capture times relative to active segment\nsegment,group,t_ms,width,height,point_count,count,inference_ms")
        for(i in 0..32)trace.append(",x$i,y$i,visibility$i,presence$i");trace.append('\n')
        showTraining();checkpoint();dispatchVoice();loadCamera()
    }
    private fun offerRecovery() {
        val progress=pendingProgress?:return
        AlertDialog.Builder(this).setTitle("还有一轮训练未结束").setMessage("${progress.plan.description}\n已记录 ${progress.rounds.sumOf {it.rawCount}+progress.count} 次。这是最近保存的进度，可能缺少中断前少量数据。恢复后先保持暂停，可继续原进度。")
            .setNegativeButton("暂不处理",null).setNeutralButton("结束并保存") {_,_->workout.restore(progress,now());pendingProgress=null;saveResult(true)}
            .setPositiveButton("恢复训练") {_,_->workout.restore(progress,now());pendingProgress=null;selectedPlan=workout.plan;showTraining();loadCamera()}.show()
    }
    private fun checkpoint() {
        if(!workout.busy)return
        runCatching {store.checkpoint(workout.snapshot(now()))}.onFailure {toast("进度保存失败，请检查手机存储空间")}
        lastCheckpoint=now()
    }
    private fun pauseWorkout(reason: String) {
        if(workout.phase !in listOf(Phase.WORK,Phase.REST,Phase.WAITING,Phase.COUNTDOWN))return
        workout.pause(now(),reason);dispatchVoice();checkpoint();settleSegment {checkpoint();updateTraining()};updateTraining()
    }
    private fun settleSegment(after: ()->Unit) {
        if(settling){val previous=settleCallback;settleCallback={previous?.invoke();after()};return}
        val current=counter
        if(current==null){after();return}
        settling=true;settleCallback=after
        worker.execute {runOnUiThread {
            if(!isDestroyed){
                val flush=!(workout.phase==Phase.ENDING&&workout.plan.mode==WorkoutMode.COUNTED)
                val finalCount=if(flush) current.finish() else current.count()
                workout.updateCount(segmentBase+finalCount,now());current.drainDecisions()
                if(traceEnabled)trace.append("# end segment=$segmentNumber; group=${workout.roundIndex}; base=$segmentBase; final=${workout.count}; flush=$flush\n")
                counter=null;settling=false
                val callback=settleCallback;settleCallback=null;callback?.invoke()
            }
        }}
    }
    private fun confirmFinish() {
        if(settling||confirmingExit||workout.phase in listOf(Phase.ENDING,Phase.DONE))return
        val wasPaused=workout.phase==Phase.PAUSED
        confirmingExit=true
        if(workout.phase!=Phase.PAUSED)pauseWorkout("已手动暂停")
        if(workout.phase!=Phase.PAUSED){confirmingExit=false;return}
        val preparing=workout.rounds.isEmpty()&&workout.count==0&&workout.elapsed(now())==0L
        var accepted=false
        val builder=AlertDialog.Builder(this)
        if(preparing){
            builder.setTitle("退出本次准备？").setNegativeButton(if(wasPaused)"返回训练" else "继续准备",null).setPositiveButton("退出准备") {_,_->
                accepted=true
                workout.finish(now());store.clearProgress();pendingProgress=null;voice.stop();releaseCamera();showHome()
            }
        }else{
            builder.setTitle("结束本次训练？").setMessage("已完成的组和当前组成绩都会保存。")
                .setNegativeButton(if(wasPaused)"返回训练" else "继续训练",null).setPositiveButton("结束并保存") {_,_->accepted=true;settleSegment {saveResult(false)}}
        }
        builder.create().apply {
            setOnDismissListener {
                if(!accepted){
                    confirmingExit=false
                    if(!wasPaused&&resumed&&page=="training"&&!isFinishing)settleSegment {
                        if(workout.phase==Phase.PAUSED){workout.resume(now());dispatchVoice();checkpoint();if(!cameraReady)loadCamera()}
                        updateTraining()
                    }else updateTraining()
                }
            }
            show()
        }
        updateTraining()
    }
    private fun saveResult(interrupted: Boolean) {
        val wasInterrupted=interrupted || workout.phase==Phase.PAUSED&&workout.pauseReason!="已手动暂停"
        val r=workout.finish(now(),wasInterrupted);result=r;resultFromHistory=false
        resultSaved=runCatching {store.save(r)}.isSuccess
        if(resultSaved)pendingProgress=null
        releaseCamera();showResult(r,false)
    }
    private fun finishRound() {
        if(settling)return
        settleSegment {
            if(workout.phase!=Phase.ENDING)return@settleSegment
            workout.completeRound(now());dispatchVoice()
            if(workout.phase==Phase.DONE){
                val total=workout.totalCount;saveResult(false);voice.result(total)
            }else {checkpoint();updateTraining()}
        }
    }

    private val ticker=object:Runnable {override fun run(){
        if(!resumed)return
        if(page=="training") {
            val at=now();val was=workout.phase;val poseReady=ready&&cameraReady&&voice.ready&&at-lastPoseAt in 0..800
            workout.tick(at,poseReady)
            if(was!=Phase.WORK&&workout.phase==Phase.WORK){counter=FrozenJumpCounter();segmentBase=workout.count;segmentNumber++;lastReport=workout.count;checkpoint()}
            dispatchVoice()
            if(workout.phase==Phase.WORK&&at-lastPoseAt>5000)pauseWorkout("摄像头或分析结果中断，训练已暂停")
            if(workout.phase==Phase.ENDING)finishRound()
            if(workout.busy&&at-lastCheckpoint>=2000)checkpoint()
            updateTraining()
        }
        handler.postDelayed(this,80)
    }}
    private fun dispatchVoice() {
        val cues=workout.cues.toList();workout.cues.clear()
        if(resumed)for(cue in cues)voice.cue(cue,workout.phase in listOf(Phase.COUNTDOWN,Phase.REST))
    }
    private fun loadCamera() {
        if(!resumed||page!="training"||loading)return
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){requestingPermission=true;permission.launch(Manifest.permission.CAMERA);return}
        if(engine!=null&&cameraReady)return
        loading=true;cameraReady=false;ready=false;cameraMessage="正在加载离线计数模型…";updateTraining()
        val generation=++cameraGeneration;provider?.unbindAll()
        worker.execute {
            val outcome=runCatching {closeEngine();PoseEngine(this,"pose_landmarker_full.task",store.setting("cpu",0)==0).also {engine=it}}
            runOnUiThread {
                if(generation!=cameraGeneration||!resumed||page!="training"||isDestroyed)return@runOnUiThread
                loading=false
                outcome.onSuccess {compute=it.delegateName;openCamera(generation)}.onFailure {cameraFailure("模型加载失败，请重试；也可在设置中切换 CPU")}
            }
        }
    }
    private fun openCamera(generation: Int) {
        val future=ProcessCameraProvider.getInstance(this)
        future.addListener({
            if(!resumed||page!="training"||generation!=cameraGeneration)return@addListener
            runCatching {provider=future.get();bindCamera(generation)}.onFailure {cameraFailure("摄像头不可用：${it.message}")}
        },ContextCompat.getMainExecutor(this))
    }
    @SuppressLint("MissingPermission")
    private fun bindCamera(generation: Int) {
        val view=preview?:return;val p=provider?:return
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return
        var selector=if(front)CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if(!p.hasCamera(selector)){front=!front;selector=if(front)CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA}
        store.setting("front",if(front)1 else 0,true)
        val resolution=ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(android.util.Size(640,480),ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        val live=Preview.Builder().setResolutionSelector(resolution).build().also {it.surfaceProvider=view.surfaceProvider}
        val analysis=ImageAnalysis.Builder().setResolutionSelector(resolution).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
        val lensFront=front
        analysis.setAnalyzer(worker) {image->
            val current=now();val age=(SystemClock.elapsedRealtimeNanos()-image.imageInfo.timestamp)/1_000_000
            val captured=if(age in 0..2000)current-age else current
            try {
                val frame=engine?.process(image,lensFront,captured)
                if(frame!=null)runOnUiThread {if(!isDestroyed&&page=="training"&&(generation==cameraGeneration||settling&&workout.acceptsFrame(frame.at)))onPose(frame)}
            }catch(e: Exception){runOnUiThread {if(generation==cameraGeneration&&resumed&&page=="training")cameraFailure("相机分析失败，请重试")}}
            finally {image.close()}
        }
        p.unbindAll();p.bindToLifecycle(this,selector,live,analysis)
        cameraReady=true;cameraMessage="请退后站好，入镜后自动倒数";goodSince=0;previousAt=0;lastPoseAt=now();updateTraining()
    }
    private fun onPose(frame: PoseFrame) {
        val at=now();lastPoseAt=at;inferenceMs=frame.inferenceMs
        if(previousAt>0&&frame.at>previousAt){val hz=1000.0/(frame.at-previousAt);fps=if(fps==0.0)hz else fps*.85+hz*.15;if(frame.at-previousAt>500)goodSince=0};previousAt=frame.at
        if(frame.entryReady){if(goodSince==0L)goodSince=frame.at;ready=frame.at-goodSince>=500}else{goodSince=0;ready=false}
        if(frame.bodyReliable)lastReliableAt=at
        overlay?.frame=frame
        if(workout.acceptsFrame(frame.at)&&!(workout.phase==Phase.ENDING&&workout.plan.mode==WorkoutMode.COUNTED)) {
            counter?.let { engine ->
                val count=segmentBase+engine.update(frame.motionPose(workout.activeFrom));engine.drainDecisions()
                workout.observe(frame.at,frame.bodyReliable);workout.updateCount(count,at)
                if(traceEnabled&&traceRows<10000){
                    trace.append("$segmentNumber,${workout.roundIndex},${frame.at-workout.activeFrom},${frame.width},${frame.height},${frame.points.size},$count,${frame.inferenceMs}")
                    for(i in 0..32){val point=frame.points.getOrNull(i);trace.append(",${point?.preciseX?:0},${point?.preciseY?:0},${point?.visibility?:0},${point?.presence?:0}")};trace.append('\n');traceRows++
                }
                val interval=when(store.setting("report",0)){1->10;2->50;else->0}
                if(workout.phase==Phase.WORK&&interval>0&&count/interval>lastReport/interval){voice.report(count/interval*interval);lastReport=count}
            }
        }
        if(workout.phase==Phase.WORK&&at-lastReliableAt>3000&&at-lastUnclearVoice>15000){lastUnclearVoice=at;voice.cue(VoiceCue("unclear"))}
        updateTraining()
    }
    private fun cameraFailure(message: String) {
        cameraReady=false;ready=false;cameraMessage=message;pauseWorkout(message);provider?.unbindAll();updateTraining()
    }
    private fun releaseCamera() {
        provider?.unbindAll();cameraReady=false;ready=false;cameraGeneration++;loading=false
        worker.execute {closeEngine()};window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    private fun closeEngine() {val previous=engine;engine=null;runCatching {previous?.close()}}


    private fun dp(value: Int)=(value*resources.displayMetrics.density+.5f).toInt()
    private val compactScreen: Boolean get()=resources.configuration.screenHeightDp<650
    private fun shape(color: Int,radius: Float=6f,line: Int?=null)=GradientDrawable().apply {
        setColor(color);cornerRadius=radius*resources.displayMetrics.density;if(line!=null)setStroke(dp(1),line)
    }
    private fun homeCardBackground(color: Int)=shape(color,8f)
    private fun label(value: String,size: Float=16f,color: Int=ink,bold: Boolean=false)=TextView(this).apply {
        text=value;textSize=size;setTextColor(color);includeFontPadding=false
        if(bold)setTypeface(typeface,Typeface.BOLD)
        setLineSpacing(dp(3).toFloat(),1f)
    }
    private fun button(value: String,filled: Boolean=false,action: ()->Unit)=Button(this).apply {
        text=value;isAllCaps=false;textSize=16f;setTextColor(if(filled)Color.WHITE else green)
        setTypeface(typeface,Typeface.BOLD);includeFontPadding=false
        stateListAnimator=null;elevation=0f;translationZ=0f;backgroundTintList=null
        background=RippleDrawable(ColorStateList.valueOf(0x1828704B),shape(if(filled)green else Color.WHITE,6f,if(filled)null else border),null)
        minHeight=dp(48);minimumHeight=dp(48);minWidth=0;minimumWidth=0
        setPadding(dp(10),dp(8),dp(10),dp(8));setOnClickListener {action()}
    }
    private fun textAction(value: String,action: ()->Unit)=button(value,false,action).apply {
        background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f))
        setPadding(dp(8),dp(6),dp(8),dp(6))
    }
    private fun LinearLayout.gap(height: Int=10){addView(View(this@JumpUpActivity),LinearLayout.LayoutParams(1,dp(height)))}
    private fun LinearLayout.addFull(view: View,height: Int=-2){addView(view,LinearLayout.LayoutParams(-1,if(height<0)height else dp(height)))}
    private fun divider(parent: LinearLayout){parent.addFull(View(this).apply {setBackgroundColor(border)},1)}
    private fun icon(kind: String,color: Int=ink)=LineIcon(this,kind,color).apply {importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
    private fun iconAction(kind: String,title: String,color: Int=ink,iconSize: Int=21,action: ()->Unit)=LinearLayout(this).apply {
        gravity=Gravity.CENTER;minimumHeight=dp(44);minimumWidth=dp(44)
        background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f))
        addView(icon(kind,color),LinearLayout.LayoutParams(dp(iconSize),dp(iconSize)))
        if(title.isNotEmpty())addView(label(title,14f,color).apply {setPadding(dp(5),0,dp(5),0)})
        contentDescription=title.ifBlank {when(kind){"back"->"返回";"camera"->"切换镜头";else->kind}}
        setOnClickListener {action()}
    }
    private fun applyChrome(training: Boolean){
        shell.setPadding(0,if(training)0 else barTop,0,if(training)0 else if(page=="manual")maxOf(barBottom,imeBottom) else barBottom)
        WindowInsetsControllerCompat(window,window.decorView).apply {isAppearanceLightStatusBars=!training;isAppearanceLightNavigationBars=!training}
        @Suppress("DEPRECATION")
        window.navigationBarColor=if(training){if(android.os.Build.VERSION.SDK_INT>=29)Color.TRANSPARENT else Color.BLACK} else if(android.os.Build.VERSION.SDK_INT>=27)Color.WHITE else ink
        @Suppress("DEPRECATION")
        window.statusBarColor=if(training)Color.TRANSPARENT else Color.WHITE
        if(android.os.Build.VERSION.SDK_INT>=29)window.isNavigationBarContrastEnforced=!training
    }
    private fun buildNavigation(name: String){
        navigation.removeAllViews();navigation.orientation=LinearLayout.VERTICAL
        navigation.setPadding(0,0,0,0);navigation.setBackgroundColor(Color.WHITE)
        divider(navigation)
        val bar=LinearLayout(this)
        for((key,title) in listOf("home" to "跳绳","history" to "记录","settings" to "设置")){
            val tint=if(key==name)green else muted
            val item=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                tag="nav_"+key;contentDescription=title
                background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f))
                addView(icon(key,tint),LinearLayout.LayoutParams(dp(23),dp(23)));gap(4)
                addFull(label(title,12f,tint,key==name).apply {gravity=Gravity.CENTER})
                setOnClickListener {voice.stop();when(key){"home"->showHome();"history"->showHistory();else->showSettings()}}
            }
            bar.addView(item,LinearLayout.LayoutParams(0,dp(62),1f))
        }
        navigation.addFull(bar)
    }
    private fun screen(name: String,nav: Boolean=true,scroll: Boolean=true):LinearLayout {
        confirmingExit=false
        page=name;content.removeAllViews();navigation.visibility=if(nav)View.VISIBLE else View.GONE
        applyChrome(false);window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val column=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(12));setBackgroundColor(Color.WHITE)}
        if(scroll)content.addView(ScrollView(this).apply {isFillViewport=true;addView(column)},FrameLayout.LayoutParams(-1,-1))
        else content.addView(column,FrameLayout.LayoutParams(-1,-1))
        if(nav)buildNavigation(name)
        return column
    }
    private fun header(parent: LinearLayout,title: String,back: Boolean=false):LinearLayout {
        val row=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        if(back)row.addView(iconAction("back",""){
            voice.stop();when(page){"voice"->showSettings();"manual"->showHistory();"result"->if(resultFromHistory)showHistory()else showHome();else->showHome()}
        },LinearLayout.LayoutParams(dp(40),dp(48)))
        row.addView(label(title,if(back)20f else 24f,bold=true),LinearLayout.LayoutParams(0,dp(52),1f).apply {gravity=Gravity.CENTER_VERTICAL})
        // Center vertically without text baseline padding.
        (row.getChildAt(if(back)1 else 0) as TextView).gravity=Gravity.CENTER_VERTICAL
        parent.addFull(row);return row
    }
    private fun date(at: Long)=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun clock(ms: Long,ceil: Boolean=false):String {
        val seconds=if(ceil)(ms+999)/1000 else ms/1000
        return if(seconds>=3600)String.format(Locale.CHINA,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
        else String.format(Locale.CHINA,"%02d:%02d",seconds/60,seconds%60)
    }
    private fun records()=runCatching {store.records()}.getOrElse {toast("记录读取失败："+it.message);emptyList()}
    private fun toast(message: String){Toast.makeText(this,message,Toast.LENGTH_LONG).show()}
    private fun numberField(parent: LinearLayout,title: String,value: Int?,unit: String):EditText {
        val caption=label(title,14f,muted);parent.addFull(caption);parent.gap(6)
        val row=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        val edit=EditText(this).apply {
            id=View.generateViewId();setText(value?.toString()?:"");textSize=22f;setTextColor(ink)
            inputType=InputType.TYPE_CLASS_NUMBER;maxLines=1;filters=arrayOf(InputFilter.LengthFilter(7));setSelectAllOnFocus(true)
            background=shape(Color.WHITE,6f,border);setPadding(dp(12),dp(8),dp(12),dp(8));minHeight=dp(48);contentDescription=title
        }
        caption.labelFor=edit.id;row.addView(edit,LinearLayout.LayoutParams(0,-2,1f))
        if(unit.isNotEmpty())row.addView(label(unit,16f,muted).apply {setPadding(dp(10),0,0,0)})
        parent.addFull(row);return edit
    }
    private fun validField(edit: EditText?,range: IntRange):Int? {
        val n=edit?.text?.toString()?.toIntOrNull()
        if(n==null||n !in range){edit?.error="请输入 "+range.first+"～"+range.last;edit?.requestFocus();return null};return n
    }
    private fun editNumber(title: String,value: Int,range: IntRange,save: (Int)->Unit){
        val box=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(8),dp(24),dp(8))}
        val input=numberField(box,title,value,"")
        val dialog=AlertDialog.Builder(this).setTitle(title).setView(box).setNegativeButton("取消",null).setPositiveButton("确定",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {val n=validField(input,range)?:return@setOnClickListener;save(n);dialog.dismiss()}}
        dialog.show()
    }
    private fun settingStepper(parent: LinearLayout,title: String,key: String,value: Int,unit: String,range: IntRange,step: Int=1){
        val row=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL;tag="group_row_$key"}
        row.addView(label(title,15f),LinearLayout.LayoutParams(0,-2,1f))
        fun change(n: Int){store.setting(key,n.coerceIn(range),true);showHome()}
        val controls=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        fun adjustButton(text: String,description: String,action: ()->Unit)=button(text,action=action).apply {
            textSize=20f;contentDescription=description
            background=android.graphics.drawable.InsetDrawable(background,dp(5));setPadding(0,0,0,0)
        }
        controls.addView(adjustButton("−","减少$title"){change(value-step)},LinearLayout.LayoutParams(dp(44),dp(44)))
        controls.addView(textAction(value.toString()+" "+unit){editNumber(title,value,range){change(it)}}.apply {
            contentDescription=title+"，"+value+unit;setSingleLine(true);setPadding(0,0,0,0);gravity=Gravity.CENTER
            text=SpannableString("$value\u00a0$unit").apply {setSpan(RelativeSizeSpan(.65f),length-unit.length,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)}
            setAutoSizeTextTypeUniformWithConfiguration(16,20,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },LinearLayout.LayoutParams(dp(80),dp(44)))
        controls.addView(adjustButton("+","增加$title"){change(value+step)},LinearLayout.LayoutParams(dp(44),dp(44)))
        if(key=="rest"&&store.setting("sets",3)==1){
            controls.alpha=.4f;for(i in 0 until controls.childCount)controls.getChildAt(i).isEnabled=false
            row.contentDescription="只训练一组，无需组间休息"
        }
        row.addView(controls)
        parent.addFull(row,if(compactScreen)48 else 56);divider(parent)
    }
    private fun showHome(){
        val column=screen("home",scroll=false);val homeHeader=header(column,"跳绳助手")
        column.setPadding(dp(20),dp(4),dp(20),dp(if(compactScreen)12 else 16))
        homeHeader.layoutParams.height=dp(36)
        (homeHeader.getChildAt(0) as TextView).apply {layoutParams.height=dp(36);textSize=20f}
        val all=records();val statistics=WorkoutStatistics.from(all)
        val today=all.filter {date(it.endedAt)==LocalDate.now()}
        val summary=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL;tag="today_summary"}
        val count=java.text.NumberFormat.getIntegerInstance(Locale.CHINA).format(today.sumOf {it.count.toLong()})
        summary.addView(todayMetric("今日跳绳",count,"次",green,Gravity.START).apply {tag="today_count"},
            LinearLayout.LayoutParams(0,-1,1f).apply {marginEnd=dp(6)})
        summary.addView(todayMetric("训练用时",clock(today.sumOf {it.elapsedMs}),"",ink,Gravity.END).apply {tag="today_time"},
            LinearLayout.LayoutParams(0,-1,1f).apply {marginStart=dp(6)})
        column.addFull(summary,32);divider(column)
        column.gap(8)
        val tabs=LinearLayout(this).apply {
            background=shape(0xFFEAF2EC.toInt(),10f)
            setPadding(dp(4),dp(4),dp(4),dp(4))
            tag="training_mode_selector"
        }
        for((value,title) in listOf(WorkoutMode.TIMED to "计时跳",WorkoutMode.COUNTED to "分组跳")){
            val active=mode==value
            val tab=textAction(title){mode=value;store.setting("mode",if(value==WorkoutMode.TIMED)0 else 1,true);showHome()}.apply {
                tag=if(value==WorkoutMode.TIMED)"mode_time" else "mode_count"
                setTextColor(if(active)Color.WHITE else green)
                background=RippleDrawable(ColorStateList.valueOf(0x1828704B),shape(if(active)green else Color.TRANSPARENT,8f),null)
                isSelected=active
            }
            tabs.addView(tab,LinearLayout.LayoutParams(0,dp(44),1f))
        }
        column.addFull(tabs)
        val body=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        column.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        body.gap(if(compactScreen)4 else 12)

        // Measure both panels so only the difference between their natural heights is reserved.
        val controls=FrameLayout(this)
        for(panelMode in WorkoutMode.entries){
            val panel=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                visibility=if(mode==panelMode)View.VISIBLE else View.INVISIBLE
            }
            if(panelMode==WorkoutMode.TIMED) addTimedHomeControls(panel) else addGroupedHomeControls(panel)
            controls.addView(panel,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        }
        body.addFull(controls)
        body.gap(if(compactScreen)8 else 12)
        addHomeStatistics(body,statistics)
        body.gap(8)
        if(!compactScreen)column.addFull(label("点击开始 → 等待入镜 → 3秒倒数",12f,muted).apply {gravity=Gravity.CENTER})
        column.gap(6)
        column.addFull(button(if(pendingProgress==null)"开始跳绳" else "继续上次训练",true){
            if(!resultSaved){result?.let {showResult(it,false)};return@button}
            val plan=if(mode==WorkoutMode.TIMED)WorkoutPlan(mode,durationSec=store.setting("duration",60))
            else WorkoutPlan(mode,target=store.setting("target",200),sets=store.setting("sets",3),restSec=if(store.setting("sets",3)==1)0 else store.setting("rest",30))
            begin(plan)
        }.apply {tag="start_workout"},48)
    }

    private fun addTimedHomeControls(body: LinearLayout){
        val seconds=store.setting("duration",60)
        body.addFull(label("训练时长",14f,bold=true));body.gap(if(compactScreen)2 else 4)
        body.addFull(label(clock(seconds*1000L),38f,green,true).apply {
            gravity=Gravity.CENTER;fontFeatureSettings="tnum";maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(26,38,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },if(compactScreen)40 else 52)
        if(!compactScreen)body.addFull(label("分钟 / 秒",11f,muted).apply {gravity=Gravity.CENTER})
        body.gap(if(compactScreen)4 else 8)
        for((index,choices) in listOf(listOf(30 to "30秒",60 to "1分钟",120 to "2分钟"),listOf(180 to "3分钟",300 to "5分钟",600 to "10分钟")).withIndex()){
            if(index>0)body.gap(if(compactScreen)2 else 4)
            val presets=LinearLayout(this)
            for((n,title) in choices){
                presets.addView(button(title){store.setting("duration",n,true);showHome()}.apply {
                    tag="duration_$n";textSize=14f;if(seconds==n)background=shape(pale,6f,green)
                    background=android.graphics.drawable.InsetDrawable(background,0,dp(2),0,dp(2));setPadding(dp(4),0,dp(4),0)
                },LinearLayout.LayoutParams(0,dp(if(compactScreen)40 else 44),1f).apply {marginStart=dp(3);marginEnd=dp(3)})
            }
            body.addFull(presets)
        }
        body.gap(if(compactScreen)4 else 8);divider(body)
        val custom=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL;tag="custom_duration"
            background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f))
            setOnClickListener {editNumber("训练时长（秒）",seconds,10..3600){store.setting("duration",it,true);showHome()}}
        }
        custom.addView(label("自定义时长",14f),LinearLayout.LayoutParams(0,-2,1f))
        custom.addView(label(seconds.toString()+" 秒",14f,muted));custom.addView(icon("chevron",muted),LinearLayout.LayoutParams(dp(20),dp(20)))
        body.addFull(custom,if(compactScreen)36 else 40);divider(body)
    }

    private fun addGroupedHomeControls(body: LinearLayout){
        val target=store.setting("target",200);val sets=store.setting("sets",3);val rest=store.setting("rest",30)
        settingStepper(body,"每组目标","target",target,"次",1..100000,50)
        settingStepper(body,"训练组数","sets",sets,"组",1..99)
        settingStepper(body,"组间休息","rest",rest,"秒",0..1800,10)
        body.gap(if(compactScreen)6 else 12)
        body.addFull(label("${target}次 × ${sets}组 = 共${target*sets}次",18f,green,true).apply {
            gravity=Gravity.CENTER;background=homeCardBackground(0xFFF0F5E9.toInt());tag="group_plan_summary";maxLines=1
            setPadding(dp(10),0,dp(10),0)
            setAutoSizeTextTypeUniformWithConfiguration(12,18,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        },if(compactScreen)36 else 40)
    }

    private fun todayMetric(title: String,value: String,unit: String,color: Int,alignment: Int)=label("",20f,muted).apply {
        val numberStart=title.length+1
        val numberEnd=numberStart+value.length
        text=SpannableString("$title\u00a0$value"+if(unit.isEmpty()) "" else "\u00a0$unit").apply {
            setSpan(RelativeSizeSpan(.65f),0,numberStart,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.ForegroundColorSpan(color),numberStart,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(Typeface.BOLD),numberStart,numberEnd,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if(unit.isNotEmpty())setSpan(RelativeSizeSpan(.65f),numberEnd,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        gravity=alignment or Gravity.CENTER_VERTICAL
        fontFeatureSettings="tnum"
        maxLines=1
        ellipsize=android.text.TextUtils.TruncateAt.END
        setAutoSizeTextTypeUniformWithConfiguration(12,20,1,android.util.TypedValue.COMPLEX_UNIT_SP)
    }

    private fun durationName(seconds: Int):String = when {
        seconds%60==0->"${seconds/60}分钟"
        seconds<60->"${seconds}秒"
        else->"${seconds/60}分${seconds%60}秒"
    }
    private fun addHomeStatistics(parent: LinearLayout,statistics: WorkoutStatistics){
        val row=FrameLayout(this).apply {tag="home_statistics"}
        val cardPadding=if(compactScreen)10 else 14
        val best=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(cardPadding),dp(12),dp(cardPadding));tag="timed_best_card"
            background=RippleDrawable(ColorStateList.valueOf(0x1828704B),homeCardBackground(0xFFEAF1E9.toInt()),null)
            contentDescription="查看全部计时最佳";setOnClickListener {showTimedBests()}
        }
        val shown=statistics.timedBests.take(if(compactScreen) 2 else 3)
        val heading=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        heading.addView(label("计时最佳",16f,bold=true),LinearLayout.LayoutParams(0,-2,1f))
        heading.addView(label(if(statistics.timedBests.size>shown.size)"全部 ${statistics.timedBests.size} 项  ›" else "全部最佳  ›",11f,green))
        best.addFull(heading)
        val entries=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER_VERTICAL}
        if(shown.isEmpty()){
            entries.addView(label("完成一次计时跳，生成你的最佳记录",12f,muted).apply {
                gravity=Gravity.CENTER;maxLines=2
            },LinearLayout.LayoutParams(-1,-2))
        }else for(item in shown){
            val entry=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
            entry.addView(label(durationName(item.durationSec),14f,ink).apply {setSingleLine(true)},LinearLayout.LayoutParams(0,-2,1f))
            val recordedAt=Instant.ofEpochMilli(item.record.endedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
            entry.addView(label(recordedAt,12f,muted).apply {setSingleLine(true)})
            entry.addView(label("",17f,green,true).apply {
                text=countWithUnit(item.count);setSingleLine(true);gravity=Gravity.END
            },LinearLayout.LayoutParams(dp(88),-2))
            entries.addView(entry,LinearLayout.LayoutParams(-1,0,1f))
        }
        best.addView(entries,LinearLayout.LayoutParams(-1,0,1f))
        row.addView(best,FrameLayout.LayoutParams(-1,-1))
        val cardHeight=when(resources.configuration.screenHeightDp){
            in 0..599->92
            in 600..649->100
            in 650..719->116
            else->136
        }
        if(compactScreen)parent.addFull(row,cardHeight)
        else parent.addView(row,LinearLayout.LayoutParams(-1,0,1f))
    }
    private fun showTimedBests(){
        val column=screen("bests",false);header(column,"计时最佳",true)
        val bests=WorkoutStatistics.from(records()).timedBests
        column.gap(10);column.addFull(label("按计时时长分别记录，显示完整训练的最高次数。",13f,muted));column.gap(16)
        if(bests.isEmpty()){
            column.gap(24);column.addFull(label("还没有计时最佳记录",18f,bold=true));column.gap(10)
            column.addFull(label("完成一次计时跳后，这里会自动记录该时长的最佳次数。",14f,muted));return
        }
        for(item in bests){
            val row=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(14),0,dp(14))}
            val info=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
            info.addFull(label(durationName(item.durationSec),15f,bold=true));info.gap(4)
            info.addFull(label(Instant.ofEpochMilli(item.record.endedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm")),12f,muted))
            row.addView(info,LinearLayout.LayoutParams(0,-2,1f))
            row.addView(label("",20f,green,true).apply {text=countWithUnit(item.count);setSingleLine(true)})
            column.addFull(row);divider(column)
        }
    }
    private fun countWithUnit(value: Long)=SpannableString(java.text.NumberFormat.getIntegerInstance(Locale.CHINA).format(value)+"\u00a0次").apply {
        setSpan(RelativeSizeSpan(.5f),length-1,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun countWithUnit(value: Int)=SpannableString("$value\u00a0次").apply {
        setSpan(RelativeSizeSpan(.44f),length-1,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    private fun showTraining(){
        confirmingExit=false
        page="training";content.removeAllViews();navigation.visibility=View.GONE;applyChrome(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val frame=FrameLayout(this).apply {setBackgroundColor(Color.BLACK)}
        content.addView(frame,FrameLayout.LayoutParams(-1,-1))
        preview=PreviewView(this).apply {scaleType=PreviewView.ScaleType.FILL_CENTER;implementationMode=PreviewView.ImplementationMode.COMPATIBLE;tag="full_camera"}
        frame.addView(preview,FrameLayout.LayoutParams(-1,-1))
        overlay=null // The approved camera view has no diagnostic skeleton or separate video panel.
        pauseShade=View(this).apply {setBackgroundColor(0x70000000);visibility=View.GONE}
        frame.addView(pauseShade,FrameLayout.LayoutParams(-1,-1))
        val hud=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(18),barTop+dp(6),dp(18),dp(14));tag="training_hud"
        }
        val top=FrameLayout(this)
        trainingStatus=label("",16f,Color.WHITE,true).apply {gravity=Gravity.CENTER}
        top.addView(trainingStatus,FrameLayout.LayoutParams(-1,dp(44)))
        top.addView(iconAction("close","退出训练",Color.WHITE){confirmFinish()}.apply {tag="exit_training"},FrameLayout.LayoutParams(-2,dp(44),Gravity.START))
        switchButton=iconAction("camera","",Color.WHITE,iconSize=30){if(!settling&&workout.phase in listOf(Phase.WAITING,Phase.PAUSED)){front=!front;cameraReady=false;ready=false;goodSince=0;loadCamera()}}.apply {tag="switch_camera";contentDescription="切换前后镜头"}
        top.addView(switchButton,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.END));hud.addFull(top,48)
        val stats=LinearLayout(this)
        val left=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        bigCount=label("",40f,Color.WHITE,true).apply {text=countWithUnit(0);fontFeatureSettings="tnum";setSingleLine(true);gravity=Gravity.CENTER_VERTICAL;tag="training_count"}
        left.addFull(bigCount!!,58);left.addFull(label("本组次数",13f,Color.WHITE))
        val right=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;gravity=Gravity.END}
        bigTime=label("",40f,Color.WHITE,true).apply {gravity=Gravity.END or Gravity.CENTER_VERTICAL;fontFeatureSettings="tnum";setSingleLine(true);tag="training_time"}
        metricCaption=label("",13f,Color.WHITE).apply {gravity=Gravity.END}
        right.addFull(bigTime!!,58);right.addFull(metricCaption!!)
        stats.addView(left,LinearLayout.LayoutParams(0,-2,1f));stats.addView(right,LinearLayout.LayoutParams(0,-2,1f));hud.addFull(stats)
        trainingMeta=label("",13f,Color.WHITE);hud.addFull(trainingMeta!!)
        frame.addView(hud,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        countdown=label("",100f,Color.WHITE,true).apply {gravity=Gravity.CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO}
        frame.addView(countdown,FrameLayout.LayoutParams(-1,dp(150),Gravity.CENTER))
        val bottom=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(12),dp(20),barBottom+dp(18));gravity=Gravity.CENTER}
        trainingHint=label("",15f,Color.WHITE).apply {gravity=Gravity.CENTER};bottom.addFull(trainingHint!!);bottom.gap(12)
        restActions=LinearLayout(this).apply {
            addView(button("提前开始"){workout.skipRest(now());dispatchVoice();checkpoint();updateTraining()},LinearLayout.LayoutParams(0,dp(48),1f).apply {marginEnd=dp(6)})
            addView(button("休息 +30秒"){workout.extendRest(now());dispatchVoice();checkpoint();updateTraining()},LinearLayout.LayoutParams(0,dp(48),1f).apply {marginStart=dp(6)})
        };bottom.addFull(restActions!!);bottom.gap(6)
        primary=button("Ⅱ  暂停"){if(!cameraReady)loadCamera() else pauseWorkout("已手动暂停")}.apply {tag="pause_resume"}
        bottom.addView(primary,LinearLayout.LayoutParams(dp(186),dp(52)).apply {gravity=Gravity.CENTER})
        runningControls=bottom;frame.addView(bottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        val paused=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;background=shape(Color.WHITE,16f);setPadding(dp(20),dp(24),dp(20),barBottom+dp(18));tag="pause_panel"}
        paused.addFull(label("训练已暂停",25f,bold=true).apply {gravity=Gravity.CENTER});paused.gap(8)
        pauseReasonText=label("次数与时间已保留",15f,muted).apply {gravity=Gravity.CENTER};paused.addFull(pauseReasonText!!);paused.gap(20)
        resumeButton=button("继续训练",true){continueTraining()}.apply {tag="resume_training"};paused.addFull(resumeButton!!,50);paused.gap(10)
        endButton=button("结束并保存"){confirmFinish()}.apply {tag="finish_workout"};paused.addFull(endButton!!,50)
        pausePanel=paused;frame.addView(paused,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        updateTraining()
    }
    private fun continueTraining(){
        if(settling)return
        if(!cameraReady){loadCamera();return}
        if(!voice.ready){toast("语音正在准备，请稍后");return}
        workout.resume(now());dispatchVoice();checkpoint();updateTraining()
    }
    private fun updateTraining(){
        if(page!="training")return
        val at=now();val phase=workout.phase;val paused=phase==Phase.PAUSED
        trainingStatus?.text=if(workout.plan.mode==WorkoutMode.TIMED)"计时跳" else "第 "+workout.roundIndex+"/"+workout.plan.sets+" 组"
        bigCount?.text=countWithUnit(workout.count)
        bigTime?.text=when {phase==Phase.REST||paused&&workout.resumePhase==Phase.REST->clock(workout.restRemaining(at),true);workout.plan.mode==WorkoutMode.TIMED->clock(workout.remaining(at),true);else->clock(workout.elapsed(at))}
        metricCaption?.text=when {phase==Phase.REST||paused&&workout.resumePhase==Phase.REST->"休息剩余";workout.plan.mode==WorkoutMode.TIMED->"剩余时间";else->"本组用时"}
        trainingMeta?.text=if(workout.plan.mode==WorkoutMode.COUNTED)"本组目标 "+workout.plan.target+" 次 · 累计 "+workout.totalCount+"/"+workout.plan.totalTarget+" 次" else ""
        trainingHint?.text=when {
            !cameraReady->cameraMessage
            phase==Phase.WAITING->"请站在画面中央，保持全身与脚部入镜"
            phase==Phase.COUNTDOWN->"听到“开始”后再跳"
            phase==Phase.REST->"本组完成 · 休息结束后自动开始下一组"
            phase==Phase.ENDING->"正在结算成绩…"
            at-lastReliableAt>2000&&phase==Phase.WORK->"识别不清，请调整站位；计时继续"
            else->"正在计数"
        }
        countdown?.text=if(phase==Phase.COUNTDOWN)((workout.preparationRemaining(at)+999)/1000).toString() else if(phase==Phase.REST)clock(workout.restRemaining(at),true) else ""
        pausePanel?.visibility=if(paused&&!confirmingExit)View.VISIBLE else View.GONE;pauseShade?.visibility=if(paused&&!confirmingExit)View.VISIBLE else View.GONE
        runningControls?.visibility=if(paused)View.GONE else View.VISIBLE
        pauseReasonText?.text=if(!cameraReady)cameraMessage else if(workout.pauseReason=="已手动暂停")"次数与时间已保留" else workout.pauseReason
        primary?.text=if(!cameraReady)if(loading)"准备相机中…" else "授权 / 重试相机" else if(settling)"结算中…" else "Ⅱ  暂停"
        primary?.isEnabled=!settling&&!loading
        resumeButton?.text=if(!cameraReady)if(loading)"准备相机中…" else "授权 / 重试相机" else if(workout.resumePhase==Phase.REST)"继续休息" else "继续训练"
        resumeButton?.isEnabled=!settling&&!loading;endButton?.isEnabled=!settling
        restActions?.visibility=if(phase==Phase.REST)View.VISIBLE else View.GONE
        switchButton?.isEnabled=!loading&&!settling&&phase in listOf(Phase.WAITING,Phase.PAUSED)
        switchButton?.alpha=if(switchButton?.isEnabled==true)1f else .4f
    }

    private fun metricRow(parent: LinearLayout,a: String,av: String,b: String,bv: String){
        val row=LinearLayout(this)
        for((name,value) in listOf(a to av,b to bv)){
            val box=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(10),dp(10),dp(6),dp(10))}
            box.addFull(label(name,13f,muted));box.gap(5);box.addFull(label(value,22f,bold=true))
            row.addView(box,LinearLayout.LayoutParams(0,-2,1f))
        };parent.addFull(row);divider(parent)
    }
    private fun showResult(record: WorkoutRecord,history: Boolean){
        result=record;resultFromHistory=history
        val column=screen("result",false)
        val top=header(column,"训练详情",true)
        if(history||resultSaved)top.addView(textAction("删除"){deleteRecord(record)}.apply {setTextColor(0xFFB3443E.toInt());tag="delete_record"})
        column.gap(8)
        column.addFull(label(Instant.ofEpochMilli(record.endedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm")),14f,muted))
        column.gap(6);column.addFull(label(if(record.isManual)"手动添加" else record.plan.title+" · "+status(record),16f,green,true))
        column.gap(12);column.addFull(label(record.count.toString()+" 次",56f,green,true).apply {gravity=Gravity.CENTER});column.gap(6)
        column.addFull(label("总次数",13f,muted).apply {gravity=Gravity.CENTER});column.gap(12);divider(column)
        if(record.isManual){
            metricRow(column,"训练用时",if(record.manualElapsedMs==null)"未填写" else clock(record.elapsedMs),"记录来源","手动补记")
            if(record.note.isNotBlank()){column.gap(14);column.addFull(label(record.note,16f))}
            column.gap(16);column.addFull(button("编辑记录",true){showManualEditor(record)});column.gap(10)
            column.addFull(textAction("返回训练记录"){showHistory()})
        }else{
            metricRow(column,"训练用时",clock(record.elapsedMs),"完成组数",record.completedSets.toString()+"/"+record.plan.roundCount)
            metricRow(column,"组间休息",clock(record.restMs),"暂停用时",clock(record.pauseMs))
            column.gap(8);column.addFull(label(record.plan.description,13f,muted));column.gap(18)
            column.addFull(label("每组成绩",18f,bold=true));column.gap(8)
            for(round in record.rounds){
                val row=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
                row.addView(label("第"+round.index+"组",15f),LinearLayout.LayoutParams(0,dp(44),1f))
                (row.getChildAt(0) as TextView).gravity=Gravity.CENTER_VERTICAL
                row.addView(label(round.count.toString()+"次",18f,bold=true),LinearLayout.LayoutParams(0,-2,1f))
                row.addView(label(clock(round.elapsedMs),16f),LinearLayout.LayoutParams(0,-2,1f))
                row.addView(textAction("修正"){correctRound(record,round,history)},LinearLayout.LayoutParams(dp(52),dp(44)))
                column.addFull(row)
                if(round.correctedCount!=null)column.addFull(label("已修正 · 原识别"+round.rawCount+"次",12f,muted))
                if(round.unrecognizedMs>0)column.addFull(label("部分时段未能识别",12f,muted))
                divider(column)
            }
            column.gap(10);column.addFull(label("训练用时含组内停跳，不含休息和暂停。",12f,muted));column.gap(18)
            if(!resultSaved&&!history){
                column.addFull(button("重试保存",true){resultSaved=runCatching {store.save(record)}.isSuccess;if(resultSaved)showResult(record,false)else toast("保存失败，请检查手机存储空间")});column.gap(10)
            }
            column.addFull(button("再来一次",true){if(resultSaved||history)begin(record.plan)else toast("请先保存本次成绩")})
            if(!history){column.gap(8);column.addFull(textAction("完成，返回首页"){showHome()})}
        }
    }
    private fun status(r: WorkoutRecord)=when(r.status){"COMPLETE"->"已完成";"INTERRUPTED"->"中断后结束";else->"提前结束"}
    private fun deleteRecord(record: WorkoutRecord){
        val dialog=AlertDialog.Builder(this).setTitle("删除这条记录？")
            .setMessage(Instant.ofEpochMilli(record.endedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))+" · "+record.count+"次\n将同时删除本次训练的分组明细和修正记录，并更新当天统计。")
            .setNegativeButton("取消",null).setPositiveButton("删除"){_,_->
                runCatching {store.delete(record.id)}.onSuccess {if(result?.id==record.id)result=null;showHistory()}.onFailure {toast("删除失败，记录已保留")}
            }.create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xFFB3443E.toInt())};dialog.show()
    }
    private fun correctRound(record: WorkoutRecord,round: RoundRecord,history: Boolean){
        val box=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(8),dp(24),dp(8))}
        val edit=numberField(box,"实际次数（原识别 "+round.rawCount+" 次）",round.count,"次")
        box.gap(10);box.addFull(label("原始识别值会保留",13f,muted))
        val dialog=AlertDialog.Builder(this).setTitle("修正第"+round.index+"组").setView(box).setNegativeButton("取消",null)
            .setNeutralButton("恢复原始"){_,_->saveCorrection(record,round.index,null,history)}.setPositiveButton("保存",null).create()
        dialog.setOnShowListener {dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n=validField(edit,0..1_000_000)?:return@setOnClickListener;saveCorrection(record,round.index,n,history);dialog.dismiss()
        }};dialog.show()
    }
    private fun saveCorrection(record: WorkoutRecord,index: Int,value: Int?,history: Boolean){
        val updated=record.copy(rounds=record.rounds.map {if(it.index==index)it.copy(correctedCount=value)else it})
        val current=!history&&workout.id==record.id
        runCatching {store.save(updated,current)}.onSuccess {if(current){resultSaved=true;pendingProgress=null};showResult(updated,history)}.onFailure {toast("修正保存失败")}
    }
    private fun showHistory(){
        val column=screen("history");val all=records()
        val top=header(column,"训练记录")
        (top.getChildAt(0) as TextView).textSize=20f
        top.addView(iconAction("calendar","日期"){showDateFilter()}.apply {tag="date_filter"})
        top.addView(iconAction("plus","添加"){showManualEditor()}.apply {tag="add_record"})
        val summary=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL;background=shape(0xFFE0F0E5.toInt(),8f)
            setPadding(dp(4),dp(16),dp(4),dp(16));tag="history_totals"
        }
        val totalMinutes=String.format(Locale.CHINA,"%.1f",all.sumOf {it.elapsedMs}/60_000.0).removeSuffix(".0")
        val metrics=listOf(
            java.text.NumberFormat.getIntegerInstance(Locale.CHINA).format(all.sumOf {it.count.toLong()}) to "跳绳总次数",
            all.map {date(it.endedAt)}.distinct().size.toString() to "训练总天数",
            totalMinutes to "总时长（分钟）"
        )
        for((value,title) in metrics){
            val cell=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER}
            cell.addFull(label(value,22f,ink,true).apply {
                gravity=Gravity.CENTER;setSingleLine(true)
                typeface=Typeface.create("sans-serif",Typeface.BOLD)
                paint.isFakeBoldText=true
                setAutoSizeTextTypeUniformWithConfiguration(14,22,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            },30)
            cell.gap(6)
            cell.addFull(label(title,12f,muted).apply {gravity=Gravity.CENTER;setSingleLine(true)})
            summary.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
        }
        column.addFull(summary);column.gap(12)
        val selected=historyDate
        if(selected!=null){
            val filter=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
            filter.addView(textAction(selected.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))+"的记录"){showDateFilter()}.apply {setPadding(0,0,0,0);gravity=Gravity.START or Gravity.CENTER_VERTICAL;tag="selected_record_date"},LinearLayout.LayoutParams(0,dp(44),1f))
            filter.addView(iconAction("close",""){historyDate=null;showHistory()}.apply {contentDescription="取消日期筛选，查看全部记录";tag="clear_date_filter"},LinearLayout.LayoutParams(dp(44),dp(44)))
            column.addFull(filter)
        }
        val shown=if(selected==null)all else all.filter {date(it.endedAt)==selected}
        if(shown.isEmpty()){
            column.gap(20);column.addFull(label(if(selected==null)"还没有训练记录" else "这一天还没有训练记录",20f,bold=true));column.gap(10)
            column.addFull(label("完成训练后会自动保存，也可以手动补记。",14f,muted));column.gap(16);column.addFull(button("添加记录"){showManualEditor()});return
        }
        for((dayValue,items) in shown.groupBy {date(it.endedAt)}){
            column.gap(8);column.addFull(label((if(dayValue==LocalDate.now())"今天 · " else if(dayValue==LocalDate.now().minusDays(1))"昨天 · " else "")+dayValue.format(DateTimeFormatter.ofPattern("M月d日")),16f,bold=true));column.gap(8)
            for(r in items){
                val item=LinearLayout(this).apply {
                    gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(12),dp(12),dp(12))
                    background=RippleDrawable(ColorStateList.valueOf(0x1828704B),shape(0xFFF5F8F5.toInt(),8f),null);setOnClickListener {showResult(r,true)}
                    contentDescription=r.count.toString()+"次，"+if(r.isManual)"手动添加" else r.plan.title
                }
                val lines=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
                val name=if(r.isManual)"手动添加" else if(r.plan.mode==WorkoutMode.TIMED)durationName(r.plan.durationSec)+"计时跳" else "${r.plan.target}次 × ${r.plan.sets}组"
                lines.addFull(label(name,14f,bold=true));lines.gap(6)
                val time=if(r.isManual&&r.manualElapsedMs==null)"用时未填写" else "用时 "+clock(r.elapsedMs)
                lines.addFull(label(Instant.ofEpochMilli(r.endedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))+" · "+time+(if(r.isManual)"" else " · "+status(r)),12f,muted))
                item.addView(lines,LinearLayout.LayoutParams(0,-2,1f))
                item.addView(label("",20f,green,true).apply {text=countWithUnit(r.count);setSingleLine(true)})
                item.addView(icon("chevron",muted),LinearLayout.LayoutParams(dp(16),dp(16)).apply {marginStart=dp(8)})
                column.addFull(item);column.gap(8)
            }
        }
    }
    private fun bottomSheet():Pair<android.app.Dialog,LinearLayout>{
        val dialog=android.app.Dialog(this)
        val box=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;background=shape(Color.WHITE,16f);setPadding(dp(20),dp(10),dp(20),dp(12))}
        val scroll=ScrollView(this).apply {addView(box)}
        dialog.setContentView(scroll);dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));setGravity(Gravity.BOTTOM)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);setDimAmount(.35f)
        }
        dialog.show();dialog.window?.setLayout(-1,WindowManager.LayoutParams.WRAP_CONTENT)
        return dialog to box
    }
    private fun showDateFilter(){
        val all=records();val days=all.map {date(it.endedAt)}.toSet()
        var selected=historyDate?:LocalDate.now();var month=java.time.YearMonth.from(selected)
        val(dialog,box)=bottomSheet()
        fun render(){
            box.removeAllViews()
            val title=header(box,"选择记录日期");title.addView(iconAction("close",""){dialog.dismiss()}.apply {contentDescription="关闭日期选择";tag="close_date_filter"})
            val monthRow=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
            monthRow.addView(textAction("‹"){month=month.minusMonths(1);render()},LinearLayout.LayoutParams(dp(44),dp(44)))
            monthRow.addView(label(month.year.toString()+"年"+month.monthValue+"月",17f,bold=true).apply {gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(44),1f))
            monthRow.addView(textAction("›"){month=month.plusMonths(1);render()},LinearLayout.LayoutParams(dp(44),dp(44)));box.addFull(monthRow)
            val week=LinearLayout(this);for(day in listOf("一","二","三","四","五","六","日"))week.addView(label(day,13f,muted).apply {gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,dp(28),1f));box.addFull(week)
            val offset=month.atDay(1).dayOfWeek.value-1
            val weeks=(offset+month.lengthOfMonth()+6)/7
            for(w in 0 until weeks){
                val row=LinearLayout(this)
                for(c in 0..6){
                    val dayIndex=w*7+c-offset+1
                    val cell=FrameLayout(this)
                    if(dayIndex in 1..month.lengthOfMonth()){
                        val d=month.atDay(dayIndex)
                        cell.addView(label(dayIndex.toString(),15f,if(d==selected)Color.WHITE else ink,d==selected).apply {gravity=Gravity.CENTER;if(d==selected)background=shape(green,18f)},FrameLayout.LayoutParams(dp(34),dp(34),Gravity.CENTER))
                        if(d in days)cell.addView(View(this).apply {background=shape(if(d==selected)Color.WHITE else green,3f)},FrameLayout.LayoutParams(dp(4),dp(4),Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {bottomMargin=dp(1)})
                        cell.contentDescription=d.toString()+if(d in days)"，有记录" else "";cell.setOnClickListener {selected=d;render()}
                    };row.addView(cell,LinearLayout.LayoutParams(0,dp(40),1f))
                };box.addFull(row)
            }
            box.gap(8);box.addFull(label("小圆点表示当天有记录",12f,muted).apply {gravity=Gravity.CENTER});box.gap(12)
            box.addFull(button("查看"+selected.format(DateTimeFormatter.ofPattern("M月d日"))+"记录",true){historyDate=selected;dialog.dismiss();showHistory()}.apply {tag="confirm_record_date"})
        };render()
    }
    private fun showManualEditor(existing: WorkoutRecord?=null){
        val column=screen("manual",false);header(column,if(existing==null)"添加记录" else "编辑记录",true)
        var moment=Instant.ofEpochMilli(existing?.endedAt?:System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDateTime()
        column.gap(12);column.addFull(label("手动添加",17f,green,true));column.gap(7)
        column.addFull(label("补记漏掉的训练，保存后计入当日统计。",13f,muted));column.gap(16)
        val dateButton=textAction(""){
            val old=moment
            android.app.DatePickerDialog(this,{_,year,month,day->
                android.app.TimePickerDialog(this,{_,hour,minute->moment=java.time.LocalDateTime.of(year,month+1,day,hour,minute);manualDateLabel?.text=moment.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))+"  ›"},old.hour,old.minute,true).show()
            },old.year,old.monthValue-1,old.dayOfMonth).show()
        }
        manualDateLabel=dateButton;dateButton.text=moment.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))+"  ›";dateButton.textSize=14f;dateButton.maxLines=1
        val dateRow=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        dateRow.addView(label("训练日期",15f,bold=true),LinearLayout.LayoutParams(0,-2,1f));dateRow.addView(dateButton)
        column.addFull(dateRow);divider(column);column.gap(14)
        val count=numberField(column,"跳绳次数",existing?.count,"次").apply {tag="manual_count"}
        column.gap(14)
        val timing=LinearLayout(this)
        val minsBox=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL};val secsBox=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val mins=numberField(minsBox,"训练用时（选填）",existing?.manualElapsedMs?.let {(it/60000).toInt()},"分")
        val secs=numberField(secsBox,"",existing?.manualElapsedMs?.let {(it/1000%60).toInt()},"秒")
        mins.contentDescription="训练用时，分钟";secs.contentDescription="训练用时，秒"
        timing.addView(minsBox,LinearLayout.LayoutParams(0,-2,1f).apply {marginEnd=dp(12)});timing.addView(secsBox,LinearLayout.LayoutParams(0,-2,1f));column.addFull(timing)
        column.gap(14);column.addFull(label("备注（选填）",14f,muted));column.gap(6)
        val note=EditText(this).apply {
            textSize=16f;setTextColor(ink);hint="例如：手机没带，补记今天的训练";setText(existing?.note?:"")
            minLines=2;maxLines=3;filters=arrayOf(InputFilter.LengthFilter(200));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            background=shape(Color.WHITE,6f,border);setPadding(dp(12),dp(10),dp(12),dp(10));gravity=Gravity.TOP
        };column.addFull(note,84);column.gap(10)
        column.addFull(label("未填写用时的记录不参与用时统计。",12f,muted));column.gap(20)
        column.addFull(button(if(existing==null)"保存记录" else "保存修改",true){
            val n=validField(count,0..1_000_000)?:return@button
            val noTime=mins.text.isBlank()&&secs.text.isBlank()
            val minValue=if(mins.text.isBlank())0 else validField(mins,0..525600)?:return@button
            val secValue=if(secs.text.isBlank())0 else validField(secs,0..59)?:return@button
            val duration=if(noTime)null else minValue*60000L+secValue*1000L
            if(duration!=null&&duration>31_536_000_000L){mins.error="用时过长";return@button}
            val whenAt=moment.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val r=WorkoutRecord(existing?.id?:java.util.UUID.randomUUID().toString(),WorkoutPlan(),whenAt,whenAt,"COMPLETE",emptyList(),
                algorithm="manual",source="MANUAL",note=note.text.toString().trim(),manualCount=n,manualElapsedMs=duration)
            runCatching {store.save(r,false)}.onSuccess {
                getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(count.windowToken,0)
                historyDate=null;showResult(r,true)
            }.onFailure {toast("保存失败，请检查手机存储空间")}
        }.apply {tag="save_manual"})
        column.gap(10);column.addFull(label("仅保存到这台手机",12f,muted).apply {gravity=Gravity.CENTER})
    }

    private fun settingsRow(parent: LinearLayout,title: String,kind: String,value: String="",action: ()->Unit):View{
        val row=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(if(compactScreen)52 else 58)
            background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f));setOnClickListener {action()}
        }
        row.addView(icon(kind),LinearLayout.LayoutParams(dp(24),dp(24)).apply {marginEnd=dp(12)})
        row.addView(label(title,16f),LinearLayout.LayoutParams(0,-2,1f))
        if(value.isNotBlank())row.addView(label(value,12f,muted))
        row.addView(icon("chevron",muted),LinearLayout.LayoutParams(dp(18),dp(18)).apply {marginStart=dp(8)})
        parent.addFull(row);divider(parent);return row
    }
    private fun section(parent: LinearLayout,title: String){parent.gap(if(compactScreen)10 else 20);parent.addFull(label(title,14f,muted));parent.gap(4)}
    private fun showSettings(){
        val column=screen("settings",scroll=false)
        val title=header(column,"设置")
        (title.getChildAt(0) as TextView).textSize=20f
        section(column,"声音与提示")
        settingsRow(column,"语音与报数","volume",listOf("不报次数","每10次","每50次")[store.setting("report",0).coerceIn(0,2)]){showVoiceSettings()}.tag="voice_settings"
        section(column,"数据管理")
        settingsRow(column,"导出备份","export"){createBackup.launch("跳绳助手-备份-"+LocalDate.now()+".json")}.tag="export_backup"
        settingsRow(column,"从备份恢复","restore"){openBackup.launch(arrayOf("application/json","text/plain","application/octet-stream"))}.tag="import_backup"
        section(column,"其他");settingsRow(column,"诊断工具","settings"){showDiagnostics()}
    }
    private fun showVoiceSettings(){
        val column=screen("voice",false);header(column,"语音与报数",true)
        section(column,"次数播报")
        val selected=store.setting("report",0).coerceIn(0,2)
        val options=RadioGroup(this).apply {orientation=RadioGroup.VERTICAL;tag="report_options"}
        for((index,title) in listOf("不报次数","每10次","每50次").withIndex()){
            options.addView(RadioButton(this).apply {
                id=View.generateViewId();tag="report_option_$index";text=title;textSize=16f;setTextColor(ink)
                includeFontPadding=false;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(4),0,dp(8),0)
                buttonTintList=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(green,muted))
                background=RippleDrawable(ColorStateList.valueOf(0x1828704B),null,shape(Color.WHITE,0f))
                isChecked=index==selected
            },RadioGroup.LayoutParams(-1,dp(52)))
        }
        options.setOnCheckedChangeListener {group,checkedId->
            val choice=group.findViewById<RadioButton>(checkedId)
            val index=group.indexOfChild(choice)
            if(index in 0..2){voice.stop();store.setting("report",index,true)}
        }
        column.addFull(options);column.gap(12);divider(column)
        section(column,"倒数试听")
        val audition=iconAction("play","试听倒数",green){}.apply {tag="audition";background=shape(pale,8f)}
        val caption=(audition.getChildAt(1) as TextView).apply {textSize=16f}
        audition.setOnClickListener {
            if(!voice.ready){toast("语音正在准备，请稍后");return@setOnClickListener}
            audition.isEnabled=false
            voice.audition {beat->
                caption.text=when(beat){0->"3";1->"2";2->"1";else->"开始！"}
                if(beat==3)handler.postDelayed({if(page=="voice"){caption.text="试听倒数";audition.isEnabled=true}},800)
            }
        }
        column.addFull(audition,52)
    }
    private fun showDiagnostics() {
        val box=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(14),dp(24),0)}
        box.addFull(label("算法 ${FrozenJumpCounter.VERSION}\nFull 模型 · $compute\n最近识别 ${String.format(Locale.CHINA,"%.1f",fps)} fps / $inferenceMs ms",14f,muted));box.gap(14)
        val cpu=Switch(this).apply {text="使用 CPU（下次训练生效）";textSize=16f;isChecked=store.setting("cpu",0)==1;minHeight=dp(56);setOnCheckedChangeListener {_,checked->store.setting("cpu",if(checked)1 else 0,true)}};box.addFull(cpu)
        val logging=Switch(this).apply {text="记录关键点测试日志（下次训练）";textSize=16f;isChecked=store.setting("diagnostic",0)==1;minHeight=dp(56);setOnCheckedChangeListener {_,checked->store.setting("diagnostic",if(checked)1 else 0,true)}};box.addFull(logging)
        box.addFull(label("日志仅在本次应用内存中保留，最多 10000 帧；不含录像。退出应用前导出。",13f,muted));box.gap(10)
        box.addFull(button("导出本轮识别 CSV") {
            if(traceRows==0)toast("请先开启日志，再进行一轮训练") else {
                pendingExport="# truncated=${traceRows>=10000}; record=${result?.takeIf {it.id==traceSession}?.json()?:"not_selected"}\n"+trace
                createTrace.launch("jumpup-${traceSession.take(8)}-${System.currentTimeMillis()}.csv")
            }
        })
        AlertDialog.Builder(this).setTitle("诊断工具").setView(box).setPositiveButton("完成",null).show()
    }
}
