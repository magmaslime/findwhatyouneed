package com.magmaslime.promptlauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.concurrent.thread
import kotlin.math.abs

/** The colours of a menu: light glass in front of a light home screen, dark glass everywhere else. [dim] is how much darker everything behind it gets. */
class Glass private constructor(val pane: Int, val edge: Int, val ink: Int, val soft: Int, val faint: Int, val line: Int, val well: Int, val red: Int, val dim: Int) {
    companion object {
        val LIGHT = Glass(0xF5FFFFFF.toInt(), 0x1A000000, 0xFF1C1C1E.toInt(), 0xD91C1C1E.toInt(), 0xFF6C6C70.toInt(), 0x1F3C3C43, 0x14000000, 0xFFD70015.toInt(), 36)
        val DARK = Glass(0xF02C2C2E.toInt(), 0x24FFFFFF, Color.WHITE, 0xD9FFFFFF.toInt(), Dark.FAINT, Dark.LINE, Dark.PANEL, Dark.RED, 64)
    }
}

/** Something to choose. Where there is only room for a word, [short] says it. */
class Choice(val text: String, val icon: Int, val short: String = text, val danger: Boolean = false, val action: () -> Unit)

/** A menu that unfolds from the thing that was held, which stays visible above the blur. The first of its [panes] comes next to the finger. */
@SuppressLint("ViewConstructor")
class PopMenu(context: Context, private val anchor: RectF, picture: Bitmap?, private val safe: Rect, private val dim: Int, private val panes: List<View>) : Overlay(context, 0.78f) {
    private val held = ImageView(context)
    private val far = dp(14)
    private val near = dp(8)

    /** Which side of the thing it is on. Once there it stays, whatever becomes of its panes. */
    private var below: Boolean? = null

    init {
        setBackgroundColor(Color.BLACK)
        clipChildren = false
        if (picture != null) {
            held.setImageBitmap(picture)
            addView(held, LayoutParams(anchor.width().toInt(), anchor.height().toInt()))
            held.x = anchor.left
            held.y = anchor.top
        }
        for (p in panes) addView(p, LayoutParams(dp(312), WRAP_CONTENT))
    }

    private val shown get() = panes.filter { it.visibility != GONE }
    private val tall get() = shown.sumOf { it.measuredHeight } + near * (shown.size - 1)
    private val under get() = measuredHeight - safe.bottom - anchor.bottom - 2 * far
    private val over get() = anchor.top - safe.top - 2 * far

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        // Older messages go if there isn't room for everything.
        while (tall > maxOf(under, over) && panes.any { it is Inbox && it.fewer() }) super.onMeasure(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val down = below ?: (tall <= under || under >= over).also { below = it }
        var y = if (down) minOf(anchor.bottom + far, height - safe.bottom - far - tall * 1f) else maxOf(anchor.top - far - tall, safe.top + far * 1f)
        for (p in if (down) shown else shown.reversed()) {
            val edge = dp(16).toFloat()
            p.x = (if (anchor.centerX() < width / 2f) anchor.left else anchor.right - p.width).coerceIn(edge, maxOf(edge, width - edge - p.width))
            p.y = y
            // All of them grow out of the same spot.
            p.pivotX = (anchor.centerX() - p.x).coerceIn(0f, p.width * 1f)
            p.pivotY = (if (down) anchor.bottom else anchor.top) - y
            y += p.height + near
        }
    }

    override fun place(at: Float) {
        background?.alpha = (at.coerceIn(0f, 1f) * dim).toInt()
        panes.forEachIndexed { i, p ->
            // One after the other.
            val late = 0.13f * i
            val t = if (at < 1) ((at - late) / (1 - late)).coerceAtLeast(0f) else at
            p.scaleX = 0.35f + 0.65f * t
            p.scaleY = p.scaleX
            p.alpha = (t * 1.7f).coerceIn(0f, 1f)
        }
        // Wide things have less room to grow.
        held.scaleX = 1 + minOf(0.1f, dp(14) / anchor.width()) * at
        held.scaleY = held.scaleX
    }
}

/** Makes the panes of a menu. */
class Panes(private val home: HomeActivity, val glass: Glass) {
    private fun dp(v: Int) = home.dp(v)

    /** A sheet of glass. Touching it beside what it holds does nothing. */
    fun pane(build: LinearLayout.() -> Unit) = LinearLayout(home).apply { glaze(glass); build() }

