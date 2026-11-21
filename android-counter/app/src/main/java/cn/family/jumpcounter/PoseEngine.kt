package cn.family.jumpcounter

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3
import cn.family.jumpcounter.counter.MotionFeatures
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import kotlin.math.*

data class PosePoint(val x: Float,val y: Float,val visible: Boolean,val visibility: Float=if(visible)1f else 0f,val presence: Float=if(visible)1f else 0f,
    val preciseX: Double=x.toDouble(),val preciseY: Double=y.toDouble())
data class PoseFrame(val at: Long,val points: List<PosePoint>,val width: Int,val height: Int,
    val bodyY: Double,val scale: Double,val bodyReliable: Boolean,val feetReliable: Boolean,val inferenceMs: Long) {
    val reliable: Boolean get()=bodyReliable&&feetReliable
    val entryReady: Boolean get()=bodyReliable && points.size==33 && scale>=.03 && (27..32).any { i ->
        val p=points[i];p.visible&&p.x in .02f.. .98f&&p.y in .02f.. .98f&&p.y>maxOf(points[23].y,points[24].y) }
    fun motionPose(origin: Long=0)=MotionFeatures.Pose(at-origin,width,height,points.map { doubleArrayOf(it.preciseX,it.preciseY,it.visibility.toDouble(),it.presence.toDouble()) }.toTypedArray())
    fun counterFrame()=AlternatingJumpCounterV3.Frame(at,bodyY,scale,bodyReliable,points.getOrNull(23)?.y?.toDouble()?:0.0,
        points.getOrNull(24)?.y?.toDouble()?:0.0,points.getOrNull(27)?.y?.toDouble()?:0.0,points.getOrNull(28)?.y?.toDouble()?:0.0,feetReliable)
}

