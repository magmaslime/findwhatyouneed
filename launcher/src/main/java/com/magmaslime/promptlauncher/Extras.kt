package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** For looking things up without holding up the screen. */
private val work = Executors.newSingleThreadExecutor { Thread(it).apply { priority = Thread.MIN_PRIORITY } }

/** The day in a few lines: a greeting, what's next in the calendar, and the weather. */
@SuppressLint("ViewConstructor")
class BriefCard(context: Context) : Tile(context, 60_000) {
    init {
        Weather.attach(this)
        Agenda.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        Agenda.refresh(context)
        val p = Palette.of(context)
        val allowed = Agenda.allowed(context)
        val now = LocalDateTime.now()
        val lines = Agenda.coming(Agenda.events, now).take(2).map { (d, e) -> "${e.title}, ${Agenda.time(context, d, e, now)}" }
        val h = height.toFloat()
        card(canvas, p.card, p.low)
        // A low one has room for two lines.
        val low = h < 125 * unit
        val pad = minOf(16 * unit, width * 0.1f)
        fun line(words: String, part: Float, size: Float, colour: Int, face: Typeface = Face.medium, whole: Boolean = false) {
            paint.lettering(minOf(size * unit, h * size / (if (low) 84 else 170)), colour, face)
            if (whole) paint.snug(words, width - 2 * pad)
            canvas.fit(words, pad, h * part, width - 2 * pad, paint)
        }
        val hello = when (now.hour) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            in 18..22 -> "Good evening"
            else -> "Still up?"
        }
        val first = if (!allowed) "Tap to show your calendar" else lines.getOrNull(0) ?: if (Agenda.loaded) "Nothing planned for the next week" else ""
        val sky = Weather.now?.let { "${it.degrees}° ${it.words}. ${it.rain(context) ?: "High of ${it.high}°"}" }.orEmpty()
        contentDescription = "Brief"
        if (low) {
            line(hello, 0.42f, 20f, p.text, whole = true)
            line(if (lines.isEmpty() && allowed && sky.isNotEmpty()) sky else first, 0.74f, 14f, p.faint)
            return
        }
        line(hello, 0.27f, 25f, p.text, whole = true)
        line(first, 0.5f, 16f, p.text)
        line(lines.getOrNull(1) ?: if (allowed) "" else "Your next events appear here", 0.65f, 14f, p.faint, Face.regular)
        line(sky, 0.86f, 14f, p.faint)
    }
}

/** Today's time on the phone and where it went. */
@SuppressLint("ViewConstructor")
class ScreenTimeTile(context: Context, private val usage: Usage, private val name: (String) -> String?, private val icon: (String) -> Bitmap?) : Tile(context, 60_000) {
    private class Spent(val name: String, val ms: Long, val icon: Bitmap?)
    private var today: List<Spent>? = null
    private var asked = 0L

    override fun onDraw(canvas: Canvas) {
        val now = System.currentTimeMillis()
        val open = usage.hasAccess()
        if (open && now - asked > 55_000) {
            asked = now
            work.execute {
                val t = usage.today(now).entries.mapNotNull { (id, ms) -> name(id)?.let { Triple(id, it, ms) } }.sortedByDescending { it.third }
                    .mapIndexed { i, (id, n, ms) -> Spent(n, ms, if (i < 3) icon(id) else null) }
                post { today = t; invalidate() }
            }
        }
        val p = Palette.of(context)
        card(canvas, p.card, p.low)
        val s = width.toFloat()
        fun text(words: String, size: Float, y: Float, colour: Int, face: Typeface = Face.medium) =
            canvas.fit(words, s * 0.11f, s * y, s * 0.78f, paint.lettering(s * size, colour, face))
        text("Screen time", 0.08f, 0.18f, p.faint)
        if (!open) {
            text("Tap to allow", 0.1f, 0.38f, p.text)
            return
        }
        fun time(ms: Long) = (ms / 60_000).let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }
        val list = today ?: return
        text(time(list.sumOf { it.ms }), 0.17f, 0.36f, p.text, Face.bold)
        val top = list.filter { it.ms >= 60_000 }.take(3)
        if (top.isEmpty()) {
            text("Nothing yet today", 0.075f, 0.87f, p.faint)
            return
        }
        val colours = listOf(Dark.BLUE, 0xFF30D158.toInt(), 0xFFFF9F0A.toInt())
        top.forEachIndexed { i, app ->
            val y = 0.47f + i * 0.155f
            app.icon?.let {
                paint.color = Color.WHITE
                paint.isFilterBitmap = true
                canvas.drawBitmap(it, null, RectF(s * 0.11f, s * y, s * 0.225f, s * (y + 0.115f)), paint)
            }
            val long = time(app.ms)
            val wide = paint.lettering(s * 0.064f, p.faint, Face.regular).measureText(long)
            canvas.drawText(long, s * 0.89f - wide, s * (y + 0.056f), paint)
            canvas.fit(app.name, s * 0.265f, s * (y + 0.056f), s * 0.6f - wide, paint.lettering(s * 0.064f, p.text))
            paint.color = p.fill
            canvas.drawRoundRect(s * 0.265f, s * (y + 0.083f), s * 0.89f, s * (y + 0.107f), s, s, paint)
            paint.color = colours[i]
            canvas.drawRoundRect(s * 0.265f, s * (y + 0.083f), s * (0.265f + 0.625f * (app.ms.toFloat() / top[0].ms).coerceIn(0.05f, 1f)), s * (y + 0.107f), s, s, paint)
        }
    }
}

