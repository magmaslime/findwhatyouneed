package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView

/** Letters along the bottom of the app pages: those on the page are lit, and a finger sliding along them jumps. */
@SuppressLint("ViewConstructor")
class Scrubber(context: Context, private val onLetter: (String) -> Unit, private val onEnd: () -> Unit) : View(context) {
    var letters: List<String> = emptyList()
        set(v) { field = v; invalidate() }

    /** The letters on the page in view. */
    var here: Set<String> = emptySet()
        set(v) { if (v != field) { field = v; invalidate() } }
    private val unit = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Face.medium
    }
    private var at = -1
    private val step get() = minOf(26 * unit, (width - 24 * unit) / maxOf(1f, letters.size.toFloat()))
    private val left0 get() = (width - step * letters.size) / 2

    override fun onDraw(canvas: Canvas) {
        letters.forEachIndexed { i, s ->
            val near = if (at < 0) 0f else (1 - kotlin.math.abs(i - at) / 3f).coerceAtLeast(0f)
            paint.textSize = (11.5f + 10 * near) * unit
            paint.color = if (i == at || (at < 0 && s in here)) Color.WHITE else 0x73FFFFFF
            // Letters near the finger rise out from under it.
            canvas.drawText(s, left0 + step * (i + 0.5f), height / 2f - 26 * unit * near * near - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        val now = if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) -1
        else ((e.x - left0) / step).toInt().coerceIn(0, letters.lastIndex)
        if (now != at) {
            at = now
            invalidate()
            if (now < 0) onEnd() else {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onLetter(letters[now])
            }
        }
        return true
    }

    companion object {
        /** The heading an app is found under. */
        fun letter(name: String): String {
            val c = name.trim().firstOrNull() ?: return "#"
            return when {
                c.uppercaseChar() in 'A'..'Z' -> c.uppercase()
                c.code < 0x250 -> "#"
                c in '\u3040'..'\u30FF' || c in '\u4E00'..'\u9FFF' -> "あ"
                else -> "•"
            }
        }
    }
}

/** Grouped rows in the style of a settings page. */
@SuppressLint("ViewConstructor")
class Rows(context: Context) : LinearLayout(context) {
    private var group: LinearLayout? = null

    init {
        orientation = VERTICAL
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun clear() {
        removeAllViews()
        group = null
    }

    private fun words(s: String, sp: Float, colour: Int) = TextView(context).apply {
        text = s
        textSize = sp
        setTextColor(colour)
    }

    fun section(title: String = "") {
        if (title.isNotEmpty()) addView(words(title, 13f, 0x99FFFFFF.toInt()).apply { setPadding(dp(16), dp(14), dp(16), dp(7)) })
        group = LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = dp(20).toFloat() }
            clipToOutline = true
        }.also { addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
    }

    private fun row(name: String, note: String?, end: List<View>, colour: Int = Color.WHITE, action: (() -> Unit)?) {
        val g = group!!
        if (g.childCount > 0) g.addView(View(context).apply { setBackgroundColor(0x1AFFFFFF) }, LayoutParams(MATCH_PARENT, 1).also { it.marginStart = dp(16) })
        g.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), dp(8), dp(14), dp(8))
            contentDescription = name
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(words(name, 16f, colour))
                if (note != null) addView(words(note, 12.5f, 0x99FFFFFF.toInt()))
            }, LayoutParams(0, WRAP_CONTENT, 1f).also { it.marginEnd = dp(10) })
            end.forEach { addView(it) }
            if (action != null) {
                val ripple = TypedValue()
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                setBackgroundResource(ripple.resourceId)
                setOnClickListener { action() }
            }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun link(name: String, value: String = "", note: String? = null, danger: Boolean = false, action: () -> Unit) =
        row(name, note, if (value.isEmpty()) emptyList() else listOf(words(value, 15f, 0x99FFFFFF.toInt())), if (danger) 0xFFFF453A.toInt() else Color.WHITE, action)

    fun toggle(name: String, on: Boolean, note: String? = null, action: () -> Unit) =
        row(name, note, listOf(Switch(context).apply { isChecked = on; isClickable = false; isFocusable = false }), action = action)

    /** Minus, value, plus. A null action greys its button out. */
    fun stepper(name: String, value: String, less: (() -> Unit)?, more: (() -> Unit)?) {
        fun button(s: String, what: String, act: (() -> Unit)?) = words(s, 20f, if (act == null) 0x40FFFFFF else Color.WHITE).apply {
            gravity = Gravity.CENTER
            contentDescription = "$what $name"
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(12).toFloat() }
            layoutParams = LayoutParams(dp(42), dp(34))
            if (act != null) setOnClickListener { act() }
        }
        val middle = words(value, 16f, Color.WHITE).apply { gravity = Gravity.CENTER; layoutParams = LayoutParams(dp(50), WRAP_CONTENT) }
        row(name, null, listOf(button("−", "Less", less), middle, button("+", "More", more)), action = null)
    }
}

