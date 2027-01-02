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
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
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
import android.widget.ScrollView
import kotlin.concurrent.thread
import kotlin.math.abs

/** The colours of a menu: light glass in front of a light home screen, dark glass everywhere else. [dim] is how much darker everything behind it gets. */
class Glass private constructor(val pane: Int, val edge: Int, val ink: Int, val soft: Int, val faint: Int, val line: Int, val well: Int, val red: Int, val dim: Int) {
    companion object {
        val LIGHT = Glass(0xF5FFFFFF.toInt(), 0x1A000000, 0xFF1C1C1E.toInt(), 0xD91C1C1E.toInt(), 0xFF6C6C70.toInt(), 0x1F3C3C43, 0x14000000, 0xFFD70015.toInt(), 36)
        val DARK = Glass(0xF02C2C2E.toInt(), 0x24FFFFFF, Color.WHITE, 0xD9FFFFFF.toInt(), Dark.FAINT, Dark.LINE, Dark.PANEL, Dark.RED, 64)
    }
}

/** Something to choose. Where there is only room for a word, [short] says it. The menu goes, unless it only takes one step [back]. */
class Choice(val text: String, val icon: Int, val short: String = text, val danger: Boolean = false, val back: Boolean = false, val action: () -> Unit)

/** A menu that unfolds from the thing that was held, which stays visible above the blur. The first of its [panes] comes next to the finger. */
@SuppressLint("ViewConstructor")
class PopMenu(context: Context, private val anchor: RectF, picture: Bitmap?, private val safe: Rect, private val dim: Int, private val panes: List<View>) : Overlay(context, 0.78f) {
    private val held = ImageView(context)
    private val far = dp(14)
    private val near = dp(8)

    /** Which side of the thing it is on. Once there it stays, whatever becomes of its panes. */
    private var below: Boolean? = null

    /** The chat that is looked into, and how far it has taken the place of the panes. */
    private var peek: Peek? = null
    private val turn = Spring(0f, 0.36f, 0.9f) { arrange() }

    /** The finger that asked for it has done its part. */
    private var done = false

    /** More was said while it is open. */
    private val news: () -> Unit = {
        peek?.fill()
        for (p in panes) (p as? Inbox)?.refresh()
    }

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
        // Fewer messages are in view if there isn't room for everything.
        while (tall > maxOf(under, over) && panes.any { it is Inbox && it.fewer() }) super.onMeasure(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val down = below ?: (tall <= under || under >= over).also { below = it }
        val edge = dp(16).toFloat()
        fun top(high: Int) = if (down) minOf(anchor.bottom + far, height - safe.bottom - far - high * 1f) else maxOf(anchor.top - far - high, safe.top + far * 1f)
        /** All of it grows out of the same spot. */
        fun put(p: View, x: Float, y: Float) {
            p.x = x.coerceIn(edge, maxOf(edge, width - edge - p.width))
            p.y = y
            p.pivotX = (anchor.centerX() - p.x).coerceIn(0f, p.width * 1f)
            p.pivotY = (if (down) anchor.bottom else anchor.top) - y
        }
        var y = top(tall)
        for (p in if (down) shown else shown.reversed()) {
            put(p, if (anchor.centerX() < width / 2f) anchor.left else anchor.right - p.width, y)
            y += p.height + near
        }
        peek?.let {
            put(it, (width - it.width) / 2f, top(it.height))
            it.placed()
        }
        arrange()
    }

    override fun place(at: Float) = arrange()

    private fun arrange() {
        val away = turn.value.coerceIn(0f, 1f)
        fun grow(v: View, t: Float) {
            v.scaleX = 0.35f + 0.65f * t
            v.scaleY = v.scaleX
            v.alpha = (t * 1.7f).coerceIn(0f, 1f)
        }
        background?.alpha = (at.coerceIn(0f, 1f) * dim).toInt()
        panes.forEachIndexed { i, p ->
            // One after the other.
            val late = 0.13f * i
            grow(p, if (at < 1) ((at - late) / (1 - late)).coerceAtLeast(0f) else at)
            p.alpha *= (1 - 3 * away).coerceAtLeast(0f)
        }
        for (p in shown) p.visibility = if (away == 1f) INVISIBLE else VISIBLE
        peek?.let {
            grow(it, at)
            it.grow(away)
        }
        // Wide things have less room to grow.
        held.scaleX = 1 + minOf(0.1f, dp(14) / anchor.width()) * at
        held.scaleY = held.scaleX
        held.alpha = 1 - away
    }

    /** Shows [p] in place of everything else, until it is sent [back]. */
    fun look(p: Peek) {
        peek?.let { if (it.leaving) removeView(it) else return }
        turn.snapTo(0f)
        peek = p
        done = true
        addView(p, LayoutParams(p.wide, WRAP_CONTENT))
        turn.animateTo(1f)
    }