/** A flower that opens and closes to breathe with. A tap runs it for a minute. */
@SuppressLint("ViewConstructor")
class BreatheTile(context: Context) : Tile(context, 3_600_000) {
    private var started = 0L
    private var water: Shader? = null

    init {
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            started = if (started == 0L) System.currentTimeMillis() else 0L
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, was: Int, wasHigh: Int) {
        if (w > 0) water = RadialGradient(w / 2f, w * 0.43f, w * 0.75f, 0xFF17545C.toInt(), 0xFF05161B.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        paint.shader = water
        card(canvas, Color.WHITE)
        val t = System.currentTimeMillis() - started
        val on = started != 0L && t < 60_000
        if (!on) started = 0L
        // Four seconds in, four out.
        val open = if (on) (1 - cos(t / 4000.0 * PI)).toFloat() / 2 else 0.55f
        val x = s / 2
        val y = s * 0.43f
        val r = s * (0.05f + 0.1f * open)
        for (i in 0 until 6) {
            val a = i * PI / 3 + open * PI / 3
            paint.color = if (i % 2 == 0) 0xFF5AE0C8.toInt() else 0xFF4FB3E8.toInt()
            paint.alpha = 120
            canvas.drawCircle(x + (r * cos(a)).toFloat(), y + (r * sin(a)).toFloat(), r * 1.15f, paint)
        }
        val words = if (!on) "Breathe" else if ((t / 4000) % 2 == 0L) "In" else "Out"
        canvas.drawText(words, x, s * 0.89f, paint.lettering(s * 0.085f, Color.WHITE, align = Paint.Align.CENTER))
        contentDescription = "Breathe"
        if (on && isShown) postInvalidateOnAnimation()
    }
}

/** Days until something. */
@SuppressLint("ViewConstructor")
class CountdownTile(context: Context, private val title: String?, private val date: String?) : Tile(context, 60_000) {
    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        paint.shader = LinearGradient(0f, 0f, s * 0.6f, height.toFloat(), intArrayOf(0xFF4B3FE0.toInt(), 0xFFB04BD8.toInt(), 0xFFFF7E6B.toInt()), null, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        // A sun going down in the corner.
        inside(canvas) {
            paint.color = Color.WHITE
            for (r in listOf(0.52f, 0.38f, 0.24f)) {
                paint.alpha = 26
                canvas.drawCircle(s * 0.95f, height * 0.98f, s * r, paint)
            }
        }
        val left = days(date, LocalDate.now())
        val w = paint.lettering(s * 0.34f, Color.WHITE, Face.bold).measureText("$left")
        if (w > s * 0.78f) paint.textSize *= s * 0.78f / w
        canvas.drawText("$left", s * 0.1f, s * 0.38f, paint)
        paint.lettering(s * 0.085f, Color.WHITE).alpha = 215
        canvas.drawText(if (left == 0L) "it’s today" else if (left == 1L) "day until" else "days until", s * 0.115f, s * 0.76f, paint)
        canvas.fit(title ?: "New Year", s * 0.11f, s * 0.885f, s * 0.78f, paint.lettering(s * 0.11f, Color.WHITE))
        contentDescription = "Countdown"
    }

