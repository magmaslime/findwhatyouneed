package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** A rounded square tile that redraws itself every [every] milliseconds, but only while it can be seen. */
@SuppressLint("ViewConstructor")
abstract class Tile(context: Context, private val every: Long) : View(context) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, every - System.currentTimeMillis() % every)
        }
    }

    init {
        lift { it.set(0, 0, width, height) }
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        removeCallbacks(tick)
        if (visible) tick.run()
    }

    override fun onConfigurationChanged(c: Configuration?) {
        super.onConfigurationChanged(c)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    /** The card itself, shaded from [colour] to [low], or painted with a shader that was set before. */
    protected fun card(canvas: Canvas, colour: Int, low: Int = colour) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        if (low != colour) paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colour, low, Shader.TileMode.CLAMP)
        val r = context.corner(minOf(width, height).toFloat())
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.shader = null
        canvas.rim(0f, 0f, width.toFloat(), height.toFloat(), r, unit)
    }

    /** Draws with everything kept inside the card's corners. */
    protected fun inside(canvas: Canvas, draw: () -> Unit) {
        val r = context.corner(minOf(width, height).toFloat())
        shape.rewind()
        shape.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(shape)
        draw()
        canvas.restore()
    }
}

/** A card that stays low however tall its place is, in the middle of it. */
abstract class Bar(context: Context) : View(context) {
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Where the card is within the view. */
    protected val area = RectF()

    init {
        lift { area.round(it) }
    }

    override fun onSizeChanged(w: Int, h: Int, was: Int, wasHigh: Int) {
        val half = minOf(h.toFloat(), 88 * unit) / 2
        area.set(0f, h / 2f - half, w.toFloat(), h / 2f + half)
    }

    /** The card itself, painted with a shader from its top to its bottom, or towards its lower right corner. */
    protected fun card(canvas: Canvas, colour: Int, low: Int, slant: Boolean = false) {
        paint.color = colour
        paint.shader = LinearGradient(0f, area.top, if (slant) area.right else 0f, area.bottom, colour, low, Shader.TileMode.CLAMP)
        val r = context.corner(area.height())
        canvas.drawRoundRect(area, r, r, paint)
        paint.shader = null
        canvas.rim(area.left, area.top, area.right, area.bottom, r, unit)
    }
}

/** A soft shadow under the part of a view that [area] gives. */
fun View.lift(area: (Rect) -> Unit) {
    outlineProvider = object : ViewOutlineProvider() {
        private val r = Rect()
        override fun getOutline(v: View, o: Outline) {
            area(r)
            if (!r.isEmpty) o.setRoundRect(r, v.context.corner(minOf(r.width(), r.height()).toFloat()))
        }
    }
    elevation = 6 * unit
    if (Build.VERSION.SDK_INT >= 28) {
        outlineSpotShadowColor = 0x8C000000.toInt()
        outlineAmbientShadowColor = 0x8C000000.toInt()
    }
}

private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

/** Light catching the edge of a card, brightest at the top. */
fun Canvas.rim(l: Float, t: Float, r: Float, b: Float, corner: Float, unit: Float) {
    val half = unit * 0.4f
    edge.strokeWidth = half * 2
    edge.shader = LinearGradient(0f, t, 0f, b, 0x52FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP)
    drawRoundRect(l + half, t + half, r - half, b - half, corner - half, corner - half, edge)
}

/** The wallpaper is nearly white, on which white glass can't be seen. */
var whiteBehind = false

/** Frosted glass, for the dock, folders and buttons that lie on the wallpaper. */
fun Context.frosted(corner: Float, smoky: Boolean = whiteBehind) = GradientDrawable(
    GradientDrawable.Orientation.TOP_BOTTOM, if (smoky) intArrayOf(0x14000000, 0x1F000000) else intArrayOf(0x66FFFFFF, 0x3DFFFFFF),
).apply {
    cornerRadius = corner
    setStroke(maxOf(1, (unit * 0.7f).toInt()), if (smoky) 0x14000000 else 0x4DFFFFFF)
}

/** Every card has the corners the phone gives its own widgets; only small previews have tighter ones. */
fun Context.corner(side: Float): Float {
    val own = if (Build.VERSION.SDK_INT >= 31) resources.getDimension(android.R.dimen.system_app_widget_background_radius) else 0f
    return minOf(if (own > 0) own else 28 * unit, side * 0.32f)
}