    override fun back() {
        val p = peek?.takeIf { !it.leaving } ?: return super.back()
        p.leaving = true
        turn.animateTo(0f) {
            removeView(p)
            if (peek === p) peek = null
        }
    }

    /** Beside a chat there is nothing to touch, for all the rest is out of sight. */
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) done = false
        val p = peek?.takeIf { !it.leaving } ?: return false
        return done || e.x < p.x || e.x > p.x + p.width || e.y < p.y || e.y > p.y + p.height
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Badges.changed = news
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (Badges.changed === news) Badges.changed = {}
        turn.stop()
    }
}

/** Makes the panes of a menu. */
class Panes(val home: HomeActivity, val glass: Glass) {
    private fun dp(v: Int) = home.dp(v)

    /** A sheet of glass. Touching it beside what it holds does nothing. */
    fun pane(build: LinearLayout.() -> Unit) = LinearLayout(home).apply { glaze(glass); build() }

    private fun LinearLayout.add(v: View, w: Int, h: Int, weight: Float = 0f, left: Int = 0, top: Int = 0) =
        addView(v, LinearLayout.LayoutParams(w, h, weight).also { it.leftMargin = dp(left); it.topMargin = dp(top) })

    private fun View.choose(name: String, back: Boolean = false, action: () -> Unit) {
        contentDescription = name
        rippled(glass)
        setOnClickListener {
            home.showing?.run { if (back) back() else dismiss() }
            action()
        }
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
                choose(c.text, c.back, c.action)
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
            choose(c.text, c.back, c.action)
        }, 0, dp(70), 1f)
    }

    /** What [app] itself offers, which for a messenger is people to write to. Holding one looks into their chat, and so does a tap while they wait for an answer. */
    fun quick(offers: List<Quick>, app: App, inbox: Inbox?) = pane {
        setPadding(dp(4), 0, dp(4), 0)
        for (q in offers) add(LinearLayout(home).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(3), dp(14), dp(3), dp(12))
            val face = Portrait(home, glass, q.name, q.picture)
            add(face, dp(52), dp(52))
            add(home.words(q.name, 11f, glass.ink).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }, MATCH_PARENT, WRAP_CONTENT, top = 7)
            val pkg = app.component.packageName
            val chat = Chats.with(pkg, q.id, q.name)?.key ?: Chats.key(pkg, q.id)
            contentDescription = q.name
            rippled(glass)
            setOnClickListener {
                if (inbox?.look(chat, this, face) != true) {
                    home.door.open(q, face)
                    home.showing?.dismiss()
                }
            }
            if (q.person || Chats[chat] != null) setOnLongClickListener {
                if (inbox?.look(chat, this, face) != true) look(q.name, "Nothing new", app, this, face, null, { home.door.open(q, it) }) { Chats[chat] }
                true
            }
        }, 0, WRAP_CONTENT, 1f)
    }

    /** What is waiting to be read. With [mixed] it comes from several apps, and says from which. */
    fun inbox(messages: List<Message>, mixed: Boolean) = Inbox(this, messages, mixed)

    /** Looks into the [chat] of [name] without opening it, in place of the menu. It grows out of [from], which shows [face]. */
    fun look(name: String, caption: String, app: App?, from: View, face: Portrait, clear: (() -> Unit)?, open: (View) -> Unit, chat: () -> Chat?) {
        val menu = home.showing as? PopMenu ?: return
        val note = app?.let { if (Badges.allowed(home)) "From your notifications. The rest is in ${it.label}" else "Allow notifications in Settings to see new messages here" }
        lateinit var peek: Peek
        val tools = tools(listOfNotNull(
            clear?.let { Choice("Clear", R.drawable.ic_clear, back = true, action = it) },
            Choice("Open", R.drawable.ic_message) { open(peek) },
        ))
        peek = Peek(home, glass, name, caption, note, from, face, tools, chat)
        menu.look(peek)
    }
}

