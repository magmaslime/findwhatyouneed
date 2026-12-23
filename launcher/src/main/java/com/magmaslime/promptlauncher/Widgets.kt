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
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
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
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, every - System.currentTimeMillis() % every)
        }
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

    init {
        lift { it.set(0, 0, width, height) }
    }

    /** The card itself, shaded from [colour] to [low], or painted with a shader that was set before. */
    protected fun card(canvas: Canvas, colour: Int, low: Int = colour) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        if (low != colour) paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), colour, low, Shader.TileMode.CLAMP)
        val r = context.corner(minOf(width, height).toFloat())
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.shader = null
        canvas.rim(0f, 0f, width.toFloat(), height.toFloat(), r, resources.displayMetrics.density)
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

    private val shape = Path()
}

/** A soft shadow under the part of a view that [area] gives. */
fun View.lift(area: (Rect) -> Unit) {
    val d = resources.displayMetrics.density
    outlineProvider = object : ViewOutlineProvider() {
        private val r = Rect()
        override fun getOutline(v: View, o: Outline) {
            area(r)
            if (!r.isEmpty) o.setRoundRect(r, v.context.corner(minOf(r.width(), r.height()).toFloat()))
        }
    }
    elevation = 6 * d
    if (android.os.Build.VERSION.SDK_INT >= 28) {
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
    setStroke(maxOf(1, (resources.displayMetrics.density * 0.7f).toInt()), if (smoky) 0x14000000 else 0x4DFFFFFF)
}

/** Every card has the corners the phone gives its own widgets; only small previews have tighter ones. */
fun Context.corner(side: Float): Float {
    val own = if (android.os.Build.VERSION.SDK_INT >= 31) resources.getDimension(android.R.dimen.system_app_widget_background_radius) else 0f
    return minOf(if (own > 0) own else 28 * resources.displayMetrics.density, side * 0.32f)
}

/** One set of colours for all cards, light or dark along with the phone. */
class Palette(val card: Int, val low: Int, val text: Int, val faint: Int, val fill: Int, val night: Boolean) {
    companion object {
        private val DAY = Palette(0xFFFFFFFF.toInt(), 0xFFF1F1F5.toInt(), 0xFF1C1C1E.toInt(), 0xFF6C6C70.toInt(), 0x14000000, false)
        private val NIGHT = Palette(0xFF2E2E32.toInt(), 0xFF1A1A1C.toInt(), 0xFFFFFFFF.toInt(), 0xFFAEAEB2.toInt(), 0x2EFFFFFF, true)
        fun of(c: Context) = if (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) NIGHT else DAY
    }
}

/** Draws [words] left aligned, shortened to [room]. */
fun Canvas.fit(words: String, x: Float, y: Float, room: Float, paint: Paint) {
    val s = if (paint.measureText(words) <= room) words else words.take(paint.breakText(words, true, (room - paint.measureText("…")).coerceAtLeast(0f), null)).trimEnd() + "…"
    drawText(s, x, y, paint)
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
        paint.color = p.text
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Face.medium
        paint.textSize = s * 0.105f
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

/** The time as poster lettering: hours solid, minutes in outline, with the date and weather around it. */
@SuppressLint("ViewConstructor")
class HeroClock(context: Context, private val ink: Int) : Tile(context, 60_000) {
    private val heavy get() = Face.black
    private val medium get() = Face.medium

    init {
        Weather.attach(this)
        elevation = 0f // lettering straight on the wallpaper, without a card
    }

    private val outline = Path()

    override fun onDraw(canvas: Canvas) {
        val now = Date()
        val hours = SimpleDateFormat(if (android.text.format.DateFormat.is24HourFormat(context)) "HH" else "h", Locale.getDefault()).format(now)
        val minutes = SimpleDateFormat("mm", Locale.getDefault()).format(now)
        val date = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM"), Locale.getDefault()).format(now)
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = ink
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT

        // Sized by the widest digits, so the lettering doesn't jump from minute to minute.
        paint.typeface = heavy
        paint.letterSpacing = -0.04f
        paint.textSize = 100f
        val size = minOf(100 * w * 0.94f / paint.measureText("00 00"), h * 0.74f)
        paint.textSize = size
        val tall = size * 0.71f
        val left = 14 * resources.displayMetrics.density // in line with the icons below
        val small = (h * 0.095f).coerceAtMost(w * 0.06f)
        val base = (h + tall) / 2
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

        paint.style = Paint.Style.FILL
        paint.letterSpacing = 0f
        paint.typeface = medium
        paint.textSize = small
        canvas.drawText(date, left + size * 0.03f, base - tall - small * 0.9f, paint)
        Weather.now?.let {
            paint.alpha = 190
            canvas.drawText("${it.degrees}°  ${it.words}", left + size * 0.03f, base + small * 1.75f, paint)
        }
        contentDescription = "$hours:$minutes, $date"
    }
}

/** The sky over the chosen city. */
@SuppressLint("ViewConstructor")
class WeatherTile(context: Context) : Tile(context, 600_000) {
    init {
        Weather.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val n = Weather.now
        val grey = n != null && n.code >= 3
        val (top, bottom) = when {
            n == null -> 0xFF3A3A3F.toInt() to 0xFF1C1C1E.toInt()
            !n.day -> 0xFF070B1F.toInt() to 0xFF34407C.toInt()
            grey -> 0xFF465668.toInt() to 0xFF8C9DAE.toInt()
            else -> 0xFF1F6FE0.toInt() to 0xFF7CC7FB.toInt()
        }
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        if (n != null) inside(canvas) { air(canvas, n) }
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        if (width > height * 1.4f && n != null) {
            week(canvas, n)
            return
        }
        fun text(words: String, size: Float, y: Float, face: Typeface = Face.medium) {
            paint.typeface = face
            paint.textSize = s * size
            val w = paint.measureText(words)
            if (w > s * 0.8f) paint.textSize *= s * 0.8f / w
            canvas.drawText(words, s * 0.11f, s * y, paint)
        }
        text(n?.city ?: Weather.city(context).ifEmpty { "Weather" }, 0.095f, 0.2f)
        text(if (n == null) "–" else "${n.degrees}°", 0.3f, 0.49f, Face.light)
        if (n == null) {
            text("Tap to choose a city", 0.08f, 0.87f)
            return
        }
        text(n.words, 0.085f, 0.77f)
        val old = (System.currentTimeMillis() - Weather.at) / 3_600_000
        text(if (old >= 3) "Updated ${if (old < 48) "$old h" else "${old / 24} days"} ago" else "H ${n.high}°  L ${n.low}°", 0.085f, 0.88f)
        sky(canvas, s, n)
    }

    /** What hangs in the sky behind the words: sunlight, stars, or drifting cloud. */
    private fun air(canvas: Canvas, n: Weather.Now) {
        val w = width.toFloat()
        val h = height.toFloat()
        fun glow(x: Float, y: Float, r: Float, colour: Int) {
            paint.shader = RadialGradient(x, y, r, colour, colour and 0xFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, paint)
            paint.shader = null
        }
        paint.color = Color.WHITE
        if (n.code < 3 && n.day) {
            glow(w * 0.9f, 0f, maxOf(w * 0.5f, h * 0.9f), 0x8CFFE9A8.toInt())
        } else if (n.code < 3) {
            val chance = java.util.Random(7)
            repeat(34) {
                paint.color = Color.WHITE
                paint.alpha = 50 + chance.nextInt(150)
                canvas.drawCircle(w * chance.nextFloat(), h * 0.75f * chance.nextFloat(), h * (0.003f + 0.005f * chance.nextFloat()), paint)
            }
        } else {
            glow(w * 0.92f, h * 0.02f, h * 0.75f, 0x40FFFFFF)
            glow(w * 0.55f, -h * 0.12f, h * 0.7f, 0x33FFFFFF)
            glow(w * 0.12f, h * 1.05f, h * 0.7f, 0x26FFFFFF)
        }
    }

    /** Now on the left, what it's doing on the right, and the coming days below. */
    private fun week(canvas: Canvas, n: Weather.Now) {
        val w = width.toFloat()
        val h = height.toFloat()
        val u = resources.displayMetrics.density * minOf(1f, w / (330 * resources.displayMetrics.density))
        val pad = 16 * u
        val medium = Face.medium
        fun text(words: String, x: Float, y: Float, size: Float, align: Paint.Align, face: Typeface = medium) {
            paint.color = Color.WHITE
            paint.typeface = face
            paint.textSize = size * u
            paint.textAlign = align
            canvas.drawText(words, x, y, paint)
        }
        fun picture(cx: Float, cy: Float, size: Float, of: Weather.Now) {
            canvas.save()
            canvas.translate(cx - size * 0.76f, cy - size * 0.4f)
            paint.textAlign = Paint.Align.LEFT
            sky(canvas, size, of)
            canvas.restore()
        }
        val old = (System.currentTimeMillis() - Weather.at) / 3_600_000
        text(n.city, pad, pad + 12 * u, 15f, Paint.Align.LEFT)
        text("${n.degrees}°", pad, pad + 54 * u, 42f, Paint.Align.LEFT, Face.light)
        picture(w - pad - 20 * u, pad + 10 * u, 130 * u, n)
        text(n.words, w - pad, pad + 51 * u, 14f, Paint.Align.RIGHT)
        text(if (old >= 3) "Updated ${if (old < 48) "$old h" else "${old / 24} days"} ago" else "H ${n.high}°  L ${n.low}°", w - pad, pad + 68 * u, 13f, Paint.Align.RIGHT)
        val days = n.days.take(5)
        paint.color = 0x2EFFFFFF
        if (days.isNotEmpty()) canvas.drawRect(pad, h - pad - 73 * u, w - pad, h - pad - 72 * u, paint)
        val each = (w - 2 * pad) / maxOf(1, days.size)
        days.forEachIndexed { i, d ->
            val x = pad + each * (i + 0.5f)
            text(d.name, x, h - pad - 54 * u, 12f, Paint.Align.CENTER)
            picture(x, h - pad - 33 * u, 95 * u, Weather.Now("", 0, 0, 0, d.code, true))
            val high = "${d.high}°"
            val low = " ${d.low}°"
            paint.textSize = 12.5f * u
            val from = x - paint.measureText(high + low) / 2
            text(high, from, h - pad - 1 * u, 12.5f, Paint.Align.LEFT)
            val next = from + paint.measureText(high)
            paint.alpha = 165
            canvas.drawText(low, next, h - pad - 1 * u, paint)
        }
    }

    private fun sky(canvas: Canvas, s: Float, n: Weather.Now) {
        val x = s * 0.76f
        val y = s * 0.4f
        if (n.code <= 2) {
            if (n.day) {
                paint.color = 0xFFFFD60A.toInt()
                canvas.drawCircle(x, y, s * 0.085f, paint)
                paint.strokeWidth = s * 0.02f
                paint.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4
                    canvas.drawLine(x + s * 0.12f * cos(a).toFloat(), y + s * 0.12f * sin(a).toFloat(), x + s * 0.15f * cos(a).toFloat(), y + s * 0.15f * sin(a).toFloat(), paint)
                }
            } else {
                val moon = Path().apply { addCircle(x, y, s * 0.1f, Path.Direction.CW) }
                moon.op(Path().apply { addCircle(x + s * 0.05f, y - s * 0.035f, s * 0.085f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
                paint.color = 0xFFFFF3C4.toInt()
                canvas.drawPath(moon, paint)
            }
        }
        if (n.code == 0) return
        val low = if (n.code <= 2) s * 0.075f else 0f
        paint.color = Color.WHITE
        canvas.drawCircle(x - s * 0.07f, y + low, s * 0.055f, paint)
        canvas.drawCircle(x + s * 0.005f, y + low - s * 0.03f, s * 0.075f, paint)
        canvas.drawCircle(x + s * 0.08f, y + low + s * 0.005f, s * 0.05f, paint)
        canvas.drawRoundRect(x - s * 0.125f, y + low, x + s * 0.13f, y + low + s * 0.055f, s * 0.03f, s * 0.03f, paint)
        if (n.code < 51) return
        val snow = n.words == "Snow"
        paint.strokeWidth = s * 0.016f
        paint.strokeCap = Paint.Cap.ROUND
        for (i in -1..1) {
            val dx = x + i * s * 0.07f
            if (snow) canvas.drawCircle(dx, y + s * 0.11f, s * 0.013f, paint)
            else canvas.drawLine(dx + s * 0.012f, y + s * 0.09f, dx - s * 0.012f, y + s * 0.14f, paint)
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
        val x = s / 2
        val y = s * 0.4f
        paint.strokeCap = Paint.Cap.ROUND
        paint.textAlign = Paint.Align.CENTER
        rings.forEachIndexed { i, (name, part, colour) ->
            val r = s * (0.285f - 0.083f * i)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = s * 0.066f
            paint.color = colour
            paint.alpha = 50
            canvas.drawCircle(x, y, r, paint)
            paint.alpha = 255
            canvas.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * part.coerceIn(0.003f, 1f), false, paint)

            paint.style = Paint.Style.FILL
            val at = s * (0.21f + 0.29f * i)
            paint.typeface = Face.medium
            paint.textSize = s * 0.08f
            canvas.drawText("${(part * 100).toInt()}%", at, s * 0.845f, paint)
            paint.color = p.faint
            paint.textSize = s * 0.064f
            canvas.drawText(name, at, s * 0.925f, paint)
        }
        contentDescription = rings.joinToString { "${it.first} ${(it.second * 100).toInt()}%" }
    }
}