/** One set of colours for all cards, light or dark along with the phone. */
class Palette(val card: Int, val low: Int, val text: Int, val faint: Int, val fill: Int, val night: Boolean) {
    companion object {
        private val DAY = Palette(0xFFFFFFFF.toInt(), 0xFFF1F1F5.toInt(), 0xFF1C1C1E.toInt(), 0xFF6C6C70.toInt(), 0x14000000, false)
        private val NIGHT = Palette(0xFF2E2E32.toInt(), 0xFF1A1A1C.toInt(), 0xFFFFFFFF.toInt(), 0xFFAEAEB2.toInt(), 0x2EFFFFFF, true)
        fun of(c: Context) = if (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) NIGHT else DAY
    }
}

/** A clock whose marks follow the edge of the card. */
@SuppressLint("ViewConstructor")
class ClockTile(context: Context) : Tile(context, 1000) {
    override fun onDraw(canvas: Canvas) {
        val p = Palette.of(context)
        card(canvas, p.card, p.low)
        val s = width.toFloat()
        val c = s / 2
        paint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 60) {
            val a = Math.PI * i / 30
            val x = sin(a).toFloat()
            val y = -cos(a).toFloat()
            // Between a circle and a square, like the card.
            val r = s * 0.425f / (abs(x).pow(5) + abs(y).pow(5)).pow(0.2f)
            val hour = i % 5 == 0
            val long = s * (if (hour) 0.05f else 0.028f)
            paint.color = if (hour) p.text else p.faint
            paint.alpha = if (hour) 255 else 110
            paint.strokeWidth = s * (if (hour) 0.013f else 0.008f)
            canvas.drawLine(c + x * r, c + y * r, c + x * (r - long), c + y * (r - long), paint)
        }
        paint.lettering(s * 0.105f, p.text, align = Paint.Align.CENTER)
        val drop = -(paint.ascent() + paint.descent()) / 2
        for (h in listOf(3, 6, 9, 12)) {
            val a = Math.PI * h / 6
            canvas.drawText("$h", c + (s * 0.3f * sin(a)).toFloat(), c - (s * 0.3f * cos(a)).toFloat() + drop, paint)
        }
        val t = Calendar.getInstance()
        val sec = t.get(Calendar.SECOND)
        val min = t.get(Calendar.MINUTE) + sec / 60f
        val hour = t.get(Calendar.HOUR) + min / 60f
        contentDescription = "Clock"
        fun hand(turn: Float, from: Float, to: Float, thick: Float, colour: Int) {
            val a = turn * 2 * Math.PI
            val x = s * sin(a).toFloat()
            val y = -s * cos(a).toFloat()
            paint.color = colour
            paint.strokeWidth = s * thick
            canvas.drawLine(c + x * from, c + y * from, c + x * to, c + y * to, paint)
        }
        // Thin at the middle, then full, as on a good watch.
        hand(hour / 12, 0f, 0.08f, 0.014f, p.text)
        hand(hour / 12, 0.075f, 0.2f, 0.036f, p.text)
        hand(min / 60, 0f, 0.08f, 0.014f, p.text)
        hand(min / 60, 0.075f, 0.345f, 0.036f, p.text)
        val orange = 0xFFFF9500.toInt()
        hand(sec / 60f, -0.07f, 0.37f, 0.008f, orange)
        paint.color = orange
        canvas.drawCircle(c, c, s * 0.02f, paint)
        paint.color = p.card
        canvas.drawCircle(c, c, s * 0.008f, paint)
    }
}

/** The big clock and the weather below it, each of which can be tapped. */
@SuppressLint("ViewConstructor")
class Hero(context: Context, ink: Int) : FrameLayout(context) {
    val clock = HeroClock(context, ink)
    val weather = WeatherLine(context, ink)

    init {
        clipChildren = false
        addView(clock)
        addView(weather)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        clock.layout(0, 0, r - l, b - t)
        // The clock has worked out by now where its lettering ends.
        weather.small = clock.small
        weather.layout(0, (clock.base + clock.small * 0.3f).toInt(), r - l, b - t)
    }
}

/** The time as poster lettering: hours solid, minutes in outline, with the date above. */
@SuppressLint("ViewConstructor")
class HeroClock(context: Context, private val ink: Int) : Tile(context, 60_000) {
    init {
        elevation = 0f // lettering straight on the wallpaper, without a card
    }

