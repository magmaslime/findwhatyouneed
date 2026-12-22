package com.magmaslime.promptlauncher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/** Draws one page: child i is item i, placed on the grid. */
@SuppressLint("ViewConstructor")
class PageView(context: Context, val page: Page, private val editing: Boolean, build: (Item) -> FrameLayout) : ViewGroup(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unit = resources.displayMetrics.density
    private var glow: RectF? = null
    private var glowRadius = 0f

    init {
        setWillNotDraw(false)
        clipChildren = false
        page.items.forEachIndexed { i, item ->
            val v = build(item)
            addView(v)
            if (editing) {
                v.addBadge()
                v.wiggle(1.7f / maxOf(item.w, item.h), i)
            }
        }
    }

    fun frame(i: Int) = getChildAt(i) as FrameLayout

    private fun edge(i: Int, count: Int, total: Int) = total * i / count

    fun cell(x: Int, y: Int, w: Int, h: Int) = RectF(
        edge(x, page.cols, width).toFloat(), edge(y, page.rows, height).toFloat(),
        edge(x + w, page.cols, width).toFloat(), edge(y + h, page.rows, height).toFloat(),
    )

    /** Shows where the thing being dragged would land; null clears it. */
    fun light(area: RectF?, radius: Float = 24 * unit) {
        if (area == glow) return
        glow = area
        glowRadius = radius
        invalidate()
    }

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
            val c = frame(i)
            c.layout(left, top, left + c.measuredWidth, top + c.measuredHeight)
            c.placeBadge()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val g = glow ?: return
        paint.color = 0x4DFFFFFF
        canvas.drawRoundRect(g, glowRadius, glowRadius, paint)
    }
}

/** The part of an item people think of as the thing itself: the icon without its name. Set by [Blocks]. */
val FrameLayout.anchor: View get() = tag as? View ?: this

/** The round minus in the corner while editing. */
@SuppressLint("ViewConstructor")
private class Badge(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        paint.color = 0xFFD5D5DA.toInt()
        canvas.drawCircle(s / 2, s / 2, s / 2, paint)
        paint.color = 0xFF1C1C1E.toInt()
        canvas.drawRoundRect(s * 0.27f, s * 0.45f, s * 0.73f, s * 0.55f, s * 0.05f, s * 0.05f, paint)
    }
}

fun FrameLayout.addBadge() {
    clipChildren = false
    clipToPadding = false
    val size = (23 * resources.displayMetrics.density).toInt()
    // In front of cards, which are lifted off the page.
    addView(Badge(context).apply { translationZ = 30 * resources.displayMetrics.density }, FrameLayout.LayoutParams(size, size))
}

/** Moves the badge onto the corner of the icon. Call after layout. */
fun FrameLayout.placeBadge() {
    val badge = (0 until childCount).map { getChildAt(it) }.firstOrNull { it is Badge } ?: return
    val r = Rect(0, 0, anchor.width, anchor.height)
    if (anchor !== this) offsetDescendantRectToMyCoords(anchor, r)
    badge.translationX = r.left - badge.left - badge.width * 0.35f
    badge.translationY = r.top - badge.top - badge.height * 0.35f
}

fun FrameLayout.badgeCentre(): Pair<Float, Float>? {
    val b = (0 until childCount).map { getChildAt(it) }.firstOrNull { it is Badge } ?: return null
    val p = IntArray(2)
    b.getLocationInWindow(p)
    return p[0] + b.width / 2f to p[1] + b.height / 2f
}

/** The gentle shake that shows things can be moved. Runs only while the view is on screen. */
fun View.wiggle(angle: Float, seed: Int) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    val shake = ObjectAnimator.ofFloat(this, View.ROTATION, -angle, angle).apply {
        duration = 125L + seed % 4 * 13
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
    }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = shake.start()
        override fun onViewDetachedFromWindow(v: View) = shake.cancel()
    })
    if (isAttachedToWindow) shake.start()
}
