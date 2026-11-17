package cn.family.jumpcounter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

class PoseOverlay(context: Context) : View(context) {
    var frame: PoseFrame? = null
        set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val f = frame ?: return
        val scale = minOf(width.toFloat() / f.width, height.toFloat() / f.height)
        val dx = (width - f.width * scale) / 2
        val dy = (height - f.height * scale) / 2
        paint.color = if (f.reliable) Color.rgb(82, 240, 170) else Color.YELLOW
        val edges = listOf(11 to 12, 11 to 23, 12 to 24, 23 to 24, 11 to 13, 13 to 15,
            12 to 14, 14 to 16, 23 to 25, 25 to 27, 24 to 26, 26 to 28)
        for ((a, b) in edges) {
            val p = f.points.getOrNull(a) ?: continue; val q = f.points.getOrNull(b) ?: continue
            if (p.visible && q.visible) canvas.drawLine(dx + p.x * f.width * scale,
                dy + p.y * f.height * scale, dx + q.x * f.width * scale, dy + q.y * f.height * scale, paint)
        }
        for (p in f.points) if (p.visible) canvas.drawCircle(dx + p.x * f.width * scale, dy + p.y * f.height * scale, 5f, paint)
    }
}
