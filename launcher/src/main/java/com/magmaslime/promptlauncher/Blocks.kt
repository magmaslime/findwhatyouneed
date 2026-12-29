package com.magmaslime.promptlauncher

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.TimeInterpolator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

/** Turns layout items into views. */
class Blocks(private val context: Context, private val apps: Apps, private val theme: Theme, private val actions: Actions, private val editing: Boolean = false) {
    interface Actions {
        fun open(app: App, from: View)
        fun openFolder(item: Item, from: View)
        fun ask()
        fun drawer(search: Boolean)
        fun suggested(count: Int): List<App>
        fun widget(id: Int): View
        fun shortcut(item: Item)
        fun weather()
        val usage: Usage

        /** A tap on a widget that does something of its own. */
        fun touched(item: Item)
        fun control(what: String)
        fun player(pkg: String)
    }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val font: Typeface = when (theme.font) {
        "light" -> Face.light
        "condensed" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        "serif" -> Typeface.SERIF
        "mono" -> Typeface.MONOSPACE
        else -> Face.regular
    }

    private val filter = theme.tint?.let { tinted(Color.parseColor(it)) } ?: if (theme.grayscale) GREY else null
    private val rows = mutableListOf<() -> Unit>()

    /** Fills suggestion rows again. */
    fun refresh() = rows.forEach { it() }

    /** Always returns a view, so page children line up with page items. */
    fun build(item: Item): FrameLayout {
        val content: View = when (item.type) {
            "app" -> apps[item.app.orEmpty()]?.let { appView(it, item) } ?: View(context)
            "folder" -> folder(item)
            "suggestions" -> suggestions(item)
            "hero" -> Hero(context, Color.parseColor(item.color ?: theme.text)).apply {
                clock.tap { v -> CLOCKS.firstNotNullOfOrNull { apps[it] }?.let { actions.open(it, v) } }
                weather.tap { actions.weather() }
            }
            "music" -> MusicCard(context, editing) { actions.player(it) }
            "weather" -> WeatherTile(context).let { sized(it, "Weather", item).tap { actions.weather() } }
            "rings" -> tile(RingsTile(context), "Battery", item, emptyList())
            "stack" -> StackView(
                context, item.cards.map { build(Item(it, 0, 0, item.w, item.h)).apply { setPadding(0, 0, 0, 0) } }, (stacks["${item.cards}"] ?: 0).coerceIn(item.cards.indices), Color.parseColor(theme.text),
            ) { stacks["${item.cards}"] = it }
            "brief" -> sized(BriefCard(context), "Brief", item).tap { actions.touched(item) }
            "screentime" -> tile(ScreenTimeTile(context, actions.usage, { apps[it]?.label }) { id -> apps[id]?.let { apps.icon(it, theme.iconShape) } }, "Screen time", item, emptyList()).tap { actions.touched(item) }
            "breathe" -> tile(BreatheTile(context), "Breathe", item, emptyList())
            "countdown" -> tile(CountdownTile(context, item.text, item.format), "Countdown", item, emptyList()).tap { actions.touched(item) }
            "photo" -> PhotoTile(context, item.text).let { sized(it, "Photo", item) }.tap { actions.touched(item) }
            "controls" -> ControlsBar(context) { actions.control(it) }
            "widget" -> actions.widget(item.widget ?: 0)
            "shortcut" -> apps[item.app.orEmpty()]?.let { shortcut(it, item) } ?: View(context)
            "list" -> list(item)
            "clock" -> clock(item, "h:mm", "HH:mm", 96)
            "calendar" -> sized(CalendarTile(context, Color.parseColor(theme.accent)), "Calendar", item).tap { actions.touched(Item("calendar", 0, 0, 1, 1)) }
            "analog" -> tile(ClockTile(context), "Clock", item, CLOCKS)
            "date" -> clock(item, "EEEE d MMMM", "EEEE d MMMM", 28)
            "battery" -> Battery(context).also { style(it, item, 40) }
            "text" -> label(item, item.text.orEmpty(), 40)
            "ask" -> pill(item, item.text ?: "Ask Claude to change this", R.drawable.ic_ask, Color.parseColor(theme.accent)) { actions.ask() }
            "search" -> pill(item, item.text ?: "Search", R.drawable.ic_search, null) { actions.drawer(true) }
            "drawer" -> pill(item, item.text ?: "All apps", R.drawable.ic_apps, null) { actions.drawer(false) }
            else -> View(context)
        }
        return FrameLayout(context).apply {
            val gap = dp(if (item.type == "app") 0 else GAP)
            setPadding(gap, 0, gap, 0)
            clipChildren = false
            clipToPadding = false
            // Pills paint their own background.
            if (item.type !in PILLS) item.bg?.let { colour ->
                content.background = GradientDrawable().apply {
                    setColor(Color.parseColor(colour))
                    cornerRadius = dp(item.radius).toFloat()
                }
                content.clipToOutline = true
            }
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            tag = content.tag ?: content
        }
    }