    private fun LinearLayout.add(v: View, w: Int, h: Int, weight: Float = 0f, left: Int = 0, top: Int = 0) =
        addView(v, LinearLayout.LayoutParams(w, h, weight).also { it.leftMargin = dp(left); it.topMargin = dp(top) })

    private fun View.choose(name: String, action: () -> Unit) {
        contentDescription = name
        rippled(glass)
        setOnClickListener { home.showing?.dismiss(); action() }
    }

    private fun ink(c: Choice) = if (c.danger) glass.red else glass.ink
    private fun symbol(c: Choice) = ImageView(home).apply { setImageResource(c.icon); setColorFilter(ink(c)) }

    /** Choices below each other, for what takes some words to say. */
    fun rows(choices: List<Choice>) = pane {
        orientation = LinearLayout.VERTICAL
        choices.forEachIndexed { i, c ->
            if (i > 0) add(View(home).apply { setBackgroundColor(glass.line) }, MATCH_PARENT, maxOf(1, dp(1) / 2), left = 56)
            add(LinearLayout(home).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), 0, dp(18), 0)
                add(symbol(c), dp(22), dp(22))
                add(home.words(c.text, 16f, ink(c)).oneLine(), 0, WRAP_CONTENT, 1f, left = 16)
                choose(c.text, c.action)
            }, MATCH_PARENT, dp(50))
        }
    }

    /** Choices side by side, for what a symbol and a word can say. */
    fun tools(choices: List<Choice>) = pane {
        for (c in choices) add(LinearLayout(home).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            add(symbol(c), dp(23), dp(23))
            add(home.words(c.short, 11f, ink(c)).oneLine().apply { gravity = Gravity.CENTER }, MATCH_PARENT, WRAP_CONTENT, top = 6)
            choose(c.text, c.action)
        }, 0, dp(70), 1f)
    }

    /** What the app itself offers, which for a messenger is people to write to. */
    fun quick(offers: List<Quick>) = pane {
        setPadding(dp(4), 0, dp(4), 0)
        for (q in offers) add(LinearLayout(home).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(14), dp(3), dp(12))
            add(Portrait(home, glass, q.name, q.picture), dp(52), dp(52))
            add(home.words(q.name, 11f, glass.ink).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, MATCH_PARENT, WRAP_CONTENT, top = 7)
            choose(q.name, q.start)
        }, 0, WRAP_CONTENT, 1f)
    }

    /** What is waiting to be read. With [mixed] it comes from several apps, and says from which. */
    fun inbox(messages: List<Message>, mixed: Boolean, more: () -> Unit) = Inbox(home, glass, messages, mixed, more)
}

private fun LinearLayout.glaze(glass: Glass) {
    background = rounded(glass.pane, 26 * unit).apply { setStroke(maxOf(1, dp(1) / 2), glass.edge) }
    clipToOutline = true
    elevation = 14 * unit
    isClickable = true
}

/** Answers a touch in a shade that can be seen on [glass]. */
private fun View.rippled(glass: Glass) {
    background = RippleDrawable(ColorStateList.valueOf(glass.well), null, ColorDrawable(Color.WHITE))
}

/** A round picture of someone or something. Until it is there, or if there is none, the first letter of the name stands in for it. */
@SuppressLint("ViewConstructor")
private class Portrait(home: HomeActivity, glass: Glass, name: String, picture: () -> Bitmap?) : FrameLayout(home) {
    init {
        val letter = home.words(name.trim().take(1).uppercase(), 20f, glass.faint, Face.medium).apply {
            gravity = Gravity.CENTER
            background = rounded(glass.well, 100 * unit)
        }
        addView(letter)
        thread {
            val found = try { picture() } catch (_: Exception) { null } ?: return@thread
            post {
                addView(ImageView(context).apply {
                    setImageBitmap(found)
                    colorFilter = home.blocks.filter
                    alpha = 0f
                    animate().alpha(1f).setDuration(120).withEndAction { letter.visibility = INVISIBLE }.start()
                })
            }
        }
    }
}

/** What waiting notifications say, the newest first. A tap goes there, and a swipe to the side takes one off the phone's list. */
@SuppressLint("ViewConstructor")
class Inbox(private val home: HomeActivity, private val glass: Glass, messages: List<Message>, private val mixed: Boolean, private val more: () -> Unit) : LinearLayout(home) {
    private val left = messages.toMutableList()
    private var most = 3

