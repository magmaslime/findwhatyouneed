package com.magmaslime.promptlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** What opens from the weather: how it is now, the coming hours, the week, and which place it is for. */
@SuppressLint("ViewConstructor")
class Forecast(context: Context, private val does: Does) : LinearLayout(context) {
    interface Does {
        fun follow(on: Boolean)
        fun chooseCity()
        fun switchLocationOn()
        fun source()
    }

    /** Hears the name of the place, whether that is where the phone is, and what is being done right now. */
    var titled: (String, Boolean, String) -> Unit = { _, _, _ -> }
        set(v) {
            field = v
            show()
        }

    /** What is wrong, and what can be done about it. */
    private val trouble = Rows(context).apply { setPadding(0, 0, 0, dp(12)) }
    private val present = Present(context)
    private val hours = Hours(context)
    private val week = Week(context)
    private val hourly = section("Next 24 hours", HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(28))
        overScrollMode = OVER_SCROLL_NEVER
        addView(hours)
    })
    private val weekly = section("Next 7 days", week)
    private val place = Rows(context)

    init {
        orientation = VERTICAL
        addView(trouble)
        addView(present, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        // As long as the weather stays in one place, wherever the phone goes, that comes first.
        val early = !follows()
        if (early) addView(place)
        addView(hourly)
        addView(weekly)
        if (!early) addView(place)
        addView(context.words("Weather data by Open-Meteo.com", 12.5f, Dark.FAINT).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setOnClickListener { does.source() }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun section(title: String, view: View) = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(context.heading(title))
        view.background = rounded(Dark.PANEL, 20 * unit)
        view.clipToOutline = true
        addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Weather.onChange = ::show
        show()
    }

    override fun onDetachedFromWindow() {
        Weather.onChange = null
        super.onDetachedFromWindow()
    }

    private fun follows() = Weather.following(context) && Where.allowed(context)

    private fun show() {
        val c = context
        val n = Weather.now
        val follow = follows()
        val doing = when {
            Weather.finding(c) -> "Finding out where you are…"
            Weather.busy && (n == null || Weather.waited(c)) -> "Updating…"
            else -> ""
        }
        titled(n?.city ?: Weather.city(c).ifEmpty { "Weather" }, n?.here == true, doing)
        if (doing.isEmpty()) tellTrouble()
        // It keeps its room while something is being done about it, so that nothing jumps.
        else if (trouble.visibility == VISIBLE) trouble.visibility = INVISIBLE
        present.visibility = if (n != null) VISIBLE else if (Weather.busy) INVISIBLE else GONE
        hourly.visibility = if (n?.hours.isNullOrEmpty()) GONE else VISIBLE
        weekly.visibility = if (n == null) GONE else VISIBLE
        for (v in listOf(present, hours, week)) {
            v.requestLayout()
            v.invalidate()
        }

        place.clear()
        place.section("Place")
        val spot = Weather.spot(c)
        val city = spot?.name ?: Weather.city(c)
        place.toggle(
            "Use my location", follow,
            when {
                follow -> "Only your rough area is used, and only while home is open."
                Weather.block != null -> "Android no longer lets the launcher see where you are."
                city.isEmpty() -> null
                Weather.guessed(c) -> "This is for $city, the city your time zone is named after."
                else -> "Now it stays on $city wherever you go."
            },
        ) { does.follow(!follow) }
        if (!follow) place.link("City", if (Weather.block == null) city else "", spot?.region?.takeIf { it.isNotEmpty() && Weather.block == null }) { does.chooseCity() }
        val f = Weather.fahrenheit(c)
        place.link("Degrees", if (f) "Fahrenheit" else "Celsius") { Weather.use(c, !f) }
    }

    private fun tellTrouble() {
        trouble.clear()
        fun tell(what: String, how: String, act: () -> Unit) {
            trouble.section()
            trouble.link(what, note = how, action = act)
        }
        val note = Weather.note
        when {
            Weather.offline -> tell(note!!, "Tap to try again") { Weather.opened(context) }
            note != null -> tell(note, "Tap to choose a city") { does.chooseCity() }
            Weather.block == Weather.Block.OFF -> tell("The phone’s location is off", "Tap to switch it on") { does.switchLocationOn() }
            Weather.block == Weather.Block.LOST -> tell("Couldn’t find out where you are", "Tap to try again") { Weather.opened(context) }
        }
        trouble.visibility = if (trouble.childCount == 0) GONE else VISIBLE
    }
}

/** How it is now, in front of the sky as it looks. */
private class Present(context: Context) : Tile(context, 600_000) {

    init {
        elevation = 0f
    }

    private fun news() = Weather.now?.let { it.stale ?: it.rain(context) }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((if (news() == null) 156 else 176) * unit).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = 20 * unit
        val (top, bottom) = Sky.colours(n)
        paint.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        inside(canvas) { Sky.air(canvas, paint, w, h, n) }
        fun text(words: String, x: Float, y: Float, size: Float, face: Typeface = Face.medium, align: Paint.Align = Paint.Align.LEFT, alpha: Int = 255) =
            canvas.drawText(words, x, y, paint.lettering(size * unit, Color.WHITE, face, align).also { it.alpha = alpha })
        text("${n.degrees}°", pad - 3 * unit, 80 * unit, 76f, Face.light)
        text(n.words, pad, 109 * unit, 17f)
        Sky.draw(canvas, n.code, n.day, w - pad - 38 * unit, 50 * unit, 76 * unit)
        text("High ${n.high}°   Low ${n.low}°", w - pad, 109 * unit, 15f, align = Paint.Align.RIGHT, alpha = 215)
        val small = listOfNotNull(n.feels?.let { "Feels like $it°" }, n.humidity?.let { "Humidity $it%" }, n.wind?.let { "Wind $it" }).joinToString("  ·  ")
        val news = news()
        text(news ?: small, pad, 137 * unit, 14f, alpha = if (news == null) 215 else 255)
        if (news != null) text(small, pad, 157 * unit, 13f, Face.regular, alpha = 215)
        contentDescription = "${n.degrees}° ${n.words}, high ${n.high}°, low ${n.low}°. ${listOfNotNull(news, small).joinToString(". ")}"
    }
}