    private val outline = Path()
    private var size = 0f
    private var tall = 0f

    /** The size of the words around the time, and the line the digits stand on. */
    var small = 0f
        private set
    var base = 0f
        private set

    override fun onSizeChanged(width: Int, height: Int, was: Int, wasHigh: Int) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Sized by the widest digits, so the lettering doesn't jump from minute to minute.
        paint.typeface = Face.black
        paint.letterSpacing = -0.04f
        paint.textSize = 100f
        size = minOf(100 * w * 0.94f / paint.measureText("00 00"), h * 0.74f)
        tall = size * 0.71f
        small = (h * 0.095f).coerceAtMost(w * 0.06f)
        // One row of words above the digits and two below, together in the middle.
        base = (h + tall) / 2 - small * 0.4f
    }

    override fun onDraw(canvas: Canvas) {
        val now = Date()
        val hours = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH" else "h", Locale.getDefault()).format(now)
        val minutes = SimpleDateFormat("mm", Locale.getDefault()).format(now)
        val date = SimpleDateFormat(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault()).format(now)
        paint.lettering(size, ink, Face.black)
        paint.style = Paint.Style.FILL
        paint.letterSpacing = -0.04f
        val left = 14 * unit // in line with the icons below
        canvas.drawText(hours, left, base, paint)
        val next = left + paint.measureText(hours) + size * 0.13f
        paint.style = Paint.Style.STROKE
        paint.strokeJoin = Paint.Join.ROUND
        paint.letterSpacing = 0.01f // outlines need room not to touch
        paint.strokeWidth = size * 0.022f
        paint.getTextPath(minutes, 0, minutes.length, next, base, outline)
        // Digits are made of overlapping parts; joined, only their outer edge is drawn.
        outline.op(outline, Path.Op.UNION)
        canvas.drawPath(outline, paint)

        paint.lettering(small, ink)
        paint.style = Paint.Style.FILL
        paint.letterSpacing = 0f
        canvas.drawText(date, left + size * 0.03f, base - tall - small * 0.9f, paint)
        contentDescription = "$hours:$minutes, $date"
    }
}

/** What the weather is doing, and below that where, and the one thing worth knowing next. */
@SuppressLint("ViewConstructor")
class WeatherLine(context: Context, private val ink: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var reach = 0f

    /** The size of the first row's words. */
    var small = 0f

    init {
        Weather.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now
        val left = 14 * unit + small * 0.17f
        val room = width - 8 * unit
        val first = small * 1.45f
        paint.lettering(small, ink)
        if (n == null) {
            // Nothing is said while it is still being asked.
            val words = if (Weather.busy) "" else "Tap for the weather"
            paint.alpha = 190
            canvas.fit(words, left, first, room - left, paint)
            reach = left + paint.measureText(words)
            contentDescription = "Weather"
            return
        }
        var x = left + Sky.draw(canvas, n.code, n.day, left, first - small * 0.37f, small * 1.2f, ink, fromLeft = true) + small * 0.4f
        val degrees = "${n.degrees}°"
        canvas.drawText(degrees, x, first, paint)
        x += paint.measureText(degrees) + small * 0.32f
        paint.alpha = 190
        val next = maxOf(small * 0.66f, 11 * unit)
        val second = first + next * 1.65f
        val low = second + next * 0.3f > height
        val more = when {
            Weather.hint(context) -> "Tap to use your location"
            Weather.waited(context) && Weather.finding(context) -> "Finding out where you are…"
            else -> Weather.astray?.words ?: n.line(context)
        }
        contentDescription = "$degrees ${n.words}, ${n.city}. $more"
        // On a clock one row high there is only room for one line.
        val words = if (low) "${n.words}  ·  ${n.city}" else n.words
        canvas.fit(words, x, first, room - x, paint)
        reach = (x + paint.measureText(words)).coerceAtMost(room)
        if (low) return

        paint.textSize = next
        x = left
        if (n.here) {
            Sky.arrow(canvas, x + paint.textSize * 0.36f, second - paint.textSize * 0.36f, paint.textSize * 0.72f, paint.color)
            x += paint.textSize * 0.98f
        }
        // If there is too little room it is the name that gives way, though not all of it.
        val rest = "  ·  $more"
        val line = paint.short(n.city, maxOf(room - x - paint.measureText(rest), paint.textSize * 3)) + rest
        canvas.fit(line, x, second, room - x, paint)
        reach = maxOf(reach, x + paint.measureText(line)).coerceAtMost(room)
    }

    /** Beside the words it is still the clock that is tapped. */
    override fun onTouchEvent(e: MotionEvent) = if (e.actionMasked == MotionEvent.ACTION_DOWN && e.x > reach + 24 * unit) false else super.onTouchEvent(e)
}