    private fun <T : View> T.tap(action: (View) -> Unit): T = apply {
        setOnClickListener { action(it) }
        // Shrinks a little under the finger and springs back.
        stateListAnimator = StateListAnimator().apply {
            fun scale(to: Float, ms: Long, curve: TimeInterpolator) = ObjectAnimator.ofPropertyValuesHolder(
                this@tap, PropertyValuesHolder.ofFloat(View.SCALE_X, to), PropertyValuesHolder.ofFloat(View.SCALE_Y, to),
            ).apply { duration = ms; interpolator = curve }
            addState(intArrayOf(android.R.attr.state_pressed), scale(0.9f, 110, DecelerateInterpolator()))
            addState(intArrayOf(), scale(1f, 320, OvershootInterpolator(2.5f)))
        }
    }

    private fun gravity(item: Item) = Gravity.CENTER_VERTICAL or when (item.align) {
        "left" -> Gravity.START
        "right" -> Gravity.END
        else -> Gravity.CENTER_HORIZONTAL
    }

    /** Shared text look. Without an explicit size the text grows to fill its box, up to [largest] sp. */
    private fun style(v: TextView, item: Item, largest: Int) {
        v.typeface = font
        v.gravity = gravity(item)
        v.setTextColor(Color.parseColor(item.color ?: theme.text))
        shadow(v, item)
        v.setPadding(dp(10), dp(2), dp(10), dp(2))
        if (item.type != "text") v.maxLines = 1
        val size = item.size
        if (size != null) v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
        else v.setAutoSizeTextTypeUniformWithConfiguration(8, largest, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    /** Light text gets a soft shadow so it stays readable on a busy wallpaper. */
    private fun shadow(v: TextView, item: Item?) {
        val light = Color.luminance(Color.parseColor(item?.color ?: theme.text)) > 0.5f
        if (light && item?.bg == null) v.setShadowLayer(4 * density, 0f, density, 0x80000000.toInt())
    }

    private fun label(item: Item, words: String, largest: Int) = TextView(context).apply {
        text = words
        style(this, item, largest)
    }

    /** A slim rounded bar with a symbol, centred in its cell however tall that is. */
    private fun pill(item: Item, words: String, symbol: Int, tint: Int?, action: () -> Unit): View {
        val colour = Color.parseColor(item.color ?: theme.text)
        val bar = LinearLayout(context).apply {
            gravity = gravity(item)
            setPadding(dp(18), 0, dp(18), 0)
            contentDescription = words
            background = GradientDrawable().apply {
                setColor(item.bg?.let { Color.parseColor(it) } ?: 0x33FFFFFF)
                setStroke(maxOf(1, dp(1) / 2), 0x26FFFFFF)
                cornerRadius = dp(if (item.radius == 16) 26 else item.radius).toFloat()
            }
            addView(ImageView(context).apply {
                setImageResource(symbol)
                setColorFilter(tint ?: colour)
            }, LinearLayout.LayoutParams(dp(20), dp(20)).also { it.marginEnd = dp(10) })
            addView(TextView(context).apply {
                text = words
                typeface = font
                setTextColor(colour)
                alpha = 0.92f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, (item.size ?: 16).toFloat())
            })
            tap { action() }
        }
        return object : FrameLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                bar.layoutParams.height = minOf(dp(52), MeasureSpec.getSize(h))
                super.onMeasure(w, h)
            }
        }.apply {
            setPadding(dp(4), 0, dp(4), 0)
            tag = bar
            addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, dp(52), Gravity.CENTER_VERTICAL))
        }
    }

    private fun clock(item: Item, twelve: String, twentyFour: String, largest: Int) = TextClock(context).apply {
        format12Hour = item.format ?: twelve
        format24Hour = item.format ?: twentyFour
        style(this, item, largest)
    }

    private fun icon(app: App) = ImageView(context).apply {
        setImageBitmap(apps.icon(app, theme.iconShape))
        colorFilter = filter
    }

    private fun name(words: String, item: Item?, sp: Int) = TextView(context).apply {
        text = words
        typeface = font
        setTextColor(Color.parseColor(item?.color ?: theme.text))
        shadow(this, item)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, (item?.size ?: sp).toFloat())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    /** Icon above name. Also used by the dock, folders and the drawer. */
    fun appView(app: App, item: Item?, labels: Boolean = theme.labels, own: ImageView? = null, action: ((View) -> Unit)? = null): View {
        val show = item?.show ?: if (labels) "both" else "icon"
        val words = item?.text ?: app.label
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = words
            setPadding(dp(2), dp(2), dp(2), dp(2))
            if (show != "text") {
                // Fill a big cell, but never overflow a small one.
                val normal = dp((58 * theme.iconSize).toInt())
                val scaled = if (item != null && (item.w > 1 || item.h > 1)) normal * minOf(item.w, item.h) else normal
                val picture = own ?: icon(app).also { Badges.attach(it, listOf(app.component.packageName)) }
                clipChildren = false
                clipToPadding = false
                tag = picture
                addView(capped(picture, scaled, if (show == "both") dp(22) else 0), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            if (show != "icon") addView(
                name(words, item, if (show == "text") 16 else 11).also { it.gravity = if (show == "text") gravity(item!!) else Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { if (show == "both") it.topMargin = dp(4) },
            )
            tap { action?.invoke(it) ?: actions.open(app, tag as? View ?: it) }
        }
    }

    private fun shortcut(app: App, item: Item): View {
        val picture = apps.shortcutIcon(item.app!!, item.shortcut!!, theme.iconShape)
        val image = if (picture == null) icon(app) else ImageView(context).apply { setImageBitmap(picture); colorFilter = filter }
        return appView(app, item, own = image) { actions.shortcut(item) }
    }

    /** A strip of the apps likely to be wanted now, one per column. */
    class AppRow(context: Context) : LinearLayout(context) {
        var shown: List<Pair<App, FrameLayout>> = emptyList()
    }

    private fun suggestions(item: Item) = AppRow(context).apply {
        contentDescription = "Suggestions"
        clipChildren = false
        clipToPadding = false
        val fill = {
            val now = actions.suggested(item.w)
            if (now.map { it.id } != shown.map { it.first.id }) {
                removeAllViews()
                shown = now.map { it to docked(it, theme.labels) }
                shown.forEach { addView(it.second, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
            }
        }
        fill()
        rows += fill
    }

    /** An app in the dock or a grid, framed like the items on a page. */
    fun docked(app: App, labels: Boolean = false) = FrameLayout(context).apply {
        val content = appView(app, null, labels)
        clipChildren = false
        clipToPadding = false
        addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        tag = content.tag
    }

    /** Holds an icon that shrinks with its cell, leaving [reserve] for the name, but stops growing at [cap]. */
    private fun capped(image: View, cap: Int, reserve: Int) = object : FrameLayout(context) {
        override fun onMeasure(w: Int, h: Int) {
            val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap else MeasureSpec.getSize(h) - reserve
            val side = minOf(cap, maxOf(room, dp(12)), MeasureSpec.getSize(w))
            image.layoutParams.width = side // square and centred, so zooms start exactly from the icon
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY))
        }
    }.apply { clipChildren = false; addView(image, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER_HORIZONTAL)) }

    /** A widget-like square with its name below. Tapping opens the first of [opens] that is installed. */
    private fun tile(view: View, words: String, item: Item, opens: List<String>) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        contentDescription = words
        tag = view
        clipChildren = false // the shadow reaches outside
        addView(capped(view, Int.MAX_VALUE, if (theme.labels) dp(22) else 0), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (theme.labels) addView(
            name(words, item, 11).also { it.gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(4) },
        )
        opens.firstNotNullOfOrNull { apps[it] }?.let { app -> tap { actions.open(app, view) } }
    }

    /** A card of any size, keeping the proportions of square tiles put side by side so that edges line up. */
    private fun sized(view: View, words: String, item: Item): View {
        if (item.w == item.h && item.w <= 2) return tile(view, words, item, emptyList())
        val box = object : FrameLayout(context) {
            override fun onMeasure(w: Int, h: Int) {
                val gutter = 2 * dp(GAP)
                val one = (MeasureSpec.getSize(w) + gutter) / item.w
                val tall = minOf(one * item.h - gutter, MeasureSpec.getSize(h))
                view.layoutParams.height = tall
                super.onMeasure(w, h)
            }
        }
        box.contentDescription = words
        box.clipChildren = false
        box.tag = view
        box.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER_VERTICAL))
        return box
    }

    private fun list(item: Item) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = gravity(item)
        for (app in item.apps.mapNotNull { apps[it] }) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = gravity(item)
                setPadding(dp(10), dp(7), dp(10), dp(7))
                if (item.show == "both" || item.show == "icon") {
                    addView(icon(app), LinearLayout.LayoutParams(dp(28), dp(28)).also { it.marginEnd = dp(12) })
                }
                if (item.show != "icon") addView(name(app.label, item, 20))
                contentDescription = app.label
                tap { actions.open(app, it) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun cluster(rest: List<App>) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        repeat(2) { r ->
            addView(LinearLayout(context).apply {
                repeat(2) { c ->
                    val v = rest.getOrNull(r * 2 + c)?.let { icon(it).apply { setPadding(dp(1), dp(1), dp(1), dp(1)) } } ?: View(context)
                    addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
    }

    private fun folder(item: Item): View {
        val big = item.w >= 2 && item.h >= 2
        val inside = item.apps.mapNotNull { apps[it] }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = item.text ?: "Folder"
            val grid = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = context.frosted(dp(16).toFloat())
                setPadding(dp(7), dp(7), dp(7), dp(7))
                val across = if (big || inside.size > 4) 3 else 2
                if (big) (background as GradientDrawable).cornerRadius = context.corner(Float.MAX_VALUE)
                repeat(across) { row ->
                    addView(LinearLayout(context).apply {
                        repeat(across) { col ->
                            val at = row * across + col
                            val a = inside.getOrNull(at)
                            val cell = when {
                                a == null -> View(context)
                                // The last place shows the rest, and opens the whole folder.
                                big && at == 8 && inside.size > 9 -> cluster(inside.drop(8))
                                big -> FrameLayout(context).apply {
                                    setPadding(dp(5), dp(5), dp(5), dp(5))
                                    clipToPadding = false
                                    val i = icon(a)
                                    Badges.attach(i, listOf(a.component.packageName))
                                    contentDescription = a.label
                                    addView(i, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                                    tap { actions.open(a, i) }
                                }
                                else -> icon(a).apply { setPadding(dp(1), dp(1), dp(1), dp(1)) }
                            }
                            addView(cell, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                        }
                    }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                }
            }
            val side = if (big) Int.MAX_VALUE else dp((58 * theme.iconSize).toInt()) * minOf(item.w, item.h)
            addView(capped(grid, side, if (theme.labels) dp(22) else 0), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            if (theme.labels) addView(
                name(item.text ?: "Folder", item, 11).also { it.gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(4) },
            )
            clipChildren = false
            clipToPadding = false
            if (!big) Badges.attach(grid, inside.map { it.component.packageName }.distinct())
            tag = grid
            tap { actions.openFolder(item, grid) }
        }
    }

    @SuppressLint("ViewConstructor")
    private class Battery(context: Context) : TextView(context) {
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = show(i)
        }

        @SuppressLint("SetTextI18n")
        private fun show(i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / maxOf(1, i.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            text = "$level%" + if (i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) " ⚡" else ""
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { show(it) }
        }

        override fun onDetachedFromWindow() {
            context.unregisterReceiver(receiver)
            super.onDetachedFromWindow()
        }
    }

    private companion object {
        /** Half the space between two cards, in dp. */
        const val GAP = 6
        val CLOCKS = listOf("com.sec.android.app.clockpackage", "com.google.android.deskclock")
        val PILLS = setOf("ask", "search", "drawer")
        val GREY = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })

        /** The card each stack was left on. */
        val stacks = HashMap<String, Int>()

        /** Brightness stays, colour becomes [c]. */
        fun tinted(c: Int): ColorMatrixColorFilter {
            fun row(v: Int) = (v / 255f).let { floatArrayOf(0.3f * it, 0.59f * it, 0.11f * it, 0f, 0f) }
            return ColorMatrixColorFilter(row(Color.red(c)) + row(Color.green(c)) + row(Color.blue(c)) + floatArrayOf(0f, 0f, 0f, 1f, 0f))
        }
    }
}
