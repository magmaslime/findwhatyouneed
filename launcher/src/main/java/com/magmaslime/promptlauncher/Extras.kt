package com.magmaslime.promptlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val medium get() = Face.medium
private val work = Executors.newSingleThreadExecutor { Thread(it).apply { priority = Thread.MIN_PRIORITY } }

/** The day in a few lines: a greeting, what's next in the calendar, and the weather. */
@SuppressLint("ViewConstructor")
class BriefCard(context: Context) : Tile(context, 60_000) {
    private val unit = resources.displayMetrics.density

    init {
        Weather.attach(this)
        Agenda.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        Agenda.refresh(context)
        val p = Palette.of(context)
        val allowed = Agenda.allowed(context)
        val now = java.time.LocalDateTime.now()
        val lines = Agenda.coming(Agenda.events, now).take(2).map { (d, e) -> "${e.title}, ${Agenda.time(context, d, e, now)}" }
        val w = width.toFloat()
        val h = height.toFloat()
        card(canvas, p.card, p.low)
        val pad = 16 * unit
        fun line(words: String, part: Float, size: Float, colour: Int, face: Typeface = medium) {
            paint.color = colour
            paint.typeface = face
            paint.textSize = minOf(size * unit, h * size / 170)
            canvas.fit(words, pad, h * part, w - 2 * pad, paint)
        }
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hello = when (hour) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            in 18..22 -> "Good evening"
            else -> "Still up?"
        }
        line(hello, 0.27f, 25f, p.text)
        line(if (allowed) lines.getOrNull(0) ?: if (Agenda.loaded) "Nothing planned for the next week" else "" else "Tap to show your calendar", 0.5f, 16f, p.text)
        line(lines.getOrNull(1) ?: if (allowed) "" else "Your next events appear here", 0.65f, 14f, p.faint, Face.regular)
        val n = Weather.now
        line(if (n == null) "" else "${n.degrees}° ${n.words}. ${n.rain(context) ?: "High of ${n.high}°"}", 0.86f, 14f, p.faint)
        contentDescription = "Brief"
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
        fun text(words: String, size: Float, x: Float, y: Float, colour: Int, face: Typeface = medium) {
            paint.color = colour
            paint.typeface = face
            paint.textSize = s * size
            canvas.fit(words, s * x, s * y, s * (0.89f - x), paint)
        }
        val list = today
        text("Screen time", 0.08f, 0.11f, 0.18f, p.faint)
        if (!open) {
            text("Tap to allow", 0.1f, 0.11f, 0.38f, p.text)
            return
        }
        fun time(ms: Long) = (ms / 60_000).let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }
        val total = list.orEmpty().sumOf { it.ms }
        if (list == null) return
        text(time(total), 0.17f, 0.11f, 0.36f, p.text, Face.bold)
        val top = list.orEmpty().filter { it.ms >= 60_000 }.take(3)
        if (top.isEmpty()) {
            text("Nothing yet today", 0.075f, 0.11f, 0.87f, p.faint)
            return
        }
        val most = top.firstOrNull()?.ms ?: 1
        val colours = listOf(0xFF0A84FF.toInt(), 0xFF30D158.toInt(), 0xFFFF9F0A.toInt())
        top.forEachIndexed { i, app ->
            val y = 0.47f + i * 0.155f
            app.icon?.let {
                paint.color = Color.WHITE
                paint.isFilterBitmap = true
                canvas.drawBitmap(it, null, RectF(s * 0.11f, s * y, s * 0.225f, s * (y + 0.115f)), paint)
            }
            paint.typeface = Face.regular
            paint.textSize = s * 0.064f
            val long = time(app.ms)
            val wide = paint.measureText(long)
            paint.color = p.faint
            canvas.drawText(long, s * 0.89f - wide, s * (y + 0.056f), paint)
            paint.color = p.text
            paint.typeface = medium
            canvas.fit(app.name, s * 0.265f, s * (y + 0.056f), s * 0.6f - wide, paint)
            paint.color = p.fill
            canvas.drawRoundRect(s * 0.265f, s * (y + 0.083f), s * 0.89f, s * (y + 0.107f), s, s, paint)
            paint.color = colours[i]
            canvas.drawRoundRect(s * 0.265f, s * (y + 0.083f), s * (0.265f + 0.625f * (app.ms.toFloat() / most).coerceIn(0.05f, 1f)), s * (y + 0.107f), s, s, paint)
        }
    }
}

/** A flower that opens and closes to breathe with. A tap runs it for a minute. */
@SuppressLint("ViewConstructor")
class BreatheTile(context: Context) : Tile(context, 3_600_000) {
    private var started = 0L

