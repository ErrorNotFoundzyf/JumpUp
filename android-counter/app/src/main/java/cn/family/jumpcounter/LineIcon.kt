package cn.family.jumpcounter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Small coherent native line icons, without button chrome, assets or shadows. */
class LineIcon(context: Context,private val kind: String,private val tint: Int):View(context) {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=tint;style=Paint.Style.STROKE;strokeWidth=1.8f;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas);canvas.save();val s=minOf(width,height)/24f;canvas.translate((width-24*s)/2,(height-24*s)/2);canvas.scale(s,s)
        fun line(vararg xy: Float){val path=Path();path.moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)path.lineTo(xy[i],xy[i+1]);canvas.drawPath(path,pen)}
        when(kind){
            "home"->{canvas.drawArc(5f,2f,19f,17f,180f,180f,false,pen);canvas.drawRoundRect(3f,10f,7f,18f,2f,2f,pen);canvas.drawRoundRect(17f,10f,21f,18f,2f,2f,pen);canvas.drawArc(5f,12f,19f,23f,0f,180f,false,pen)}
            "history"->{canvas.drawRoundRect(4f,2f,20f,22f,2f,2f,pen);line(8f,7f,16f,7f);line(8f,12f,16f,12f);line(8f,17f,14f,17f)}
            "settings"->{for(i in 0..7){val a=i*Math.PI/4;canvas.drawLine((12+8*kotlin.math.cos(a)).toFloat(),(12+8*kotlin.math.sin(a)).toFloat(),(12+10*kotlin.math.cos(a)).toFloat(),(12+10*kotlin.math.sin(a)).toFloat(),pen)};canvas.drawCircle(12f,12f,8f,pen);canvas.drawCircle(12f,12f,3f,pen)}
            "calendar"->{canvas.drawRoundRect(3f,5f,21f,22f,2f,2f,pen);line(3f,10f,21f,10f);line(7f,2f,7f,7f);line(17f,2f,17f,7f)}
            "plus"-> {line(12f,4f,12f,20f);line(4f,12f,20f,12f)}
            "back"->line(15f,4f,7f,12f,15f,20f)
            "close"->{line(5f,5f,19f,19f);line(19f,5f,5f,19f)}
            "camera"->{
                canvas.drawRoundRect(5f,8f,19f,17f,1.5f,1.5f,pen)
                line(9f,8f,10f,6f,14f,6f,15f,8f);canvas.drawCircle(12f,12.5f,2.5f,pen)
                canvas.drawArc(1.5f,1.5f,22.5f,22.5f,205f,115f,false,pen)
                line(16.5f,5.3f,20f,5.3f,20f,1.8f)
                canvas.drawArc(1.5f,1.5f,22.5f,22.5f,25f,115f,false,pen)
                line(7.5f,18.7f,4f,18.7f,4f,22.2f)
            }
            "volume"->{
                line(3f,9f,7f,9f,12f,5f,12f,19f,7f,15f,3f,15f,3f,9f)
                canvas.drawArc(10f,8f,18f,16f,-65f,130f,false,pen)
                // Include the stroke inside the 24 x 24 icon bounds.
                canvas.drawArc(10f,4f,22f,20f,-60f,120f,false,pen)
            }
            "export"->{line(4f,12f,4f,21f,20f,21f,20f,12f);line(12f,16f,12f,3f);line(7f,8f,12f,3f,17f,8f)}
            "restore"->{canvas.drawArc(3f,4f,21f,22f,-140f,300f,false,pen);line(3f,3f,3f,10f,10f,10f)}
            "play"->line(8f,4f,20f,12f,8f,20f,8f,4f)
            else->line(9f,5f,16f,12f,9f,19f)
        }
        canvas.restore()
    }
}
