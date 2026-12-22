package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** A rounded square tile that redraws itself every [every] milliseconds, but only while it can be seen. */
@SuppressLint("ViewConstructor")
abstract class Tile(context: Context, private val every: Long) : View(context) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, every - System.currentTimeMillis() % every)
        }
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        removeCallbacks(tick)
        if (visible) tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    protected fun card(canvas: Canvas, colour: Int) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        val s = width.toFloat()
        canvas.drawRoundRect(0f, 0f, s, height.toFloat(), s * 0.15f, s * 0.15f, paint)
    }
}

/** Weekday in the accent colour over a big day number. */
@SuppressLint("ViewConstructor")
class CalendarTile(context: Context, private val accent: Int) : Tile(context, 60_000) {
    override fun onDraw(canvas: Canvas) {
        card(canvas, Color.WHITE)
        val s = width.toFloat()
        val now = Date()
        fun text(words: String, size: Float, y: Float, colour: Int, face: Typeface) {
            paint.color = colour
            paint.typeface = face
            paint.textSize = s * size
            // Long names in some languages shrink to fit.
            val w = paint.measureText(words)
            if (w > s * 0.8f) paint.textSize *= s * 0.8f / w
            canvas.drawText(words, s * 0.11f, s * y, paint)
        }
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        text(SimpleDateFormat("EEEE", Locale.getDefault()).format(now).uppercase(), 0.095f, 0.2f, accent, medium)
        text(SimpleDateFormat("d", Locale.getDefault()).format(now), 0.36f, 0.53f, Color.BLACK, Typeface.create("sans-serif", Typeface.NORMAL))
        text(SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(now), 0.1f, 0.87f, 0xFF8E8E93.toInt(), medium)
    }
}

/** A clock face with hands. */
@SuppressLint("ViewConstructor")
class ClockTile(context: Context) : Tile(context, 1000) {
    override fun onDraw(canvas: Canvas) {
        card(canvas, 0xFF1C1C1E.toInt())
        val s = width.toFloat()
        val c = s / 2
        val r = s * 0.42f
        paint.color = Color.WHITE
        canvas.drawCircle(c, c, r, paint)

        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        paint.textSize = s * 0.085f
        val drop = -(paint.ascent() + paint.descent()) / 2
        for (h in 1..12) {
            val a = Math.PI * h / 6
            canvas.drawText("$h", c + (r * 0.8f * sin(a)).toFloat(), c - (r * 0.8f * cos(a)).toFloat() + drop, paint)
        }
        val t = Calendar.getInstance()
        val sec = t.get(Calendar.SECOND)
        val min = t.get(Calendar.MINUTE) + sec / 60f
        val hour = t.get(Calendar.HOUR) + min / 60f
        contentDescription = "Clock"
        fun hand(turn: Float, length: Float, tail: Float, thick: Float, colour: Int) {
            val a = turn * 2 * Math.PI
            paint.color = colour
            paint.strokeWidth = s * thick
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(
                c - (r * tail * sin(a)).toFloat(), c + (r * tail * cos(a)).toFloat(),
                c + (r * length * sin(a)).toFloat(), c - (r * length * cos(a)).toFloat(), paint,
            )
        }
        hand(hour / 12, 0.5f, 0f, 0.028f, Color.BLACK)
        hand(min / 60, 0.82f, 0f, 0.022f, Color.BLACK)
        hand(sec / 60f, 0.88f, 0.18f, 0.008f, 0xFFFF9500.toInt())
        canvas.drawCircle(c, c, s * 0.018f, paint)
    }
}
