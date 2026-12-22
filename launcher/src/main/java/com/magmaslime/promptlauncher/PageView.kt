package com.magmaslime.promptlauncher

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Draws one page: child i is item i, placed on the grid. In edit mode children are dragged instead of tapped. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, val page: Page, private val build: (Item) -> View) : ViewGroup(context) {
    var editing = false
        set(v) {
            field = v
            invalidate()
            if (isAttachedToWindow) wiggle(v)
        }

    /** Returns false if the item can't go there; it then glides back. */
    var onDrop: (index: Int, x: Int, y: Int) -> Boolean = { _, _, _ -> false }
    var onPick: (index: Int) -> Unit = {}

    private val gridPaint = Paint().apply { color = 0x55FFFFFF; strokeWidth = resources.displayMetrics.density }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var held = -1
    private var moved = false
    private var downX = 0f
    private var downY = 0f

    init {
        setWillNotDraw(false)
        clipChildren = false
        page.items.forEach { addView(build(it)) }
    }

    private val wiggles = mutableListOf<Animator>()

    /** The gentle shake that shows things can be moved. Bigger items turn less. */
    private fun wiggle(on: Boolean) {
        wiggles.forEach { it.cancel() }
        wiggles.clear()
        for (i in 0 until childCount) getChildAt(i).rotation = 0f
        if (!on || !ValueAnimator.areAnimatorsEnabled()) return
        for (i in 0 until childCount) {
            val angle = 1.6f / maxOf(page.items[i].w, page.items[i].h)
            wiggles += ObjectAnimator.ofFloat(getChildAt(i), View.ROTATION, -angle, angle).apply {
                duration = 130L + i % 4 * 12
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        wiggle(editing)
    }

    override fun onDetachedFromWindow() {
        wiggle(false)
        super.onDetachedFromWindow()
    }

    private fun edge(i: Int, count: Int, total: Int) = total * i / count

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = MeasureSpec.getSize(heightSpec)
        setMeasuredDimension(w, h)
        page.items.forEachIndexed { i, it ->
            getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(edge(it.x + it.w, page.cols, w) - edge(it.x, page.cols, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(edge(it.y + it.h, page.rows, h) - edge(it.y, page.rows, h), MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        page.items.forEachIndexed { i, it ->
            val left = edge(it.x, page.cols, width)
            val top = edge(it.y, page.rows, height)
            val c = getChildAt(i)
            c.layout(left, top, left + c.measuredWidth, top + c.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!editing) return
        for (i in 0..page.cols) edge(i, page.cols, width).toFloat().let { canvas.drawLine(it, 0f, it, height.toFloat(), gridPaint) }
        for (i in 0..page.rows) edge(i, page.rows, height).toFloat().let { canvas.drawLine(0f, it, width.toFloat(), it, gridPaint) }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = editing

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!editing) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = (childCount - 1 downTo 0).firstOrNull {
                    val c = getChildAt(it)
                    ev.x >= c.left && ev.x < c.right && ev.y >= c.top && ev.y < c.bottom
                } ?: -1
                downX = ev.x
                downY = ev.y
                moved = false
                if (held >= 0) getChildAt(held).animate().scaleX(1.08f).scaleY(1.08f).alpha(0.9f).setDuration(120).start()
            }
            MotionEvent.ACTION_MOVE -> if (held >= 0) {
                if (hypot(ev.x - downX, ev.y - downY) > slop) moved = true
                if (moved) getChildAt(held).apply {
                    translationX = ev.x - downX
                    translationY = ev.y - downY
                    translationZ = 20f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held >= 0) {
                val i = held
                held = -1
                val c = getChildAt(i)
                val x = ((c.left + c.translationX) * page.cols / width).roundToInt()
                val y = ((c.top + c.translationY) * page.rows / height).roundToInt()
                val placed = ev.actionMasked == MotionEvent.ACTION_UP && moved && onDrop(i, x, y)
                // When placed, the page is rebuilt and the new view carries on from here.
                if (!placed) c.animate().translationX(0f).translationY(0f).translationZ(0f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(320).setInterpolator(OvershootInterpolator(1.2f)).start()
                if (ev.actionMasked == MotionEvent.ACTION_UP && !moved) onPick(i)
            }
        }
        return true
    }
}