/** The sky over where the user is, or over the chosen city. */
@SuppressLint("ViewConstructor")
class WeatherTile(context: Context) : Tile(context, 600_000) {
    init {
        Weather.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        val n = Weather.now
        val (top, bottom) = Sky.colours(n)
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        if (n != null) inside(canvas) { Sky.air(canvas, paint, width.toFloat(), height.toFloat(), n) }
        contentDescription = if (n == null) "Weather" else "${n.city}, ${n.degrees}° ${n.words}"
        if (n != null && width > height * 1.2f && height < 200 * unit) return wide(canvas, n)
        // A large one shows more days instead of larger words.
        val s = minOf(width.toFloat(), height.toFloat(), 180 * unit)
        if (n != null && s < 110 * unit) {
            val x = width / 2f
            val y = (height - s) / 2
            Sky.draw(canvas, n.code, n.day, x, y + s * 0.36f, s * 0.46f)
            canvas.drawText("${n.degrees}°", x + s * 0.03f, y + s * 0.86f, paint.lettering(s * 0.27f, Color.WHITE, align = Paint.Align.CENTER))
            return
        }
        val left = s * 0.11f
        val right = width - left
        fun text(words: String, size: Float, y: Float, face: Typeface = Face.medium) =
            canvas.drawText(words, left, s * y, paint.lettering(s * size, Color.WHITE, face).snug(words, right - left))
        text(n?.city ?: Weather.city(context).ifEmpty { "Weather" }, 0.095f, 0.2f)
        if (n?.here == true) Sky.arrow(canvas, left + paint.measureText(n.city) + s * 0.07f, s * 0.168f, s * 0.065f, Color.WHITE)
        text(if (n == null) "–" else "${n.degrees}°", 0.3f, 0.49f, Face.light)
        if (n == null) {
            if (!Weather.busy) text("Tap for the weather", 0.08f, 0.87f)
            return
        }
        text(n.words, 0.085f, 0.77f)
        text(range(n), 0.085f, 0.88f)
        Sky.draw(canvas, n.code, n.day, width - s * 0.24f, s * 0.42f, s * 0.28f)
        // A tall one has the coming days in what is left below.
        val row = 27 * unit
        n.days.take(((height - s) / row).toInt()).forEachIndexed { i, d ->
            val y = s + row * (i + 0.25f)
            canvas.drawText(d.name, left, y + 4.5f * unit, paint.lettering(13 * unit, Color.WHITE))
            Sky.draw(canvas, d.code, true, width / 2f, y, 23 * unit)
            both(canvas, d, y + 4.5f * unit, 13 * unit) { right - it }
        }
    }

    /** The day's highest and lowest, or why they can't be relied on. */
    private fun range(n: Weather.Now) = Weather.astray?.words ?: n.stale ?: "H ${n.high}°  L ${n.low}°"

    /** A day's highest and, fainter, its lowest. [from] says where they begin, given how wide they are. */
    private fun both(canvas: Canvas, d: Weather.Day, y: Float, size: Float, from: (Float) -> Float) {
        val high = "${d.high}°"
        val low = " ${d.low}°"
        paint.lettering(size, Color.WHITE)
        val x = from(paint.measureText(high + low))
        canvas.drawText(high, x, y, paint)
        val next = x + paint.measureText(high)
        paint.alpha = 165
        canvas.drawText(low, next, y, paint)
    }

