package com.magmaslime.promptlauncher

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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView

/** Turns layout items into views. */
class Blocks(private val context: Context, private val apps: Apps, private val theme: Theme, private val actions: Actions) {
    interface Actions {
        fun open(app: App)
        fun openFolder(item: Item)
        fun ask()
        fun drawer(search: Boolean)
    }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val font: Typeface = when (theme.font) {
        "light" -> Typeface.create("sans-serif-light", Typeface.NORMAL)
        "condensed" -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        "serif" -> Typeface.SERIF
        "mono" -> Typeface.MONOSPACE
        else -> Typeface.create("sans-serif", Typeface.NORMAL)
    }

    /** Always returns a view, so page children line up with page items. */
    fun build(item: Item): View {
        val content: View = when (item.type) {
            "app" -> apps[item.app.orEmpty()]?.let { appView(it, item) } ?: View(context)
            "folder" -> folder(item)
            "list" -> list(item)
            "clock" -> clock(item, "h:mm", "HH:mm", 96)
            "date" -> clock(item, "EEEE d MMMM", "EEEE d MMMM", 28)
            "battery" -> Battery(context).also { style(it, item, 40) }
            "text" -> label(item, item.text.orEmpty(), 40)
            "ask" -> label(item, item.text ?: "Ask Claude to change this screen…", 16).tap { actions.ask() }
            "search" -> label(item, item.text ?: "Search apps", 16).tap { actions.drawer(true) }
            "drawer" -> label(item, item.text ?: "All apps", 16).tap { actions.drawer(false) }
            else -> View(context)
        }
        return FrameLayout(context).apply {
            val gap = dp(if (item.type == "app") 0 else 4)
            setPadding(gap, gap, gap, gap)
            item.bg?.let { colour ->
                content.background = GradientDrawable().apply {
                    setColor(Color.parseColor(colour))
                    cornerRadius = dp(item.radius).toFloat()
                }
                content.clipToOutline = true
            }
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    private fun <T : View> T.tap(action: () -> Unit): T = apply { setOnClickListener { action() } }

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

    private fun clock(item: Item, twelve: String, twentyFour: String, largest: Int) = TextClock(context).apply {
        format12Hour = item.format ?: twelve
        format24Hour = item.format ?: twentyFour
        style(this, item, largest)
    }

    private fun icon(app: App) = ImageView(context).apply {
        setImageDrawable(apps.icon(app, theme.iconShape))
        if (theme.grayscale) colorFilter = GREY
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
    fun appView(app: App, item: Item?, labels: Boolean = theme.labels): View {
        val show = item?.show ?: if (labels) "both" else "icon"
        val words = item?.text ?: app.label
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = words
            setPadding(dp(2), dp(2), dp(2), dp(2))
            if (show != "text") {
                // Fill a big cell, but never overflow a small one.
                val normal = dp((52 * theme.iconSize).toInt())
                val scaled = if (item != null && (item.w > 1 || item.h > 1)) normal * minOf(item.w, item.h) else normal
                addView(capped(icon(app), scaled, if (show == "both") dp(18) else 0), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            if (show != "icon") addView(
                name(words, item, if (show == "text") 16 else 12).also { it.gravity = if (show == "text") gravity(item!!) else Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
            setOnClickListener { actions.open(app) }
        }
    }

    /** Holds an icon that shrinks with its cell, leaving [reserve] for the name, but stops growing at [cap]. */
    private fun capped(image: ImageView, cap: Int, reserve: Int) = object : FrameLayout(context) {
        override fun onMeasure(w: Int, h: Int) {
            val room = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) cap else MeasureSpec.getSize(h) - reserve
            val side = MeasureSpec.makeMeasureSpec(minOf(cap, maxOf(room, dp(12))), MeasureSpec.EXACTLY)
            super.onMeasure(w, side)
        }
    }.apply { addView(image, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }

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
                setOnClickListener { actions.open(app) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun folder(item: Item): View {
        val inside = item.apps.mapNotNull { apps[it] }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            contentDescription = item.text ?: "Folder"
            val grid = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(0x40FFFFFF)
                    cornerRadius = dp(14).toFloat()
                }
                setPadding(dp(6), dp(6), dp(6), dp(6))
                inside.take(4).chunked(2).forEach { pair ->
                    addView(LinearLayout(context).apply {
                        pair.forEach { a -> addView(icon(a).apply { setPadding(dp(1), dp(1), dp(1), dp(1)) }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
                        if (pair.size == 1) addView(View(context), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                }
            }
            val side = dp((52 * theme.iconSize).toInt())
            addView(grid, LinearLayout.LayoutParams(side, side))
            if (theme.labels) addView(name(item.text ?: "Folder", item, 12).also { it.gravity = Gravity.CENTER })
            setOnClickListener { actions.openFolder(item) }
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
        val GREY = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }
}
