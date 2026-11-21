package cn.family.jumpcounter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos

/** Indeterminate preparation indicator; finishes as soon as local data is ready. */
internal class LaunchLoadingView(context: Context): FrameLayout(context) {
    init {
        setBackgroundColor(Color.WHITE)
        val density=resources.displayMetrics.density
        fun dp(value:Int)=(value*density+.5f).toInt()
        val column=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
            contentDescription="跳绳助手，正在加载"
        }
        column.addView(ImageView(context).apply {
            setImageResource(R.drawable.jumpup_logo);scaleType=ImageView.ScaleType.FIT_CENTER
            background=GradientDrawable().apply {setColor(Color.rgb(241,247,241));cornerRadius=dp(28).toFloat()}
            clipToOutline=true
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(128),dp(128)))
        column.addView(TextView(context).apply {
            text="跳绳助手";textSize=20f;setTextColor(Color.rgb(32,40,32))
            typeface=Typeface.create("sans-serif",Typeface.BOLD);gravity=Gravity.CENTER
        },LinearLayout.LayoutParams(-2,-2).apply {topMargin=dp(20)})
        column.addView(LoadingDots(context),LinearLayout.LayoutParams(dp(64),dp(28)).apply {topMargin=dp(14)})
        addView(column,LayoutParams(-2,-2,Gravity.CENTER))
    }
}

private class LoadingDots(context: Context): View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=Color.rgb(40,112,75)}
    private val epoch=SystemClock.uptimeMillis()
    override fun onDraw(canvas: Canvas){
        super.onDraw(canvas)
        val density=resources.displayMetrics.density
        val time=(SystemClock.uptimeMillis()-epoch)%1000/1000.0
        for(i in 0..2){
            val pulse=(1+cos(2*PI*(time-i*.18)))/2
            paint.alpha=(65+190*pulse).toInt()
            canvas.drawCircle(width/2f+(i-1)*16*density,height/2f-(3*pulse*density).toFloat(),3*density,paint)
        }
        if(isShown&&windowVisibility==VISIBLE)postInvalidateOnAnimation()
    }
}