    /** Now on the left, what it's doing on the right, and below them the coming days if there is room for them. */
    private fun wide(canvas: Canvas, n: Weather.Now) {
        val w = width / unit
        val h = height / unit
        val days = n.days.take(minOf(5, ((w - 32) / 56).toInt())).takeIf { it.size > 2 && h > 132 }.orEmpty()
        val u = unit * minOf(1f, w / 190, h / (if (days.isEmpty()) 100 else 147))
        /** How far things move together to make room for the days, from 0 to 1. */
        val tight = if (days.isEmpty()) 0f else ((180 - height / u) / 33).coerceIn(0f, 1f)
        val left = 16 * u
        val right = width - left
        val top = if (days.isEmpty()) height / 2 - 34 * u else (16 - 6 * tight) * u
        fun text(words: String, x: Float, y: Float, size: Float, align: Paint.Align, room: Float = right - left, face: Typeface = Face.medium): Float {
            paint.lettering(size * u, Color.WHITE, face, align)
            val short = paint.short(words, room)
            canvas.drawText(short, x, y, paint)
            return paint.measureText(short)
        }
        val city = text(n.city, left, top + 12 * u, 15f, Paint.Align.LEFT, right - left - 70 * u)
        if (n.here) Sky.arrow(canvas, left + city + 11 * u, top + 7 * u, 10 * u, Color.WHITE)
        val room = right - left - 8 * u - text("${n.degrees}°", left, top + (54 - 12 * tight) * u, 42 - 12 * tight, Paint.Align.LEFT, face = Face.light)
        Sky.draw(canvas, n.code, n.day, right - 19 * u, top + 13 * u, (38 - 10 * tight) * u)
        // A narrow one leaves the words to the picture.
        if (w > 230) text(n.words, right, top + (51 - 12 * tight) * u, 14f, Paint.Align.RIGHT, room)
        text(range(n), right, top + (68 - 13 * tight) * u, 13f, Paint.Align.RIGHT, room)
        if (days.isEmpty()) return
        val foot = height - (16 - 6 * tight) * u
        val line = foot - (73 - 7 * tight) * u
        paint.color = 0x2EFFFFFF
        canvas.drawRect(left, line, right, line + u, paint)
        val each = (right - left) / days.size
        days.forEachIndexed { i, d ->
            val x = left + each * (i + 0.5f)
            text(d.name, x, foot - (54 - 7 * tight) * u, 12f, Paint.Align.CENTER)
            Sky.draw(canvas, d.code, true, x, foot - (33 - 3.5f * tight) * u, (27 - 7 * tight) * u)
            both(canvas, d, foot - u, 12.5f * u) { x - it / 2 }
        }
    }
}

/** Three rings that fill up: battery, the day and the year. */
@SuppressLint("ViewConstructor")
class RingsTile(context: Context) : Tile(context, 60_000) {
    override fun onDraw(canvas: Canvas) {
        val p = Palette.of(context)
        card(canvas, p.card, p.low)
        val s = width.toFloat()
        val battery = (context.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 0).coerceIn(0, 100)
        val c = Calendar.getInstance()
        val day = (c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)) / 1440f
        val year = (c.get(Calendar.DAY_OF_YEAR) - 1 + day) / c.getActualMaximum(Calendar.DAY_OF_YEAR)
        val rings = listOf(
            Triple("Battery", battery / 100f, if (battery <= 20) (if (p.night) 0xFFFF453A else 0xFFD70015).toInt() else (if (p.night) 0xFF30D158 else 0xFF1E7F37).toInt()),
            Triple("Day", day, (if (p.night) 0xFFFF9F0A else 0xFFB25000).toInt()),
            Triple("Year", year, (if (p.night) 0xFF64D2FF else 0xFF0071A4).toInt()),
        )
        // As small as an icon there is only room for the rings.
        val small = s < 110 * unit
        val big = if (small) 1.36f * s else s
        val x = s / 2
        val y = if (small) x else s * 0.4f
        paint.strokeCap = Paint.Cap.ROUND
        rings.forEachIndexed { i, (name, part, colour) ->
            val r = big * (0.285f - 0.083f * i)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = big * 0.066f
            paint.color = colour
            paint.alpha = 50
            canvas.drawCircle(x, y, r, paint)
            paint.alpha = 255
            canvas.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * part.coerceIn(0.003f, 1f), false, paint)

            paint.style = Paint.Style.FILL
            if (small) return@forEachIndexed
            val at = s * (0.21f + 0.29f * i)
            canvas.drawText("${(part * 100).toInt()}%", at, s * 0.845f, paint.lettering(s * 0.08f, colour, align = Paint.Align.CENTER))
            canvas.drawText(name, at, s * 0.925f, paint.lettering(s * 0.064f, p.faint, align = Paint.Align.CENTER))
        }
        contentDescription = rings.joinToString { "${it.first} ${(it.second * 100).toInt()}%" }
    }
}
