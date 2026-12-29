package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/** Something in front of the home screen that closes when tapped outside. [onMove] hears how far open it is, 0 to 1. */
@SuppressLint("ViewConstructor")
abstract class Overlay(context: Context, damping: Float, private val onMove: (Float) -> Unit, private val onGone: () -> Unit) : FrameLayout(context) {
    private var gone = false
    private val open = Spring(0f, 0.36f, damping) { place(it); onMove(it) }

    init {
        setOnClickListener { dismiss() }
    }

    protected fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    protected abstract fun place(at: Float)

    fun show(parent: ViewGroup) {
        parent.addView(this, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        place(0f)
        open.animateTo(1f)
    }

    /** How far open it is, moves with a finger, and where it goes when let go. */
    protected val at get() = open.value
    protected fun follow(to: Float) = open.follow(to)
    protected fun settle(speed: Float) = open.animateTo(1f, speed)

    fun dismiss(atOnce: Boolean = false, speed: Float? = null) {
        if (gone) return
        gone = true
        onGone()
        val finish = {
            onMove(0f)
            (parent as? ViewGroup)?.removeView(this)
        }
        if (atOnce) {
            open.stop()
            finish()
        } else if (speed != null) open.animateTo(0f, speed) { finish() }
        else open.animateTo(0f) { finish() }
    }

    /** A closing overlay no longer catches touches. */
    override fun dispatchTouchEvent(ev: MotionEvent) = !gone && super.dispatchTouchEvent(ev)
}

class Choice(val text: String, val icon: Int, val danger: Boolean = false, val action: () -> Unit)

/** A menu that grows out of the thing that was held, which stays visible above the blur. */
@SuppressLint("ViewConstructor")
class PopMenu(
    context: Context, private val anchor: RectF, picture: Bitmap?, private val safe: Rect, choices: List<Choice>,
    onMove: (Float) -> Unit, onGone: () -> Unit,
) : Overlay(context, 0.78f, onMove, onGone) {
    private val card = LinearLayout(context)
    private val held = ImageView(context)

    init {
        setBackgroundColor(0x40000000)
        if (picture != null) {
            held.setImageBitmap(picture)
            addView(held, LayoutParams(anchor.width().toInt(), anchor.height().toInt()))
            held.x = anchor.left
            held.y = anchor.top
        }
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply { setColor(0xF02C2C2E.toInt()); cornerRadius = dp(22).toFloat() }
        card.clipToOutline = true
        card.elevation = dp(12).toFloat()
        card.isClickable = true
        choices.forEachIndexed { i, c ->
            if (i > 0) card.addView(View(context).apply { setBackgroundColor(0x1FFFFFFF) }, LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, dp(1) / 2)))
            val colour = if (c.danger) 0xFFFF453A.toInt() else Color.WHITE
            card.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), 0, dp(16), 0)
                val ripple = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                setBackgroundResource(ripple.resourceId)
                addView(TextView(context).apply {
                    text = c.text
                    textSize = 16f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(colour)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(ImageView(context).apply { setImageResource(c.icon); setColorFilter(colour) }, LinearLayout.LayoutParams(dp(20), dp(20)))
                contentDescription = c.text
                setOnClickListener { dismiss(); c.action() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
        }
        addView(card, LayoutParams(dp(256), WRAP_CONTENT))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val gap = dp(14)
        val below = anchor.bottom + gap + card.height <= height - safe.bottom - gap
        val top = if (below) anchor.bottom + gap else maxOf(safe.top + gap * 1f, anchor.top - gap - card.height)
        val left = (if (anchor.centerX() < width / 2f) anchor.left else anchor.right - card.width).coerceIn(gap * 1f, maxOf(gap * 1f, width - gap * 1f - card.width))
        card.x = left
        card.y = top
        card.pivotX = (anchor.centerX() - left).coerceIn(0f, card.width * 1f)
        card.pivotY = if (below) 0f else card.height * 1f
    }

    override fun place(at: Float) {
        background?.alpha = (at.coerceIn(0f, 1f) * 64).toInt()
        card.scaleX = 0.2f + 0.8f * at
        card.scaleY = card.scaleX
        card.alpha = (at * 1.8f).coerceIn(0f, 1f)
        held.scaleX = 1 + 0.1f * at
        held.scaleY = held.scaleX
    }
}