/** Every app with a tick, in sections, for choosing several at once. */
@SuppressLint("ViewConstructor")
class TickList(
    context: Context, private val sections: List<Pair<String, List<App>>>, ticked: Set<String>,
    private val icon: (App) -> Bitmap, private val note: (App) -> String?, private val onChange: (Set<String>) -> Unit,
) : ListView(context) {
    var ticked = ticked
        private set
    private val lines: List<Any> = sections.filter { it.second.isNotEmpty() }.flatMap { (title, apps) -> listOf<Any>(title) + apps }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    init {
        divider = null
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        setSelector(android.R.color.transparent)
        adapter = object : BaseAdapter() {
            override fun getCount() = lines.size
            override fun getItem(i: Int) = lines[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(i: Int) = if (lines[i] is App) 1 else 0
            override fun isEnabled(i: Int) = lines[i] is App
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val line = lines[i]
                if (line !is App) return (old as? TextView ?: TextView(context).apply {
                    textSize = 13f
                    setTextColor(0x99FFFFFF.toInt())
                    setPadding(dp(10), dp(14), 0, dp(6))
                }).apply { text = line as String }
                val row = old as? Row ?: Row(context)
                row.show(line)
                return row
            }
        }
        setOnItemClickListener { _, _, i, _ ->
            val app = lines[i] as App
            this.ticked = if (app.id in this.ticked) this.ticked - app.id else this.ticked + app.id
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            (adapter as BaseAdapter).notifyDataSetChanged()
            onChange(this.ticked)
        }
    }

    private inner class Row(context: Context) : LinearLayout(context) {
        private val tick = ImageView(context)
        private val picture = ImageView(context)
        private val name = TextView(context)
        private val sub = TextView(context)

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            addView(tick, LayoutParams(dp(25), dp(25)))
            addView(picture, LayoutParams(dp(46), dp(46)).also { it.marginStart = dp(14); it.marginEnd = dp(14) })
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                name.textSize = 16.5f
                name.setTextColor(Color.WHITE)
                name.maxLines = 1
                name.ellipsize = TextUtils.TruncateAt.END
                sub.textSize = 13f
                sub.setTextColor(0x99FFFFFF.toInt())
                addView(name)
                addView(sub)
            }, LayoutParams(0, WRAP_CONTENT, 1f))
        }

        fun show(app: App) {
            val on = app.id in ticked
            contentDescription = app.label + if (on) ", on" else ", off"
            tick.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                if (on) setColor(0xFF0A84FF.toInt()) else setStroke(dp(2), 0x66FFFFFF)
            }
            tick.setPadding(dp(4), dp(4), dp(4), dp(4))
            tick.setImageResource(if (on) R.drawable.ic_tick else 0)
            picture.setImageBitmap(icon(app))
            name.text = app.label
            val n = note(app)
            sub.text = n
            sub.visibility = if (n == null) GONE else VISIBLE
        }
    }
}