    init {
        orientation = VERTICAL
        glaze(glass)
        fill()
    }

    /** Shows one less. False if it already shows only one. */
    fun fewer(): Boolean {
        if (minOf(most, left.size) < 2) return false
        most = minOf(most, left.size) - 1
        fill()
        return true
    }

    private fun fill() {
        removeAllViews()
        if (left.isEmpty()) return setVisibility(GONE)
        left.take(most).forEachIndexed { i, m ->
            if (i > 0) line()
            addView(Row(m), LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        if (left.size <= most) return
        line()
        addView(home.words("${left.size - most} more", 13f, glass.faint, Face.medium).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(68), 0, dp(16), 0)
            rippled(glass)
            setOnClickListener { home.showing?.dismiss(); more() }
        }, LayoutParams(MATCH_PARENT, dp(40)))
    }

    private fun line() = addView(View(context).apply { setBackgroundColor(glass.line) }, LayoutParams(MATCH_PARENT, maxOf(1, dp(1) / 2)).also { it.leftMargin = dp(68) })

    /** Takes [row] out, and what is below it moves up. */
    private fun clear(row: Row) {
        Badges.clear(row.m.key)
        val high = row.height
        ValueAnimator.ofInt(high, 0).apply {
            duration = 200
            addUpdateListener { row.layoutParams = row.layoutParams.apply { height = it.animatedValue as Int } }
            start()
        }
        postDelayed({ left -= row.m; fill() }, 200)
    }

    private inner class Row(val m: Message) : LinearLayout(home) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var swiped = false
        private var speed: VelocityTracker? = null

        init {
            setPadding(dp(16), dp(11), dp(16), dp(12))
            rippled(glass)
            contentDescription = "${m.title}: ${m.text}"
            val app = home.apps.all.firstOrNull { it.component.packageName == m.app }
            val sign = app?.let { home.icon(it) }
            addView(Portrait(home, glass, m.title) {
                val face = m.face(context)?.let { home.apps.round(it) }
                if (face != null && mixed && sign != null) Canvas(face).run { drawBitmap(sign, null, Rect(width * 5 / 9, height * 5 / 9, width, height), Paint(Paint.FILTER_BITMAP_FLAG)) }
                face ?: sign
            }, LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(home.words(m.title, 15f, glass.ink, Face.medium).oneLine(), LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(home.words(m.ago(), 12f, glass.faint), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.leftMargin = dp(8) })
                })
                addView(home.words(m.text, 14f, glass.soft).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(1) })
            }, LayoutParams(0, WRAP_CONTENT, 1f).also { it.leftMargin = dp(12) })
            setOnClickListener {
                home.keyboard.hide()
                if (m.open(this)) app?.let { home.store.opened(it.id) } else app?.let { home.launch(it, this) }
                home.showing?.dismiss()
            }
        }

        @SuppressLint("ClickableViewAccessibility") // what isn't a swipe is still a click
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = e.rawX
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                // It may still be on its way back from the last time.
                animate().cancel()
                downX = x - translationX
                swiped = false
                speed?.recycle()
                speed = VelocityTracker.obtain()
            }
            // Where it is on the screen counts, for the row itself moves.
            MotionEvent.obtain(e).let { it.setLocation(x, e.rawY); speed?.addMovement(it); it.recycle() }
            val up = e.actionMasked == MotionEvent.ACTION_UP
            // Of a very quick swipe, where it ended may be all that came.
            if ((up || e.actionMasked == MotionEvent.ACTION_MOVE) && (swiped || abs(x - downX) > slop)) {
                if (!swiped) MotionEvent.obtain(e).let { it.action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(it); it.recycle() }
                swiped = true
                translationX = x - downX
                alpha = 1 - 0.7f * (abs(translationX) / width).coerceAtMost(1f)
            }
            if (!swiped) return super.onTouchEvent(e)
            if (up || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                val fast = speed?.run { computeCurrentVelocity(1000); xVelocity } ?: 0f
                val away = up && (abs(translationX) > width * 0.4f || abs(fast) > dp(600) && fast * translationX > 0)
                if (away) animate().translationX(if (translationX > 0) width * 1f else -width * 1f).alpha(0f).setDuration(140).withEndAction { clear(this) }.start()
                else animate().translationX(0f).alpha(1f).setDuration(200).start()
            }
            return true
        }
    }
}
