package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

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

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val trouble = TextView(context).apply {
        textSize = 13.5f
        setTextColor(0xB3FFFFFF.toInt())
        setPadding(dp(8), 0, dp(8), dp(12))
        setOnClickListener { Weather.opened(context) }
    }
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
        // As long as nobody has said where they are, that comes first.
        val early = Weather.guessed(context)
        if (early) addView(place)
        addView(hourly)
        addView(weekly)
        if (!early) addView(place)
        addView(TextView(context).apply {
            text = "Weather data by Open-Meteo.com"
            textSize = 12.5f
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setTextColor(0x99FFFFFF.toInt())
            setOnClickListener { does.source() }
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun section(title: String, view: View) = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(0x99FFFFFF.toInt())
            setPadding(dp(16), dp(14), dp(16), dp(7))
        })
        view.background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = dp(20).toFloat() }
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

    private fun show() {
        val c = context
        val n = Weather.now
        val follow = Weather.following(c) && Where.allowed(c)
        val doing = when {
            !Weather.busy -> ""
            follow && n?.here != true -> "Finding out where you are…"
            n == null || Weather.waited(c) -> "Updating…"
            else -> ""
        }
        titled(n?.city ?: Weather.city(c).ifEmpty { "Weather" }, n?.here == true, doing)
        trouble.text = if (Weather.again) "${Weather.note}. Tap to try again." else Weather.note
        trouble.visibility = if (Weather.note == null) GONE else if (doing.isEmpty()) VISIBLE else INVISIBLE
        present.visibility = if (n != null) VISIBLE else if (Weather.busy) INVISIBLE else GONE
        hourly.visibility = if (n?.hours.isNullOrEmpty()) GONE else VISIBLE
        weekly.visibility = if (n == null) GONE else VISIBLE
        for (v in listOf(present, hours, week)) {
            v.requestLayout()
            v.invalidate()
        }

        place.clear()
        place.section("Place")
        val city = Weather.city(c)
        place.toggle(
            "Use my location", follow,
            if (follow) "Only your rough area is used, and only while home is open." else if (Weather.guessed(c) && city.isNotEmpty()) "This is for $city, the city your time zone is named after." else null,
        ) { does.follow(!follow) }
        if (follow && !Where.on(c)) place.link("Switch the phone’s location on") { does.switchLocationOn() }
        if (!follow) place.link("City", Weather.spot(c)?.name ?: city, Weather.spot(c)?.region?.ifEmpty { null }) { does.chooseCity() }
        val f = Weather.fahrenheit(c)
        place.link("Degrees", if (f) "Fahrenheit" else "Celsius") { Weather.use(c, !f) }
    }
}

/** How it is now, in front of the sky as it looks. */
private class Present(context: Context) : Tile(context, 600_000) {
    private val u = resources.displayMetrics.density

    init {
        elevation = 0f
    }

    private fun news() = Weather.now?.let { it.stale ?: it.rain(context) }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((if (news() == null) 156 else 176) * u).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = 20 * u
        val (top, bottom) = Sky.colours(n)
        paint.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        inside(canvas) { Sky.air(canvas, paint, w, h, n) }
        fun text(words: String, x: Float, y: Float, size: Float, face: Typeface = Face.medium, right: Boolean = false, alpha: Int = 255) {
            paint.color = Color.WHITE
            paint.alpha = alpha
            paint.typeface = face
            paint.textSize = size * u
            paint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(words, x, y, paint)
        }
        text("${n.degrees}°", pad - 3 * u, 80 * u, 76f, Face.light)
        text(n.words, pad, 109 * u, 17f)
        Sky.draw(canvas, n.code, n.day, w - pad - 38 * u, 50 * u, 76 * u)
        text("High ${n.high}°   Low ${n.low}°", w - pad, 109 * u, 15f, right = true, alpha = 215)
        val small = listOfNotNull(n.feels?.let { "Feels like $it°" }, n.humidity?.let { "Humidity $it%" }, n.wind?.let { "Wind $it" }).joinToString("  ·  ")
        val news = news()
        text(news ?: small, pad, 137 * u, 14f, alpha = if (news == null) 215 else 255)
        if (news != null) text(small, pad, 157 * u, 13f, Face.regular, alpha = 215)
        contentDescription = "${n.degrees}° ${n.words}, high ${n.high}°, low ${n.low}°. ${listOfNotNull(news, small).joinToString(". ")}"
    }
}