/** Makes it a sheet of glass, which keeps touches from what is behind it. */
fun View.glaze(glass: Glass) {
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
class Portrait(private val home: HomeActivity, private val glass: Glass, private val name: String, private val picture: () -> Bitmap?) : FrameLayout(home) {
    private val letter = home.words(name.trim().run { if (isEmpty()) "" else take(Character.charCount(codePointAt(0))) }.uppercase(), 20f, glass.faint, Face.medium).apply {
        gravity = Gravity.CENTER
        background = rounded(glass.well, 100 * unit)
    }
    private var found: Bitmap? = null

    init {
        addView(letter)
    }

    /** The same once more, without waiting if the picture is known by now. */
    fun again() = Portrait(home, glass, name, picture).also { copy ->
        found?.let { copy.show(it); copy.letter.visibility = INVISIBLE }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (found == null) thread {
            val b = try { picture() } catch (_: Exception) { null } ?: return@thread
            post { show(b).run { alpha = 0f; animate().alpha(1f).setDuration(120).withEndAction { letter.visibility = INVISIBLE }.start() } }
        }
    }

    private fun show(b: Bitmap) = ImageView(context).apply {
        found = b
        setImageBitmap(b)
        colorFilter = home.blocks.filter
        this@Portrait.addView(this)
    }
}

/** What waiting notifications say, the newest first. A tap looks into a chat, or goes where anything else leads. A swipe to the side takes one off the phone's list. */
@SuppressLint("ViewConstructor")
class Inbox(private val panes: Panes, messages: List<Message>, private val mixed: Boolean) : ScrollView(panes.home) {
    private val home = panes.home
    private val glass = panes.glass
    private val apps = messages.map { it.app }.distinct()
    private var most = 3
    private val list = LinearLayout(home).apply {
        orientation = LinearLayout.VERTICAL
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = InsetDrawable(GradientDrawable().apply { setColor(glass.line); setSize(0, maxOf(1, dp(1) / 2)) }, dp(68), 0, 0, 0)
    }

    init {
        glaze(glass)
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(24))
        // Some apps post every line of a chat by itself.
        for (m in messages.groupBy { it.topic }.values) list.addView(Row(m), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(list)
    }

    private val rows get() = (0 until list.childCount).map { list.getChildAt(it) as Row }

    /** Shows what the same chats say by now. */
    fun refresh() {
        val now = Badges.messages(apps).groupBy { it.topic }
        for (row in rows) now[row.m.topic]?.let { row.all = it }
    }

    /** Leaves one more to be scrolled to. False if only one can be seen as it is. */
    fun fewer(): Boolean {
        if (minOf(most, list.childCount) < 2) return false
        most = minOf(most, list.childCount) - 1
        requestLayout()
        return true
    }

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        // Half of the next one shows that there are more.
        if (list.childCount > most) setMeasuredDimension(measuredWidth, (0 until most).sumOf { list.getChildAt(it).measuredHeight } + list.getChildAt(most).measuredHeight / 2)
    }

    /** Looks into [chat] if it is one of these. */
    fun look(chat: String, from: View, face: Portrait): Boolean {
        val row = rows.firstOrNull { it.m.topic == chat } ?: return false
        row.look(from, face)
        return true
    }

    /** Takes [row] out, and what is below it moves up. */
    private fun clear(row: Row, after: Long = 0) {
        for (m in row.all) Badges.clear(m.key)
        ValueAnimator.ofInt(row.height, 0).apply {
            startDelay = after
            duration = 200
            addUpdateListener { row.layoutParams = row.layoutParams.apply { height = it.animatedValue as Int } }
            start()
        }
        postDelayed({
            list.removeView(row)
            if (list.childCount == 0) visibility = GONE
        }, after + 200)
    }

    /** One chat, or one thing an app tells. */
    private inner class Row(all: List<Message>) : LinearLayout(home) {
        var all = all
            set(v) {
                field = v
                tell()
            }
        val m get() = all[0]
        private val title = home.words("", 15f, glass.ink, Face.medium).oneLine()
        private val ago = home.words("", 12f, glass.faint)
        private val words = home.words("", 14f, glass.soft).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        private val app = home.apps.all.firstOrNull { it.component.packageName == m.app }
        private val sign = app?.let { home.icon(it) }
        private val face = Portrait(home, glass, m.title) {
            val face = m.face(context)?.let { home.apps.round(it) }
            if (face != null && mixed && sign != null) Canvas(face).run { drawBitmap(sign, null, Rect(width * 5 / 9, height * 5 / 9, width, height), Paint(Paint.FILTER_BITMAP_FLAG)) }
            face ?: sign
        }
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var swiped = false
        private var speed: VelocityTracker? = null

        init {
            setPadding(dp(16), dp(11), dp(16), dp(12))
            rippled(glass)
            addView(face, LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(ago, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.leftMargin = dp(8) })
                })
                addView(words, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(1) })
            }, LayoutParams(0, WRAP_CONTENT, 1f).also { it.leftMargin = dp(12) })
            tell()
            // Opening a chat tells the other side that it was read, which can't be taken back. So that takes another tap.
            setOnClickListener {
                if (m.personal) look() else {
                    open(this)
                    home.showing?.dismiss()
                }
            }
            setOnLongClickListener { look(); true }
        }

        private fun tell() {
            title.text = m.title
            ago.text = m.ago()
            words.text = m.text
            contentDescription = "${m.title}: ${m.text}"
        }

        fun look(from: View = this, face: Portrait = this.face) {
            val alone = Chat(m.chat, m.app, m.title, m.lines)
            panes.look(m.title, if (m.personal) "Not marked as read" else app?.label.orEmpty(), app.takeIf { m.personal }, from, face, { clear(this, after = 250) }, ::open) { Chats[m.chat] ?: alone }
        }

        private fun open(from: View) {
            home.keyboard.hide()
            if (m.open(from)) app?.let { home.store.opened(it.id) } else app?.let { home.launch(it, from) }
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
                parent.requestDisallowInterceptTouchEvent(true)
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