/** Model creation, recovery, inference and destruction stay on the camera analysis thread. */
class PoseEngine(private val context: Context,private val model: String,useGpu: Boolean):AutoCloseable {
    val delegateName: String
    private var delegate: Delegate
    private var landmarker: PoseLandmarker
    private var lastTimestamp=-1L
    private var firstAt=-1L
    private var uprightStreak=0
    private var locked=false
    private var lastReset=-1_000_000L
    private var crop: Rect?=null
    private var lastGood: Rect?=null
    private var misses=0
    init {
        var selected=if(useGpu) Delegate.GPU else Delegate.CPU
        landmarker=try {create(selected)} catch(e: RuntimeException) {if(!useGpu)throw e;selected=Delegate.CPU;create(selected)}
        delegate=selected;delegateName=if(selected==Delegate.GPU) "GPU" else if(useGpu) "CPU（GPU 不可用）" else "CPU"
    }
    private fun create(selected: Delegate)=PoseLandmarker.createFromOptions(context,PoseLandmarker.PoseLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath(model).setDelegate(selected).build()).setRunningMode(RunningMode.VIDEO)
        .setNumPoses(1).setMinPoseDetectionConfidence(.5f).setMinPosePresenceConfidence(.5f).setMinTrackingConfidence(.5f).build())

    private fun infer(bitmap: Bitmap,at: Long): List<PosePoint> {
        val region=crop
        // MPImage.close() recycles its Bitmap. Keep the source alive for recovery's
        // second inference and for frame geometry, even when createBitmap aliases it.
        val regionBitmap=region?.let {Bitmap.createBitmap(bitmap,it.left,it.top,it.width(),it.height())}
        val selected=if(regionBitmap==null||regionBitmap===bitmap)bitmap.copy(Bitmap.Config.ARGB_8888,false) else regionBitmap
        return try {
            val image=BitmapImageBuilder(selected).build()
            val result=try {landmarker.detectForVideo(image,at)} finally {image.close()}
            result.landmarks().firstOrNull()?.map {
                val vis=it.visibility().orElse(0f);val presence=it.presence().orElse(0f)
                val x=if(region==null)it.x().toDouble() else (region.left+it.x().toDouble()*region.width())/bitmap.width
                val y=if(region==null)it.y().toDouble() else (region.top+it.y().toDouble()*region.height())/bitmap.height
                PosePoint(x.toFloat(),y.toFloat(),vis>=.55f&&presence>=.5f,vis,presence,x,y)
            }.orEmpty()
        } finally {selected.recycle()}
    }
    private fun valid(ps: List<PosePoint>,i: Int,minimum: Float=.55f):Boolean=ps.getOrNull(i)?.let {
        it.visibility>=minimum&&it.presence>=.5f&&it.preciseX in .02.. .98&&it.preciseY in .02.. .98 }==true
    private fun upright(ps: List<PosePoint>):Boolean=ps.size==33&&listOf(11,12,23,24).all {ps[it].visibility>=.55f&&ps[it].presence>=.5f}&&
        (ps[23].preciseY+ps[24].preciseY-ps[11].preciseY-ps[12].preciseY)/2>.03
    private fun inverted(ps: List<PosePoint>,width: Int,height: Int):Boolean {
        if(ps.size!=33||!listOf(11,12,23,24).all {valid(ps,it)})return false
        val shoulder=(ps[11].preciseY+ps[12].preciseY)/2;val hip=(ps[23].preciseY+ps[24].preciseY)/2
        val dx=(ps[11].preciseX+ps[12].preciseX-ps[23].preciseX-ps[24].preciseX)/2*width/height;val unit=hypot(dx,hip-shoulder)
        if(unit<.03||shoulder-hip<.2*unit)return false
        if((25..28).any {valid(ps,it,.5f)&&ps[it].preciseY<hip-.2*unit})return true
        return valid(ps,0)&&ps[0].preciseY>shoulder+.15*unit&&(25..28).count {valid(ps,it,.2f)&&ps[it].preciseY<hip-.2*unit}>=2
    }
    private fun personBox(ps: List<PosePoint>,w: Int,h: Int):Rect? {
        if(!upright(ps))return null
        val feet=(27..32).filter {valid(ps,it)}.map {ps[it]};val body=(11..32).filter {valid(ps,it)}.map {ps[it]}
        if(feet.isEmpty()||body.isEmpty())return null
        val shoulder=(ps[11].preciseY+ps[12].preciseY)/2;val hip=(ps[23].preciseY+ps[24].preciseY)/2
        val dx=(ps[11].preciseX+ps[12].preciseX-ps[23].preciseX-ps[24].preciseX)/2*w;val unit=hypot(dx,(hip-shoulder)*h)
        val box=Rect(maxOf(0,(body.minOf {it.preciseX}*w-.6*unit).toInt()),maxOf(0,(shoulder*h-.8*unit).toInt()),
            minOf(w,ceil(body.maxOf {it.preciseX}*w+.6*unit).toInt()),minOf(h,ceil(feet.maxOf {it.preciseY}*h+.35*unit).toInt()))
        return if(box.width()>=64&&box.height()>=64)box else null
    }
    fun process(proxy: ImageProxy,front: Boolean,at: Long):PoseFrame {
        val started=SystemClock.elapsedRealtime();val raw=proxy.toBitmap()
        val matrix=Matrix().apply {postRotate(proxy.imageInfo.rotationDegrees.toFloat());if(front)postScale(-1f,1f)}
        val uprightBitmap=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true)
        try {
            val timestamp=maxOf(at,lastTimestamp+1);lastTimestamp=timestamp
            var ps=infer(uprightBitmap,timestamp);val bad=inverted(ps,uprightBitmap.width,uprightBitmap.height)
            misses=if(ps.isEmpty())misses+1 else 0;val lost=crop!=null&&misses>=3
            if(firstAt<0)firstAt=at;uprightStreak=if(upright(ps))uprightStreak+1 else 0;if(uprightStreak>=3)locked=true
            val retry=(bad||lost)&&(locked||at-firstAt>=2000)&&at-lastReset>=500
            if(!bad&&!lost)personBox(ps,uprightBitmap.width,uprightBitmap.height)?.let {lastGood=it}
            else if(retry) {
                lastReset=at;landmarker.close();landmarker=create(delegate);crop=if(lost)null else lastGood
                ps=infer(uprightBitmap,timestamp)
                if(upright(ps)&&!inverted(ps,uprightBitmap.width,uprightBitmap.height)) {misses=0;personBox(ps,uprightBitmap.width,uprightBitmap.height)?.let {lastGood=it}}
                else ps=emptyList()
            } else ps=emptyList()
            val body=ps.size==33&&listOf(11,12,23,24).all {valid(ps,it)};val feet=ps.size==33&&listOf(27,28).all {valid(ps,it)}
            val hip=if(ps.size==33)(ps[23].y+ps[24].y)/2.0 else 0.0;val shoulder=if(ps.size==33)(ps[11].y+ps[12].y)/2.0 else 0.0
            val dx=if(ps.size==33)(ps[23].x+ps[24].x-ps[11].x-ps[12].x)/2.0*uprightBitmap.width/uprightBitmap.height else 0.0
            return PoseFrame(at,ps,uprightBitmap.width,uprightBitmap.height,.7*hip+.3*shoulder,hypot(dx,hip-shoulder),body,feet,SystemClock.elapsedRealtime()-started)
        } finally {if(uprightBitmap!==raw)uprightBitmap.recycle();raw.recycle()}
    }
    override fun close()=landmarker.close()
}
