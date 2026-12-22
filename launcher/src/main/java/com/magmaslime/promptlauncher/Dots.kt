package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import kotlin.math.abs

/** Page dots that fade across as pages move. */
@SuppressLint("ViewConstructor")
class Dots(context: Context, private val count: Int, colour: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colour }
    private val unit = resources.displayMetrics.density

    var at = 0f
        set(v) {
            field = v
            contentDescription = "Page ${Math.round(v) + 1} of $count"
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val gap = 14 * unit
        val start = width / 2f - gap * (count - 1) / 2
        for (i in 0 until count) {
            val near = (1 - abs(i - at)).coerceIn(0f, 1f)
            paint.alpha = (90 + 165 * near).toInt()
            canvas.drawCircle(start + i * gap, height / 2f, (2.6f + 0.7f * near) * unit, paint)
        }
    }
}
