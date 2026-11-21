package cn.family.jumpcounter

import android.app.Instrumentation
import android.app.Activity
import android.graphics.BitmapFactory
import android.os.Bundle
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaPlayer
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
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
        val preferences=WorkoutStore(targetContext)
        val originalMode=preferences.setting("mode",0)
        try {
            val bitmap = context.assets.open("pose.jpg").use { BitmapFactory.decodeStream(it) }
                ?: error("Pose fixture missing")
            try {
                for (model in listOf("pose_landmarker_full.task", "pose_landmarker_lite.task")) {
                    val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder().setModelAssetPath(model).setDelegate(Delegate.CPU).build())
                        .setRunningMode(RunningMode.IMAGE).build()
                    PoseLandmarker.createFromOptions(targetContext, options).use { detector ->
                        val image = BitmapImageBuilder(bitmap.copy(Bitmap.Config.ARGB_8888,false)).build()
                        val result = try { detector.detect(image) } finally { image.close() }
                        check(result.landmarks().size == 1) { "$model did not detect the fixture person" }
                        check(result.landmarks()[0].size == 33) { "$model landmark count differs" }
                        check(!bitmap.isRecycled) {"Fixture must survive closing the inference image"}
                        messages += "$model: detected 1 person / 33 landmarks"
                    }
                }
                PoseEngine(targetContext,"pose_landmarker_full.task",false).use { engine ->
                    val infer=PoseEngine::class.java.getDeclaredMethod("infer",Bitmap::class.java,java.lang.Long.TYPE).apply {isAccessible=true}
                    for(at in listOf(0L,1L)) {
                        check((infer.invoke(engine,bitmap,at) as List<*>).size==33)
                        check(!bitmap.isRecycled) {"Recovery must be able to infer the same source frame twice"}
                    }
                }
                messages+="Repeated inference preserves source Bitmap for recovery: PASS"
            } finally { bitmap.recycle() }
            // Real Android JSON + SQLite. The dedicated database never touches workout history.
            val dbName="jumpup-instrumentation.db"
            targetContext.deleteDatabase(dbName)
            val store=WorkoutStore(targetContext,dbName,"jumpup-instrumentation")
            try {
                val plan=WorkoutPlan(WorkoutMode.COUNTED,target=200,sets=3)
                val row=WorkoutRecord("instrumentation-record",plan,1_000_000,1_100_000,"EARLY",listOf(RoundRecord(1,201,90000,true,200)))
                store.save(row);check(store.records().single().count==200)
                val backup=store.backup();val preview=store.previewBackup(backup)
                check(preview.records.single().rounds.single().rawCount==201)
                check(store.importBackup(preview)==0)
                val corrected=row.copy(rounds=listOf(row.rounds.single().copy(correctedCount=199)))
                store.save(corrected,false);store.importBackup(preview)
                check(store.records().single().count==199) {"Stale import overwrote a manual correction"}
                check(runCatching {store.previewBackup(backup.replace("jumpup-backup","unsupported"))}.isFailure)
                check(store.records().single().count==199)
                val progress=WorkoutController().apply {start(plan,0);tick(0,true);tick(3000,true);updateCount(48,38000)}.snapshot(38000)
                store.checkpoint(progress);val restored=WorkoutController();restored.restore(store.progress()!!,100000)
                check(restored.phase==Phase.PAUSED&&restored.count==48&&restored.elapsed(100000)==35000L)
                store.save(corrected);check(store.progress()==null)
                store.delete(row.id);check(store.records().isEmpty());check(store.importBackup(preview)==1)
                val legacy=org.json.JSONObject(backup).put("version",1)
                val legacyRow=legacy.getJSONArray("records").getJSONObject(0)
                for(key in listOf("source","note","manualCount","manualElapsedMs"))legacyRow.remove(key)
                check(!store.previewBackup(legacy.toString()).records.single().isManual)
                val manual=WorkoutRecord("manual-local",WorkoutPlan(),2_000_000,2_000_000,"COMPLETE",emptyList(),algorithm="manual",source="MANUAL",note="补记",manualCount=120)
                store.save(manual,false)
                val readManual=store.records().first {it.id==manual.id}
                check(readManual.count==120&&readManual.manualElapsedMs==null&&readManual.completedSets==0)
                check(store.previewBackup(store.backup()).records.any {it.isManual&&it.count==120})
                store.save(manual.copy(manualCount=130,manualElapsedMs=60000),false)
                check(store.records().first {it.id==manual.id}.elapsedMs==60000L)
                store.delete(manual.id);check(store.records().none {it.id==manual.id})
                messages+="SQLite, correction, backup merge/deduplication, invalid import isolation, progress recovery: PASS"
            } finally {store.close();targetContext.deleteDatabase(dbName)}
            for(name in listOf("n3","n2","n1","start","countin1","countin2","countin3","rest","time_end","complete","total","n600","wan")) {
                MediaPlayer().usePlayer {player->targetContext.assets.openFd("voice/$name.wav").use {player.setDataSource(it.fileDescriptor,it.startOffset,it.length)};player.prepare();check(player.duration>0)}
            }
            messages+="Bundled Mandarin countdown, transitions, results and number clips: decode PASS"
            val activity=startActivitySync(Intent(targetContext,JumpUpActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as JumpUpActivity
            waitForIdleSync()
            val readyDeadline=android.os.SystemClock.uptimeMillis()+5000
            var homeReady=false
            while(!homeReady&&android.os.SystemClock.uptimeMillis()<readyDeadline){
                runOnMainSync {homeReady=activity.window.decorView.findViewWithTag<View>("mode_time")!=null}
                if(!homeReady)android.os.SystemClock.sleep(25)
            }
            check(homeReady){"Local data initialization did not reach the home screen"}
            runOnMainSync {activity.window.decorView.findViewWithTag<View>("mode_time").performClick()}
            waitForIdleSync();capture("home-timed")
            runOnMainSync {
                val root=activity.findViewById<View>(android.R.id.content)
                checkNoHomeScroll(root)
                val total=root.findViewWithTag<TextView>("today_count")
                check(total.text.toString().startsWith("今日跳绳")&&total.lineCount==1)
                val todayTime=root.findViewWithTag<TextView>("today_time")
                check(todayTime.text.toString().startsWith("训练用时")&&todayTime.lineCount==1&&total.baseline==todayTime.baseline)
                val timeBounds=android.graphics.Rect();check(todayTime.getGlobalVisibleRect(timeBounds)&&timeBounds.width()==todayTime.width&&todayTime.width>0) {"Today's duration must be visible"}
                val start=root.findViewWithTag<View>("start_workout")
                val bounds=android.graphics.Rect();check(start.getGlobalVisibleRect(bounds)&&bounds.height()==start.height) {"Start button is clipped"}
                val customBounds=android.graphics.Rect();val statsBounds=android.graphics.Rect()
                check(root.findViewWithTag<View>("custom_duration").getGlobalVisibleRect(customBounds))
                check(root.findViewWithTag<View>("home_statistics").getGlobalVisibleRect(statsBounds))
                check(customBounds.bottom<=statsBounds.top&&statsBounds.bottom<=bounds.top) {"Timed home order must be custom duration, statistics, Start"}
                for(seconds in listOf(30,60,120,180,300,600)){
                    val preset=root.findViewWithTag<View>("duration_$seconds")
                    val presetBounds=android.graphics.Rect()
                    check(preset.getGlobalVisibleRect(presetBounds)&&presetBounds.height()==preset.height) {"Duration $seconds preset is clipped"}
                }
            }
            runOnMainSync {
                check(activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("start_workout")!=null)
                activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("mode_count").performClick()
                check(findText(activity.window.decorView,"每组目标"))
                val target=preferences.setting("target",200);val sets=preferences.setting("sets",3)
                check(findText(activity.window.decorView,"${target}次 × ${sets}组 = 共${target*sets}次"))
            }
            capture("home-counted")
            runOnMainSync {
                val root=activity.window.decorView;checkNoHomeScroll(root)
                val summaryBounds=android.graphics.Rect();val startBounds=android.graphics.Rect();val statsBounds=android.graphics.Rect()
                check(root.findViewWithTag<View>("group_plan_summary").getGlobalVisibleRect(summaryBounds))
                check(root.findViewWithTag<View>("home_statistics").getGlobalVisibleRect(statsBounds))
                check(root.findViewWithTag<View>("start_workout").getGlobalVisibleRect(startBounds))
                check(summaryBounds.bottom<=statsBounds.top&&statsBounds.bottom<=startBounds.top) {"Grouped home order must be goal, statistics, Start"}
                check(startBounds.top-statsBounds.bottom in 0..(96*targetContext.resources.displayMetrics.density).toInt()) {"Statistics must stay near Start without stretching controls"}
            }
            runOnMainSync {activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("nav_history").performClick()}
            waitForIdleSync();capture("history")
            runOnMainSync {activity.window.decorView.findViewWithTag<View>("date_filter").performClick()}
            waitForIdleSync();capture("date-selector")
            for(removed in listOf("全部","今天","昨天","清除日期筛选")) {
                check(uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(removed).isEmpty()) {"Date selector still contains redundant shortcut: $removed"}
            }
            clickAccessibleText("查看"+java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("M月d日"))+"记录")
            waitForIdleSync()
            runOnMainSync {
                check(activity.window.decorView.findViewWithTag<View>("selected_record_date")!=null)
                check(activity.window.decorView.findViewWithTag<View>("clear_date_filter")!=null)
                activity.window.decorView.findViewWithTag<View>("date_filter").performClick()
            }
            waitForIdleSync();clickAccessibleText("关闭日期选择");waitForIdleSync()
            runOnMainSync {check(activity.window.decorView.findViewWithTag<View>("selected_record_date")!=null)}
            capture("history-date-selected")
            runOnMainSync {
                activity.window.decorView.findViewWithTag<View>("clear_date_filter").performClick()
                check(activity.window.decorView.findViewWithTag<View>("selected_record_date")==null)
                check(findText(activity.window.decorView,"跳绳总次数"))
            }
            messages+="Date calendar without redundant shortcuts, selected-date status, dismiss preserves selection, clear stays in records: PASS"
            runOnMainSync {activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("nav_settings").performClick()}
            waitForIdleSync();capture("settings")
            runOnMainSync {activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("voice_settings").performClick()}
            waitForIdleSync();capture("voice")
            Thread.sleep(1000)
            runOnMainSync {activity.window.decorView.findViewWithTag<View>("audition").performClick()}
            Thread.sleep(4000);waitForIdleSync()
            check(findText(activity.window.decorView,"试听倒数")) {"Countdown audition did not finish"}
            runOnMainSync {activity.onBackPressedDispatcher.onBackPressed()}
            runOnMainSync {activity.findViewById<View>(android.R.id.content).findViewWithTag<View>("nav_home").performClick()}
            waitForIdleSync()
            if(preferences.progress()==null){
                runOnMainSync {activity.window.decorView.findViewWithTag<View>("start_workout").performClick()}
                waitForIdleSync();Thread.sleep(600);waitForIdleSync()
                runOnMainSync {
                    val root=activity.window.decorView
                    val count=root.findViewWithTag<TextView>("training_count")
                    val time=root.findViewWithTag<TextView>("training_time")
                    check(count.textSize==time.textSize) {"Training numerals must use the same font size"}
                    check(count.lineCount==1&&count.text.endsWith("次")) {"Count unit must stay on the number's line"}
                    check(count.layout.getLineWidth(0)<=count.width) {"Count is clipped"}
                    check(time.layout.getLineWidth(0)<=time.width) {"Timer is clipped"}
                    check(root.findViewWithTag<View>("training_hud").background==null) {"Training HUD must be transparent"}
                    val flip=root.findViewWithTag<ViewGroup>("switch_camera")
                    check(flip.childCount==1&&flip.getChildAt(0) is LineIcon) {"Camera switch must be an icon"}
                    check(!findText(root,"镜头"))
                }
                capture("training-transparent")
                runOnMainSync {
                    activity.window.decorView.findViewWithTag<View>("exit_training").performClick()
                    activity.window.decorView.findViewWithTag<View>("exit_training").performClick()
                    check(activity.workout.phase==Phase.PAUSED)
                    check(activity.window.decorView.findViewWithTag<View>("pause_panel").visibility!=View.VISIBLE) {"Exit confirmation must not stack with the pause sheet"}
                }
                waitForIdleSync()
                capture("exit-single-dialog")
                val continuePreparing=uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("继续准备").firstOrNull {it.text?.toString()=="继续准备"}
                    ?:error("Exit preparation must allow returning to preparation")
                check(continuePreparing.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                waitForIdleSync()
                runOnMainSync {
                    check(activity.workout.phase in listOf(Phase.WAITING,Phase.COUNTDOWN)) {"Cancel exit must return to preparation"}
                    activity.window.decorView.findViewWithTag<View>("exit_training").performClick()
                }
                waitForIdleSync()
                val cancel=uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText("退出准备").firstOrNull {it.text?.toString()=="退出准备"}
                    ?:error("Empty preparation must be cancellable without creating history")
                check(cancel.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
                waitForIdleSync();check(preferences.progress()==null)
                messages+="Training transparent HUD, equal numeral sizes, inline unit, camera icon, single exit dialog, return/cancel preparation: PASS"
            }else messages+="Training UI check skipped: preserved existing unfinished training"
            runOnMainSync {activity.window.decorView.findViewWithTag<View>(if(originalMode==0)"mode_time" else "mode_count").performClick()}
            waitForIdleSync();messages+="Native home fits screen, prominent daily total, counted configuration, history and settings navigation: PASS"
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "\nPASS\n" + messages.joinToString("\n")) })
        } catch (e: Throwable) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "\nFAIL: ${e.stackTraceToString()}") })
        } finally {preferences.setting("mode",originalMode,true);preferences.close()}
    }
    private fun findText(view: View,text: String):Boolean {
        if(view is TextView&&view.text.toString()==text)return true
        return view is ViewGroup&&(0 until view.childCount).any {findText(view.getChildAt(it),text)}
    }
    private fun clickAccessibleText(text: String) {
        for(attempt in 0 until 10){
            val node=uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(text)?.firstOrNull {
                it.isClickable&&(it.text?.toString()==text||it.contentDescription?.toString()==text)
            }
            if(node!=null&&node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))return
            Thread.sleep(150)
        }
        error("Clickable control not found: $text")
    }
    private fun checkNoHomeScroll(view: View) {
        check(view !is android.widget.ScrollView) {"Home must fit without a ScrollView"}
        if(view is ViewGroup)for(i in 0 until view.childCount)checkNoHomeScroll(view.getChildAt(i))
    }
    private fun capture(name: String) {
        waitForIdleSync();val bitmap=uiAutomation.takeScreenshot()?:error("Screenshot failed")
        File(targetContext.filesDir,"qa-$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)};bitmap.recycle()
    }
    private fun MediaPlayer.usePlayer(block: (MediaPlayer)->Unit) {try {block(this)} finally {release()}}
}
