package com.magmaslime.promptlauncher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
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
                if (Stretch.can(item)) v.addGrip(gripsLeft(item))
                v.wiggle(1.7f / maxOf(item.w, item.h), i)
            }
        }
    }

    fun frame(i: Int) = getChildAt(i) as FrameLayout

    /** Whether [i] is made larger by its lower left corner. At the right edge of the screen the other one has nowhere to go. */
    fun gripsLeft(i: Item) = i.x > 0 && i.x + i.w == page.cols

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
            c.placeGrip()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val g = glow ?: return
        paint.color = if (whiteBehind) 0x1F000000 else 0x4DFFFFFF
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

private val FrameLayout.badge get() = (0 until childCount).map { getChildAt(it) }.firstOrNull { it is Badge }

fun FrameLayout.addBadge() {
    clipChildren = false
    clipToPadding = false
    val size = dp(23)
    // In front of cards, which are lifted off the page.
    addView(Badge(context).apply { translationZ = 30 * unit }, FrameLayout.LayoutParams(size, size))
}

/** Moves the badge onto the corner of the icon. Call after layout. */
fun FrameLayout.placeBadge() {
    val badge = badge ?: return
    val r = Rect(0, 0, anchor.width, anchor.height)
    if (anchor !== this) offsetDescendantRectToMyCoords(anchor, r)
    badge.translationX = r.left - badge.left - badge.width * 0.35f
    badge.translationY = r.top - badge.top - badge.height * 0.35f
}

/** The middle of the badge in the window, or null while there is none. */
fun FrameLayout.badgeCentre(): Pair<Float, Float>? = badge?.inWindow()?.let { it.centerX() to it.centerY() }

/** The handle on the corner of what can be made larger or smaller: a piece of arc that follows the corner of the card. */
@SuppressLint("ViewConstructor")
private class Grip(context: Context, val onLeft: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    /** How round the card's corner is. */
    var round = 0f

    override fun onDraw(canvas: Canvas) {
        if (onLeft) canvas.scale(-1f, 1f, width / 2f, 0f)
        val corner = width * EDGE
        for ((thick, colour) in listOf(7f to 0x59000000, 4.6f to 0xFFF5F5F7.toInt())) {
            paint.strokeWidth = thick * unit
            paint.color = colour
            canvas.drawArc(corner - 2 * round, corner - 2 * round, corner, corner, 18f, 54f, false, paint)
        }
    }

    companion object {
        /** Where in it the card's corner is, as a part of its side. */
        const val EDGE = 0.78f
    }
}

private val FrameLayout.grip get() = (0 until childCount).map { getChildAt(it) }.firstNotNullOfOrNull { it as? Grip }

fun FrameLayout.addGrip(onLeft: Boolean) = addView(Grip(context, onLeft).apply { translationZ = 30 * unit }, FrameLayout.LayoutParams(dp(42), dp(42)))

/** Moves the grip onto the corner of the card. Call after layout. */
fun FrameLayout.placeGrip() {
    val grip = grip ?: return
    val look = Outline()
    val r = Rect()
    anchor.outlineProvider?.getOutline(anchor, look)
    // What has no card gets the corner one would have.
    val card = look.getRect(r) && look.radius > 0
    if (!card) r.set(0, 0, anchor.width, anchor.height)
    grip.round = maxOf(if (card) look.radius else context.corner(minOf(r.width(), r.height()).toFloat()), 16 * unit)
    if (anchor !== this) offsetDescendantRectToMyCoords(anchor, r)
    grip.translationX = (if (grip.onLeft) r.left - grip.width * (1 - Grip.EDGE) else r.right - grip.width * Grip.EDGE) - grip.left
    grip.translationY = r.bottom - grip.height * Grip.EDGE - grip.top
    grip.invalidate()
}

/** The middle of the grip in the window, or null while there is none. */
fun FrameLayout.gripCentre(): Pair<Float, Float>? = grip?.inWindow()?.let { it.centerX() to it.centerY() }

/** Draws attention to the grip. */
fun FrameLayout.pulseGrip() {
    val g = grip ?: return
    fun to(size: Float, left: Int) {
        g.animate().scaleX(size).scaleY(size).setDuration(260).withEndAction { if (left > 0) to(if (size > 1) 1f else 1.5f, left - 1) }.start()
    }
    to(1.5f, 5)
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