/** A panel that rises from the bottom. */
@SuppressLint("ViewConstructor")
class Sheet(context: Context, title: String, bottom: Int, content: View, done: (() -> Unit)?, onMove: (Float) -> Unit, onGone: () -> Unit) : Overlay(context, 0.9f, onMove, onGone) {
    private val panel = LinearLayout(context)
    private val body: ViewGroup
    private val tall = resources.displayMetrics.heightPixels * 0.8f
    val heading = TextView(context)

    init {
        setBackgroundColor(0x59000000)
        panel.orientation = LinearLayout.VERTICAL
        panel.isClickable = true
        panel.background = GradientDrawable().apply {
            setColor(0xF51C1C1E.toInt())
            val r = dp(32).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        panel.addView(View(context).apply {
            background = GradientDrawable().apply { setColor(0x4DFFFFFF); cornerRadius = dp(3).toFloat() }
        }, LinearLayout.LayoutParams(dp(38), dp(5)).also { it.gravity = Gravity.CENTER_HORIZONTAL; it.topMargin = dp(9) })
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading.apply {
            text = title
            textSize = 20f
            typeface = Face.medium
            setTextColor(Color.WHITE)
            setPadding(dp(22), dp(14), dp(22), dp(12))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (done != null) head.addView(TextView(context).apply {
            text = "Done"
            contentDescription = "Save"
            textSize = 17f
            typeface = heading.typeface
            setTextColor(0xFF0A84FF.toInt())
            setPadding(dp(22), dp(14), dp(22), dp(12))
            setOnClickListener { dismiss(); done() }
        })
        panel.addView(head)
        // Long lists scroll by themselves.
        body = content as? ListView ?: ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(content)
        }
        body.setPadding(dp(14), 0, dp(14), bottom + dp(16))
        panel.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(panel, LayoutParams(MATCH_PARENT, tall.toInt(), Gravity.BOTTOM))
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var from = 1f
    private var pulled = false
    private var speed: VelocityTracker? = null

    /** It can be pulled down by its top, or anywhere while its content is not scrolled. */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x
            downY = e.y
            pulled = false
            speed?.recycle()
            speed = VelocityTracker.obtain()
        }
        speed?.addMovement(e)
        val down = e.y - downY
        if (e.actionMasked == MotionEvent.ACTION_MOVE && down > slop && down > 1.5f * abs(e.x - downX) && downY > panel.top &&
            (downY < panel.top + body.top || !body.canScrollVertically(-1))
        ) {
            pulled = true
            downY = e.y
            from = at
        }
        return pulled
    }

    @SuppressLint("ClickableViewAccessibility") // tapping outside is still a click
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!pulled) return super.onTouchEvent(e)
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> follow((from - (e.y - downY) / tall).coerceAtMost(1f))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pulled = false
                val fast = speed?.run { computeCurrentVelocity(1000); yVelocity } ?: 0f
                // Thrown down, or left more than a third of the way down.
                if (e.actionMasked == MotionEvent.ACTION_UP && (fast > dp(700) || (at < 0.67f && fast > -dp(300)))) dismiss(speed = -fast / tall) else settle(-fast / tall)
            }
        }
        return true
    }

    override fun place(at: Float) {
        background?.alpha = (at.coerceIn(0f, 1f) * 89).toInt()
        // Keeps covering the bottom edge while it bounces.
        panel.translationY = (1 - at).coerceAtLeast(0f) * tall
    }
}

/** Shows a view without letting it be touched; taps go to this frame. */
@SuppressLint("ViewConstructor")
class Preview(context: Context) : FrameLayout(context) {
    override fun onInterceptTouchEvent(ev: MotionEvent) = true
}
