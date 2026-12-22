package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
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

    protected fun card(canvas: Canvas, colour: Int) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        val r = context.corner(minOf(width, height).toFloat())
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
    }
}

/** Every card has the corners the phone gives its own widgets; only small previews have tighter ones. */
fun Context.corner(side: Float): Float {
    val own = if (android.os.Build.VERSION.SDK_INT >= 31) resources.getDimension(android.R.dimen.system_app_widget_background_radius) else 0f
    return minOf(if (own > 0) own else 28 * resources.displayMetrics.density, side * 0.32f)
}

/** One set of colours for all cards, light or dark along with the phone. */
class Palette(val card: Int, val text: Int, val faint: Int, val fill: Int, val night: Boolean) {
    companion object {
        private val DAY = Palette(0xFFFFFFFF.toInt(), 0xFF1C1C1E.toInt(), 0xFF6C6C70.toInt(), 0x14000000, false)
        private val NIGHT = Palette(0xFF1C1C1E.toInt(), 0xFFFFFFFF.toInt(), 0xFFAEAEB2.toInt(), 0x2EFFFFFF, true)
        fun of(c: Context) = if (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) NIGHT else DAY
    }
}

/** Draws [words] left aligned, shortened to [room]. */
fun Canvas.fit(words: String, x: Float, y: Float, room: Float, paint: Paint) {
    val s = if (paint.measureText(words) <= room) words else words.take(paint.breakText(words, true, (room - paint.measureText("…")).coerceAtLeast(0f), null)).trimEnd() + "…"
    drawText(s, x, y, paint)
}

/** A clock face with hands. */
@SuppressLint("ViewConstructor")
class ClockTile(context: Context) : Tile(context, 1000) {
    override fun onDraw(canvas: Canvas) {
        card(canvas, 0xFF1C1C1E.toInt())
        val s = width.toFloat()
        val c = s / 2
        val r = s * 0.42f
        paint.color = Color.WHITE
        canvas.drawCircle(c, c, r, paint)

        paint.color = Color.BLACK
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        paint.textSize = s * 0.085f
        val drop = -(paint.ascent() + paint.descent()) / 2
        for (h in 1..12) {
            val a = Math.PI * h / 6
            canvas.drawText("$h", c + (r * 0.8f * sin(a)).toFloat(), c - (r * 0.8f * cos(a)).toFloat() + drop, paint)
        }
        val t = Calendar.getInstance()
        val sec = t.get(Calendar.SECOND)
        val min = t.get(Calendar.MINUTE) + sec / 60f
        val hour = t.get(Calendar.HOUR) + min / 60f
        contentDescription = "Clock"
        fun hand(turn: Float, length: Float, tail: Float, thick: Float, colour: Int) {
            val a = turn * 2 * Math.PI
            paint.color = colour
            paint.strokeWidth = s * thick
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(
                c - (r * tail * sin(a)).toFloat(), c + (r * tail * cos(a)).toFloat(),
                c + (r * length * sin(a)).toFloat(), c - (r * length * cos(a)).toFloat(), paint,
            )
        }
        hand(hour / 12, 0.5f, 0f, 0.028f, Color.BLACK)
        hand(min / 60, 0.82f, 0f, 0.022f, Color.BLACK)
        hand(sec / 60f, 0.88f, 0.18f, 0.008f, 0xFFFF9500.toInt())
        canvas.drawCircle(c, c, s * 0.018f, paint)
    }
}

/** The time as poster lettering: hours solid, minutes in outline, with the date and weather around it. */
@SuppressLint("ViewConstructor")
class HeroClock(context: Context, private val ink: Int) : Tile(context, 60_000) {
    private val heavy = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    init {
        Weather.attach(this)
    }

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
        paint.strokeWidth = size * 0.022f
        canvas.drawText(minutes, next, base, paint)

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
            !n.day -> 0xFF0B1026.toInt() to 0xFF2B3466.toInt()
            grey -> 0xFF5B6B7C.toInt() to 0xFF93A3B1.toInt()
            else -> 0xFF2F80ED.toInt() to 0xFF7CC4FA.toInt()
        }
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        paint.shader = null
        paint.color = Color.WHITE
        if (width > height * 1.4f && n != null) {
            week(canvas, n)
            return
        }
        fun text(words: String, size: Float, y: Float, face: String) {
            paint.typeface = Typeface.create(face, Typeface.NORMAL)
            paint.textSize = s * size
            val w = paint.measureText(words)
            if (w > s * 0.8f) paint.textSize *= s * 0.8f / w
            canvas.drawText(words, s * 0.11f, s * y, paint)
        }
        text(n?.city ?: Weather.city(context).ifEmpty { "Weather" }, 0.095f, 0.2f, "sans-serif-medium")
        text(if (n == null) "–" else "${n.degrees}°", 0.3f, 0.49f, "sans-serif-light")
        if (n == null) {
            text("Tap to choose a city", 0.08f, 0.87f, "sans-serif-medium")
            return
        }
        text(n.words, 0.085f, 0.77f, "sans-serif-medium")
        val old = (System.currentTimeMillis() - Weather.at) / 3_600_000
        text(if (old >= 3) "Updated ${if (old < 48) "$old h" else "${old / 24} days"} ago" else "H ${n.high}°  L ${n.low}°", 0.085f, 0.88f, "sans-serif-medium")
        sky(canvas, s, n)
    }

    /** Now on the left, what it's doing on the right, and the coming days below. */
    private fun week(canvas: Canvas, n: Weather.Now) {
        val w = width.toFloat()
        val h = height.toFloat()
        val u = resources.displayMetrics.density * minOf(1f, w / (330 * resources.displayMetrics.density))
        val pad = 16 * u
        val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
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
        text(n.city, pad, pad + 12 * u, 14f, Paint.Align.LEFT)
        text("${n.degrees}°", pad, pad + 54 * u, 42f, Paint.Align.LEFT, Typeface.create("sans-serif-light", Typeface.NORMAL))
        picture(w - pad - 20 * u, pad + 10 * u, 130 * u, n)
        text(n.words, w - pad, pad + 51 * u, 14f, Paint.Align.RIGHT)
        text(if (old >= 3) "Updated ${if (old < 48) "$old h" else "${old / 24} days"} ago" else "H ${n.high}°  L ${n.low}°", w - pad, pad + 68 * u, 13f, Paint.Align.RIGHT)
        val days = n.days.take(5)
        val each = (w - 2 * pad) / maxOf(1, days.size)
        days.forEachIndexed { i, d ->
            val x = pad + each * (i + 0.5f)
            text(d.name, x, h - pad - 54 * u, 12f, Paint.Align.CENTER)
            picture(x, h - pad - 33 * u, 95 * u, Weather.Now("", 0, 0, 0, d.code, true))
            text("${d.high}° ${d.low}°", x, h - pad - 1 * u, 12f, Paint.Align.CENTER)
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
        card(canvas, p.card)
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
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textSize = s * 0.08f
            canvas.drawText("${(part * 100).toInt()}%", at, s * 0.845f, paint)
            paint.color = p.faint
            paint.textSize = s * 0.064f
            canvas.drawText(name, at, s * 0.925f, paint)
        }
        contentDescription = rings.joinToString { "${it.first} ${(it.second * 100).toInt()}%" }
    }
}
