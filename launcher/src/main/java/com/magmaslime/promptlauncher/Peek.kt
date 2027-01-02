package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * A look into one chat without opening it, so nobody is told that it was read. It grows out of [from], which shows [face].
 * [chat] gives what is known by now, [caption] says something about it, [note] what isn't in there, and [tools] what can be done.
 */
@SuppressLint("ViewConstructor")
class Peek(
    private val home: HomeActivity, private val glass: Glass, name: String, caption: String, private val note: String?,
    val from: View, private val face: Portrait, private val tools: View, private val chat: () -> Chat?,
) : LinearLayout(home) {
    private val own = face.again()
    private val head = LinearLayout(home)
    private val list = LinearLayout(home)
    private val body = Lines()
    private val line = View(home)
    private val card = LinearLayout(home)
    private var shown: Chat? = null
    val wide = minOf(resources.displayMetrics.widthPixels - dp(32), dp(440))

    /** The part of the card that can be seen, and where on the screen that and the picture start out. */
    private val window = Rect()
    private val start = RectF()
    private val startFace = RectF()

    /** On its way out it no longer catches touches. */
    var leaving = false

    init {
        orientation = VERTICAL
        clipChildren = false
        // In front of the panes, which float as well.
        translationZ = 16 * unit
        card.orientation = VERTICAL
        card.glaze(glass)
        card.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(window, 26 * unit)
        }
        // The same places as in a row of the menu, which turns into this. On its way up it covers what was said.
        head.background = ColorDrawable(glass.pane or Color.BLACK)
        for (v in listOf(head, line)) {
            v.outlineProvider = null
            v.translationZ = 1f
        }
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(16), dp(11), dp(16), dp(11))
        head.addView(own, LayoutParams(dp(40), dp(40)))
        head.addView(LinearLayout(home).apply {
            orientation = VERTICAL
            addView(home.words(name, 15f, glass.ink, Face.medium).oneLine())
            addView(home.words(caption, 12f, glass.faint).oneLine(), LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also { it.topMargin = dp(1) })
        }, LayoutParams(0, WRAP_CONTENT, 1f).also { it.leftMargin = dp(12) })
        card.addView(head)
        card.addView(line.apply { setBackgroundColor(glass.line) }, LayoutParams(MATCH_PARENT, maxOf(1, dp(1) / 2)))
        list.orientation = VERTICAL
        list.setPadding(dp(12), dp(10), dp(12), dp(14))
        body.addView(list)
        card.addView(body, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(tools, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(8) })
        fill()
    }

    override fun dispatchTouchEvent(e: MotionEvent) = !leaving && super.dispatchTouchEvent(e)

    /** It has its place, and takes note of where it grows from and goes back to. */
    fun placed() {
        if (!from.isAttachedToWindow) return
        startFace.set(face.inWindow())
        start.set(from.inWindow())
        start.top = startFace.top - own.top
        start.bottom = minOf(start.bottom, start.top + card.height)
    }

    /** 0 is where it comes from, and 1 all of it. */
    fun grow(t: Float) {
        val k = t.coerceIn(0f, 1f)
        fun mix(from: Float, to: Float) = from + (to - from) * k
        val left = mix(start.left - x, 0f)
        val top = mix(start.top - y, 0f)
        val right = mix(start.right - x, card.width * 1f)
        val bottom = mix(start.bottom - y, card.height * 1f)
        // The card goes along, for nothing of it can be seen beside itself.
        card.translationX = minOf(left, 0f) + maxOf(right - card.width, 0f)
        card.translationY = minOf(top, 0f) + maxOf(bottom - card.height, 0f)
        window.set((left - card.translationX).roundToInt(), (top - card.translationY).roundToInt(), (right - card.translationX).roundToInt(), (bottom - card.translationY).roundToInt())
        card.invalidateOutline()
        card.alpha = (k * 16).coerceAtMost(1f)
        // The picture and the name glide over from where they were touched.
        head.translationX = mix(startFace.left - x - own.left, 0f) - card.translationX
        head.translationY = mix(startFace.top - y - own.top, 0f) - card.translationY
        head.background.alpha = ((1 - k) * 1275).toInt().coerceAtMost(255)
        line.translationY = head.translationY
        own.pivotX = 0f
        own.pivotY = 0f
        own.scaleX = mix(startFace.width() / maxOf(1, own.width), 1f)
        own.scaleY = own.scaleX
        body.alpha = ((k - 0.1f) * 2.5f).coerceIn(0f, 1f)
        line.alpha = body.alpha
        tools.alpha = ((k - 0.4f) * 2).coerceIn(0f, 1f)
        tools.translationY = bottom - card.height
    }

    // ---- what was said

    /** Shows what is known by now. */
    fun fill() {
        val now = chat()
        if (now === shown && list.childCount > 0) return
        shown = now
        list.removeAllViews()
        if (note != null) list.addView(small(note).apply { setPadding(dp(20), dp(4), dp(20), dp(4)) })
        val lines = now?.lines.orEmpty()
        lines.forEachIndexed { i, l ->
            val before = lines.getOrNull(i - 1)
            val after = lines.getOrNull(i + 1)
            val first = !together(before, l)
            if (before == null || apart(before, l)) list.addView(small(home.moment(l.time)).apply { setPadding(0, dp(10), 0, dp(2)) })
            if (first && now!!.group && !l.who.isNullOrEmpty()) list.addView(home.words(l.who, 11f, glass.faint).oneLine().apply { setPadding(dp(13), dp(8), dp(13), 0) })
            bubble(l, first, last = !together(l, after))
        }
    }

    private fun small(words: String) = home.words(words, 11f, glass.faint).apply { gravity = Gravity.CENTER }

    /** Some time went by between them. */
    private fun apart(a: Line, b: Line) = b.time - a.time > 3_600_000 || day(a.time) != day(b.time)

    /** One goes on from the other. */
    private fun together(a: Line?, b: Line?) = a != null && b != null && a.who == b.who && !apart(a, b)

    private fun bubble(l: Line, first: Boolean, last: Boolean) {
        val mine = l.who == null
        val place = LayoutParams(WRAP_CONTENT, WRAP_CONTENT).also {
            it.gravity = if (mine) Gravity.END else Gravity.START
            it.topMargin = dp(if (first) 6 else 2)
        }
        val large = l.text.onlyEmoji()
        val words = Snug(home).apply {
            text = l.text
            textSize = if (large) 34f else 15f
            typeface = Face.regular
            setTextColor(if (mine) Color.WHITE else glass.ink)
            maxWidth = (wide - dp(24)) * 3 / 4
            if (large) setPadding(dp(4), 0, dp(4), 0) else {
                setPadding(dp(13), dp(8), dp(13), dp(9))
                background = GradientDrawable().apply {
                    setColor(if (!mine) glass.well else if (home.blocks.filter != null) GREY else Dark.BLUE)
                    // The corner that points to whoever said it.
                    val r = 18 * unit
                    val tip = if (last) 5 * unit else r
                    cornerRadii = floatArrayOf(r, r, r, r, if (mine) tip else r, if (mine) tip else r, if (mine) r else tip, if (mine) r else tip)
                }
            }
        }
        list.addView(words, place)
        val uri = l.picture ?: return
        thread {
            val found = Fit.load(home, uri) { w, h -> maxOf(w, h) / 900 } ?: return@thread
            post {
                val at = list.indexOfChild(words)
                if (at < 0) return@post
                list.removeViewAt(at)
                list.addView(ImageView(home).apply {
                    setImageBitmap(found)
                    contentDescription = l.text
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    colorFilter = home.blocks.filter
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, 18 * unit)
                    }
                    clipToOutline = true
                }, at, place.apply {
                    // As large as there is room for, but never a strip.
                    width = dp(if (found.width >= found.height) 232 else 168)
                    height = (width * (found.height / found.width.toFloat()).coerceIn(0.5f, 1.6f)).toInt()
                })
            }
        }
    }

    /** Begins at the newest line, and stays there for as long as nobody scrolls away. */
    private inner class Lines : ScrollView(home) {
        private val most = (resources.displayMetrics.heightPixels * 0.52f).toInt()

        init {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(20))
        }

        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val end = !canScrollVertically(1)
            super.onLayout(changed, l, t, r, b)
            if (end) scrollTo(0, list.height)
        }
    }

    /** No wider than its longest line. */
    private class Snug(context: Context) : TextView(context) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, h)
            val lines = layout ?: return
            if (lines.lineCount < 2) return
            val widest = (0 until lines.lineCount).maxOf { lines.getLineMax(it) }
            super.onMeasure(MeasureSpec.makeMeasureSpec(ceil(widest).toInt() + paddingLeft + paddingRight, MeasureSpec.EXACTLY), h)
        }
    }

    private companion object {
        /** What is blue elsewhere, on a screen without blue. */
        const val GREY = 0xFF6C6C70.toInt()

        fun at(time: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault())
        fun day(time: Long): LocalDate = at(time).toLocalDate()

        /** Such as "Today 14:02" or "Mon 9:00". */
        fun Context.moment(time: Long): String {
            val day = day(time)
            val name = when (ChronoUnit.DAYS.between(day, LocalDate.now())) {
                0L -> "Today"
                1L -> "Yesterday"
                in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()))
                else -> day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMd"), Locale.getDefault()))
            }
            return "$name ${timeOfDay(at(time))}"
        }

        /** One to three emoji and nothing else. They are shown large. */
        fun String.onlyEmoji() = codePointCount(0, length) in 1..3 && codePoints().allMatch {
            it > 0x2000 && Character.getType(it).toByte().let { t -> t == Character.OTHER_SYMBOL || t == Character.MODIFIER_SYMBOL || t == Character.FORMAT || t == Character.NON_SPACING_MARK }
        }
    }
}
