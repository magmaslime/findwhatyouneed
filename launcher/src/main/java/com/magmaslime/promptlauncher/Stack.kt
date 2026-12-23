package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Several widgets in one place; swipe up or down to change. */
@SuppressLint("ViewConstructor")
class StackView(context: Context, private val cards: List<View>, start: Int, private val ink: Int, private val onChange: (Int) -> Unit) : FrameLayout(context) {
    private val unit = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downY = 0f
    private var downX = 0f
    private var from = 0f
    private var speed: VelocityTracker? = null
    private var dots = 0f
    private val at = Spring(start.toFloat(), 0.4f, 0.85f) { place(it) }
    val current get() = Math.round(at.target).coerceIn(0, cards.lastIndex)

    init {
        clipChildren = false
        contentDescription = "Widget stack"
        cards.forEach { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        place(at.value)
    }

    override fun onDetachedFromWindow() {
        at.stop()
        super.onDetachedFromWindow()
    }

    private fun place(v: Float) {
        cards.forEachIndexed { i, card ->
            val off = i - v
            card.translationY = off * height
            val near = (1 - abs(off)).coerceIn(0f, 1f)
            card.scaleX = 0.86f + 0.14f * near
            card.scaleY = card.scaleX
            card.alpha = near
            card.visibility = if (abs(off) < 1) VISIBLE else INVISIBLE
        }
        invalidate()
    }

    /** Dots on the right edge, only while changing. */
    override fun dispatchDraw(canvas: Canvas) {
        canvas.save()
        // At rest nothing is cut off, so the card keeps its shadow.
        if (abs(at.value - Math.round(at.value)) > 0.001f) canvas.clipRect(0, 0, width, height)
        super.dispatchDraw(canvas)
        canvas.restore()
        if (dots <= 0f) return
        val gap = 10 * unit
        val top = height / 2f - gap * (cards.size - 1) / 2
        for (i in cards.indices) {
            val near = (1 - abs(i - at.value)).coerceIn(0f, 1f)
            paint.color = ink
            paint.alpha = ((80 + 175 * near) * dots).toInt()
            canvas.drawCircle(width - 4 * unit, top + i * gap, 2.6f * unit, paint)
        }
    }

    private val hide = Runnable { dots = 0f; invalidate() }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> return abs(e.y - downY) > slop && abs(e.y - downY) > abs(e.x - downX)
        }
        return false
    }

    private fun begin(e: MotionEvent) {
        downX = e.x
        downY = e.y
        from = at.value
        speed?.recycle()
        speed = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> {
                removeCallbacks(hide)
                dots = 1f
                at.follow(Spring.rubberBand(from - (e.y - downY) / height, 0f, cards.lastIndex.toFloat()))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speed?.computeCurrentVelocity(1000)
                val v = -(speed?.yVelocity ?: 0f) / height
                val was = Math.round(from)
                val to = Math.round(at.value + v * 0.18f).coerceIn(was - 1, was + 1).coerceIn(0, cards.lastIndex)
                at.animateTo(to.toFloat(), v.coerceIn(-12f, 12f))
                onChange(to)
                postDelayed(hide, 900)
            }
        }
        return true
    }
}