/** A column for each hour, to be swiped through. */
private class Hours(context: Context) : View(context) {
    private val u = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val each = 56 * u

    private fun shown() = Weather.now?.hours.orEmpty().take(25)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((shown().size * each + 8 * u).toInt(), (122 * u).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val all = shown()
        all.forEachIndexed { i, hour ->
            val x = 4 * u + each * (i + 0.5f)
            fun text(words: String, y: Float, size: Float, face: Typeface, colour: Int) {
                paint.color = colour
                paint.typeface = face
                paint.textSize = size * u
                canvas.drawText(words, x, y * u, paint)
            }
            text(if (i == 0) "Now" else Weather.clock(context, hour.time), 25f, 12.5f, Face.medium, if (i == 0) Color.WHITE else 0xB3FFFFFF.toInt())
            Sky.draw(canvas, if (i == 0) n.code else hour.code, if (i == 0) n.day else hour.day, x, 52 * u, 30 * u)
            if (hour.chance != null && hour.chance >= 20) text("${hour.chance}%", 84f, 11.5f, Face.medium, 0xB3FFFFFF.toInt())
            text("${if (i == 0) n.degrees else hour.degrees}°", 108f, 16f, Face.medium, Color.WHITE)
        }
        contentDescription = all.take(13).joinToString { "${Weather.clock(context, it.time)} ${it.degrees}° ${Weather.words(it.code, it.day)}" + if ((it.chance ?: 0) >= 20) " ${it.chance}%" else "" }
    }
}

/** A row for each day, with bars that show how its warmth compares with the rest of the week. */
private class Week(context: Context) : View(context) {
    private val u = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val row = 46 * u

    private fun shown() = Weather.now?.let { listOf(it.today) + it.days }.orEmpty().take(7)

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (shown().size * row + 8 * u).toInt())

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now ?: return
        val all = shown()
        val w = width.toFloat()
        val pad = 16 * u
        val coldest = all.minOf { it.low }
        val span = maxOf(1, all.maxOf { it.high } - coldest).toFloat()
        val from = w * 0.55f
        val to = w - pad - 44 * u
        fun at(degrees: Int) = from + (to - from) * ((degrees - coldest) / span).coerceIn(0f, 1f)
        all.forEachIndexed { i, d ->
            val y = 4 * u + row * (i + 0.5f)
            fun text(words: String, x: Float, size: Float, colour: Int, right: Boolean = false) {
                paint.color = colour
                paint.typeface = Face.medium
                paint.textSize = size * u
                paint.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
                canvas.drawText(words, x, y + size * u * 0.36f, paint)
            }
            if (i > 0) {
                paint.color = 0x1AFFFFFF
                canvas.drawRect(pad, y - row / 2, w, y - row / 2 + 1, paint)
            }
            text(if (i == 0) "Today" else d.name, pad, 16f, Color.WHITE)
            Sky.draw(canvas, d.code, true, w * 0.27f, y, 28 * u)
            if ((d.chance ?: 0) >= 20) text("${d.chance}%", w * 0.27f + 20 * u, 12.5f, 0xB3FFFFFF.toInt())
            text("${d.low}°", from - 10 * u, 16f, 0x99FFFFFF.toInt(), right = true)
            text("${d.high}°", w - pad, 16f, Color.WHITE, right = true)
            val half = 2.5f * u
            paint.color = 0x26FFFFFF
            canvas.drawRoundRect(from, y - half, to, y + half, half, half, paint)
            paint.color = 0xFF7CC7FB.toInt()
            val left = at(d.low).coerceAtMost(to - 2 * half)
            canvas.drawRoundRect(left, y - half, maxOf(at(d.high), left + 2 * half), y + half, half, half, paint)
            if (i == 0) {
                // Where in the day's range it is now.
                paint.color = 0xFF39393B.toInt()
                val x = at(n.degrees.coerceIn(d.low, maxOf(d.low, d.high)))
                canvas.drawCircle(x, y, 6 * u, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(x, y, 4 * u, paint)
            }
        }
        contentDescription = all.mapIndexed { i, d -> "${if (i == 0) "Today" else d.name} ${Weather.words(d.code)}, high ${d.high}°, low ${d.low}°" }.joinToString(". ")
    }
}