/** A column for each hour, to be swiped through. */
private class Hours(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val each = 56 * unit

    private fun shown() = Weather.now?.hours.orEmpty().take(25)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((shown().size * each + 8 * unit).toInt(), (122 * unit).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val all = shown()
        all.forEachIndexed { i, hour ->
            val x = 4 * unit + each * (i + 0.5f)
            fun text(words: String, y: Float, size: Float, colour: Int) = canvas.drawText(words, x, y * unit, paint.lettering(size * unit, colour, align = Paint.Align.CENTER))
            text(if (i == 0) "Now" else Weather.clock(context, hour.time), 25f, 12.5f, if (i == 0) Color.WHITE else 0xB3FFFFFF.toInt())
            Sky.draw(canvas, if (i == 0) n.code else hour.code, if (i == 0) n.day else hour.day, x, 52 * unit, 30 * unit)
            if (hour.chance != null && hour.chance >= 20) text("${hour.chance}%", 84f, 11.5f, 0xB3FFFFFF.toInt())
            text("${if (i == 0) n.degrees else hour.degrees}°", 108f, 16f, Color.WHITE)
        }
        contentDescription = all.take(13).joinToString { "${Weather.clock(context, it.time)} ${it.degrees}° ${Weather.words(it.code, it.day)}" + if ((it.chance ?: 0) >= 20) " ${it.chance}%" else "" }
    }
}