    companion object {
        /** From [today] to [date], yyyy-MM-dd, or to the next New Year without one. Past dates count as today. */
        fun days(date: String?, today: LocalDate): Long {
            val p = date?.split('-')?.mapNotNull { it.toLongOrNull() }.orEmpty()
            // A day that a month doesn't have runs on into the next one.
            val to = if (p.size == 3) LocalDate.of(p[0].toInt(), 1, 1).plusMonths(p[1] - 1).plusDays(p[2] - 1) else LocalDate.of(today.year + 1, 1, 1)
            return ChronoUnit.DAYS.between(today, to).coerceAtLeast(0)
        }
    }
}

/** A photo of your own. */
@SuppressLint("ViewConstructor")
class PhotoTile(context: Context, private val uri: String?) : Tile(context, 3_600_000) {
    private var picture = uri?.let { cache[it] }
    private var tried = false
    private var failed = false

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val p = picture
        if (p == null) {
            card(canvas, 0xFF2C2C2E.toInt())
            if (uri != null && !tried) {
                tried = true
                work.execute {
                    // Sharp enough to fill the widget from edge to edge.
                    val b = Fit.load(context, Uri.parse(uri)) { w, h -> minOf(w, h) / 900 }
                    post {
                        picture = b
                        if (b == null) failed = true else cache.put(uri, b)
                        invalidate()
                    }
                }
            }
            paint.lettering(minOf(s * 0.085f, 15 * unit), 0xB3FFFFFF.toInt(), align = Paint.Align.CENTER)
            if (uri == null || failed) canvas.drawText("Tap to add a photo", s / 2, height / 2f, paint)
        } else {
            val scale = maxOf(s / p.width, height.toFloat() / p.height)
            paint.shader = BitmapShader(p, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate((s - p.width * scale) / 2, (height - p.height * scale) / 2) })
            }
            card(canvas, Color.WHITE)
            paint.shader = null
        }
        contentDescription = "Photo"
    }

    private companion object {
        /** Kept so that redrawing the home screen doesn't make them flicker. */
        val cache = LruCache<String, Bitmap>(4)
    }
}

/** Torch, internet, sound and timer, one touch away. */
@SuppressLint("ViewConstructor")
class ControlsBar(context: Context, private val onPress: (String) -> Unit) : Bar(context) {
    private val camera = context.getSystemService(CameraManager::class.java)
    private var torch = false
    private val icons = listOf(R.drawable.ic_torch, R.drawable.ic_wifi, R.drawable.ic_sound, R.drawable.ic_timer).map { context.getDrawable(it)!!.mutate() }
    private val watch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) {
            torch = on
            invalidate()
        }
    }

    init {
        contentDescription = "Controls"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { camera?.registerTorchCallback(watch, handler) } catch (_: Exception) { }
    }

    override fun onDetachedFromWindow() {
        try { camera?.unregisterTorchCallback(watch) } catch (_: Exception) { }
        super.onDetachedFromWindow()
    }

    /** A narrow one has fewer. */
    private val count get() = (width / (50 * unit)).toInt().coerceIn(1, icons.size)
    private fun centre(i: Int) = width * (i + 0.5f) / count

    override fun onDraw(canvas: Canvas) {
        val p = Palette.of(context)
        card(canvas, p.card, p.low)
        val y = area.centerY()
        val r = minOf(area.height() * 0.33f, width * 0.38f / count)
        icons.take(count).forEachIndexed { i, d ->
            val lit = i == 0 && torch
            paint.color = if (lit) 0xFFFFD60A.toInt() else p.fill
            canvas.drawCircle(centre(i), y, r, paint)
            val s = (r * 0.52f).toInt()
            val x = centre(i).toInt()
            d.setBounds(x - s, y.toInt() - s, x + s, y.toInt() + s)
            d.setTint(if (lit) 0xFF1C1C1E.toInt() else p.text)
            d.draw(canvas)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        val i = (0 until count).minBy { abs(e.x - centre(it)) }
        if (hypot(e.x - centre(i), e.y - area.centerY()) > 44 * unit) return true
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (i == 0) toggle() else onPress(listOf("", "internet", "sound", "timer")[i])
        return true
    }

    private fun toggle() {
        try {
            val id = camera.cameraIdList.first { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            camera.setTorchMode(id, !torch)
        } catch (_: Exception) {
            // No flash, or the camera is in use.
        }
    }
}
