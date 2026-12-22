package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Draws one page: child i is item i, placed on the grid. In edit mode children are dragged instead of tapped. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, val page: Page, private val build: (Item) -> View) : ViewGroup(context) {
    var editing = false
        set(v) {
            field = v
            invalidate()
        }
    var onDrop: (index: Int, x: Int, y: Int) -> Unit = { _, _, _ -> }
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
            }
            MotionEvent.ACTION_MOVE -> if (held >= 0) {
                if (hypot(ev.x - downX, ev.y - downY) > slop) moved = true
                if (moved) getChildAt(held).apply {
                    translationX = ev.x - downX
                    translationY = ev.y - downY
                    translationZ = 20f
                    alpha = 0.8f
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held >= 0) {
                val i = held
                held = -1
                val c = getChildAt(i)
                val x = ((c.left + c.translationX) * page.cols / width).roundToInt()
                val y = ((c.top + c.translationY) * page.rows / height).roundToInt()
                c.translationX = 0f
                c.translationY = 0f
                c.translationZ = 0f
                c.alpha = 1f
                if (ev.actionMasked == MotionEvent.ACTION_UP) if (moved) onDrop(i, x, y) else onPick(i)
            }
        }
        return true
    }
}