/** A row for each day, with bars that show how its warmth compares with the rest of the week. */
private class Week(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val row = 46 * unit

    private fun shown() = Weather.now?.let { listOf(it.today) + it.days }.orEmpty().take(7)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (shown().size * row + 8 * unit).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val all = shown()
        val w = width.toFloat()
        val pad = 16 * unit
        val coldest = all.minOf { it.low }
        val span = maxOf(1, all.maxOf { it.high } - coldest).toFloat()
        val from = w * 0.55f
        val to = w - pad - 44 * unit
        fun at(degrees: Int) = from + (to - from) * ((degrees - coldest) / span).coerceIn(0f, 1f)
        all.forEachIndexed { i, d ->
            val y = 4 * unit + row * (i + 0.5f)
            fun text(words: String, x: Float, size: Float, colour: Int, align: Paint.Align = Paint.Align.LEFT) =
                canvas.drawText(words, x, y + size * unit * 0.36f, paint.lettering(size * unit, colour, align = align))
            if (i > 0) {
                paint.color = Dark.LINE
                canvas.drawRect(pad, y - row / 2, w, y - row / 2 + 1, paint)
            }
            text(if (i == 0) "Today" else d.name, pad, 16f, Color.WHITE)
            Sky.draw(canvas, d.code, true, w * 0.27f, y, 28 * unit)
            if ((d.chance ?: 0) >= 20) text("${d.chance}%", w * 0.27f + 20 * unit, 12.5f, 0xB3FFFFFF.toInt())
            text("${d.low}°", from - 10 * unit, 16f, Dark.FAINT, Paint.Align.RIGHT)
            text("${d.high}°", w - pad, 16f, Color.WHITE, Paint.Align.RIGHT)
            val half = 2.5f * unit
            paint.color = 0x26FFFFFF
            canvas.drawRoundRect(from, y - half, to, y + half, half, half, paint)
            paint.color = 0xFF7CC7FB.toInt()
            val left = at(d.low).coerceAtMost(to - 2 * half)
            canvas.drawRoundRect(left, y - half, maxOf(at(d.high), left + 2 * half), y + half, half, half, paint)
            if (i == 0) {
                // Where in the day's range it is now.
                paint.color = 0xFF39393B.toInt()
                val x = at(n.degrees.coerceIn(d.low, maxOf(d.low, d.high)))
                canvas.drawCircle(x, y, 6 * unit, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(x, y, 4 * unit, paint)
            }
        }
        contentDescription = all.mapIndexed { i, d -> "${if (i == 0) "Today" else d.name} ${Weather.words(d.code)}, high ${d.high}°, low ${d.low}°" }.joinToString(". ")
    }
}

// ---- its sheet

fun HomeActivity.weatherSheet() {
    Weather.opened(this)
    val panel = Forecast(this, object : Forecast.Does {
        override fun follow(on: Boolean) {
            if (!on || Where.allowed(this@weatherSheet)) return Weather.follow(this@weatherSheet, on)
            Weather.wanted(this@weatherSheet)
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), Request.PLACE)
        }

        override fun chooseCity() = this@weatherSheet.chooseCity()
        override fun switchLocationOn() = this@weatherSheet.switchLocationOn()
        override fun source() { visit("https://open-meteo.com/") }
    })
    val title = sheet("Weather", panel).heading.oneLine()
    title.compoundDrawablePadding = dp(8)
    panel.titled = { name, here, doing ->
        title.text = if (doing.isEmpty()) name else SpannableStringBuilder("$name   $doing").apply {
            for (span in listOf(RelativeSizeSpan(0.7f), ForegroundColorSpan(Dark.FAINT))) setSpan(span, name.length, length, 0)
        }
        title.setCompoundDrawablesRelative(if (here) getDrawable(R.drawable.ic_here)!!.apply { setBounds(0, 0, dp(18), dp(18)) } else null, null, null, null)
    }
}

private fun HomeActivity.switchLocationOn() { startSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }

private fun HomeActivity.chooseCity() = question(
    "Weather for which city?", "Save", "You can add a region or country, like Paris, Texas. Only the city is sent to Open-Meteo.com.",
    { setText(Weather.city(context)); selectAll() },
) { city ->
    if (city.isNotEmpty()) Weather.look(city) { spot, trouble -> if (spot != null) Weather.choose(this, city, spot) else toast(trouble) }
}

/** Whether the weather may follow the phone has been answered. [never] is a no that Android won't let anyone ask about again. */
fun HomeActivity.locationAnswered(yes: Boolean, never: Boolean) {
    Weather.asked(this)
    if (yes) {
        Weather.follow(this, true)
        if (!Where.on(this)) AlertDialog.Builder(this).setMessage("The phone’s location is off. Once it is on, the weather follows you.")
            .setPositiveButton("Switch on") { _, _ -> switchLocationOn() }.setNegativeButton("Not now", null).show()
    } else if (never) AlertDialog.Builder(this).setMessage("Location isn’t allowed yet. In App info, tap Permissions, then Location, then “Allow only while using the app”.")
        .setPositiveButton("App info") { _, _ -> openAppInfo() }.setNegativeButton("Cancel", null).show()
}