    init {
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            started = if (started == 0L) System.currentTimeMillis() else 0L
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        paint.shader = RadialGradient(s / 2, s * 0.43f, s * 0.75f, 0xFF17545C.toInt(), 0xFF05161B.toInt(), Shader.TileMode.CLAMP)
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
        paint.color = Color.WHITE
        paint.typeface = medium
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = s * 0.085f
        canvas.drawText(if (!on) "Breathe" else if ((t / 4000) % 2 == 0L) "In" else "Out", x, s * 0.89f, paint)
        contentDescription = "Breathe"
        if (on && isShown) postInvalidateOnAnimation()
    }
}

/** Days until something. */
@SuppressLint("ViewConstructor")
class CountdownTile(context: Context, private val title: String?, private val date: String?) : Tile(context, 60_000) {
    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        paint.shader = android.graphics.LinearGradient(0f, 0f, s * 0.6f, height.toFloat(), intArrayOf(0xFF4B3FE0.toInt(), 0xFFB04BD8.toInt(), 0xFFFF7E6B.toInt()), null, Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        // A sun going down in the corner.
        inside(canvas) {
            paint.color = Color.WHITE
            for (r in listOf(0.52f, 0.38f, 0.24f)) {
                paint.alpha = 26
                canvas.drawCircle(s * 0.95f, height * 0.98f, s * r, paint)
            }
        }
        val left = days(date, Calendar.getInstance())
        paint.color = Color.WHITE
        paint.typeface = Face.bold
        paint.textSize = s * 0.34f
        val w = paint.measureText("$left")
        if (w > s * 0.78f) paint.textSize *= s * 0.78f / w
        canvas.drawText("$left", s * 0.1f, s * 0.38f, paint)
        paint.typeface = medium
        paint.textSize = s * 0.085f
        paint.alpha = 215
        canvas.drawText(if (left == 0L) "it's today" else if (left == 1L) "day until" else "days until", s * 0.115f, s * 0.76f, paint)
        paint.alpha = 255
        paint.textSize = s * 0.11f
        canvas.fit(title ?: "New Year", s * 0.11f, s * 0.885f, s * 0.78f, paint)
        contentDescription = "Countdown"
    }

    companion object {
        /** From [now] to [date], yyyy-MM-dd, or to the next New Year without one. Past dates count as today. */
        fun days(date: String?, now: Calendar): Long {
            val to = Calendar.getInstance().apply { clear() }
            val p = date?.split('-')?.mapNotNull { it.toIntOrNull() }
            if (p?.size == 3) to.set(p[0], p[1] - 1, p[2], 12, 0) else to.set(now.get(Calendar.YEAR) + 1, 0, 1, 12, 0)
            val from = (now.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
            // Noon to noon, rounded, so clock changes don't cost a day.
            return Math.round((to.timeInMillis - from.timeInMillis) / 86_400_000.0).coerceAtLeast(0)
        }
    }
}

/** A photo of your own. */
@SuppressLint("ViewConstructor")
class PhotoTile(context: Context, private val uri: String?) : Tile(context, 3_600_000) {
    private var picture: Bitmap? = cache[uri]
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
                    val b = load(context, uri)
                    post { picture = b; cache[uri] = b; failed = b == null; invalidate() }
                }
            }
            paint.color = 0xB3FFFFFF.toInt()
            paint.typeface = medium
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = s * 0.085f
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
        val cache = HashMap<String?, Bitmap?>()

        fun load(c: Context, uri: String): Bitmap? = try {
            val u = Uri.parse(uri)
            if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, u)) { d, info, _ ->
                d.setTargetSampleSize(maxOf(1, minOf(info.size.width, info.size.height) / 900))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            } else c.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }) }
        } catch (_: Exception) {
            null
        }
    }
}

/** Torch, internet, sound and timer, one touch away. */
@SuppressLint("ViewConstructor")
class ControlsBar(context: Context, private val onPress: (String) -> Unit) : View(context) {
    private val unit = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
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
        lift { bar(it) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { camera?.registerTorchCallback(watch, handler) } catch (_: Exception) { }
    }

    override fun onDetachedFromWindow() {
        try { camera?.unregisterTorchCallback(watch) } catch (_: Exception) { }
        super.onDetachedFromWindow()
    }

    private fun bar(r: Rect) {
        val h = minOf(height.toFloat(), 88 * unit).toInt()
        r.set(0, (height - h) / 2, width, (height + h) / 2)
    }

    private fun centre(i: Int) = width * (i + 0.5f) / 4

    override fun onDraw(canvas: Canvas) {
        val h = minOf(height.toFloat(), 88 * unit)
        val y = height / 2f
        val p = Palette.of(context)
        val corner = context.corner(h)
        paint.color = p.card
        paint.shader = android.graphics.LinearGradient(0f, y - h / 2, 0f, y + h / 2, p.card, p.low, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, corner, corner, paint)
        paint.shader = null
        canvas.rim(0f, y - h / 2, width.toFloat(), y + h / 2, corner, unit)
        val r = h * 0.33f
        icons.forEachIndexed { i, d ->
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
        val i = (0..3).firstOrNull { hypot(e.x - centre(it), e.y - height / 2f) < 44 * unit } ?: return true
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
