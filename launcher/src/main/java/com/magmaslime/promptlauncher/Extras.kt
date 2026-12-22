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

private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
private val work = Executors.newSingleThreadExecutor { Thread(it).apply { priority = Thread.MIN_PRIORITY } }

/** Draws [words] left aligned, shortened to [room]. */
private fun Canvas.fit(words: String, x: Float, y: Float, room: Float, paint: Paint) {
    val s = if (paint.measureText(words) <= room) words else words.take(paint.breakText(words, true, room - paint.measureText("…"), null)).trimEnd() + "…"
    drawText(s, x, y, paint)
}

/** The day in a few lines: a greeting, what's next in the calendar, and the weather. */
@SuppressLint("ViewConstructor")
class BriefCard(context: Context) : Tile(context, 60_000) {
    private var next: String? = null
    private var after: String? = null
    private var asked = 0L
    private val unit = resources.displayMetrics.density

    init {
        Weather.attach(this)
    }

    private val allowed get() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun load() {
        val now = System.currentTimeMillis()
        if (!allowed || now - asked < 60_000) return
        asked = now
        work.execute {
            val found = try {
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath("$now").appendPath("${now + 7 * 86_400_000L}").build()
                val what = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY)
                context.contentResolver.query(uri, what, "visible=1", null, "begin ASC")?.use { c ->
                    generateSequence { if (c.moveToNext()) c else null }.take(2).map { line(it.getString(0).orEmpty(), it.getLong(1), it.getInt(2) == 1) }.toList()
                }
            } catch (_: Exception) {
                null
            }.orEmpty()
            post {
                next = found.getOrNull(0) ?: "Nothing planned this week"
                after = found.getOrNull(1)
                invalidate()
            }
        }
    }

    private fun line(title: String, at: Long, allDay: Boolean): String {
        val day = SimpleDateFormat("yyyyDDD", Locale.US).apply { if (allDay) timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date(at))
        val today = SimpleDateFormat("yyyyDDD", Locale.US).format(Date())
        val time = if (allDay) "" else DateFormat.getTimeFormat(context).format(Date(at))
        val name = if (day <= today) "" else SimpleDateFormat("EEE", Locale.getDefault()).format(Date(at))
        return listOf(name, time).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "Today" } + "  " + title
    }

    override fun onDraw(canvas: Canvas) {
        load()
        val w = width.toFloat()
        val h = height.toFloat()
        paint.color = 0xE61C1C1E.toInt()
        canvas.drawRoundRect(0f, 0f, w, h, 30 * unit, 30 * unit, paint)
        val pad = 22 * unit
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
        line(hello, 0.27f, 25f, Color.WHITE)
        val grey = 0xB3FFFFFF.toInt()
        line(if (allowed) next ?: "…" else "Tap to show your calendar", 0.5f, 16f, Color.WHITE)
        line(after ?: if (allowed) "" else "Your next events appear here", 0.65f, 14f, grey, Typeface.DEFAULT)
        val n = Weather.now
        line(if (n == null) "" else "${n.degrees}° ${n.words} in ${n.city}, high of ${n.high}°", 0.86f, 14f, 0xFF64D2FF.toInt())
        contentDescription = "Brief"
    }
}

/** Today's time on the phone and where it went. */
@SuppressLint("ViewConstructor")
class ScreenTimeTile(context: Context, private val usage: Usage, private val name: (String) -> String?) : Tile(context, 60_000) {
    private var today: List<Pair<String, Long>>? = null
    private var asked = 0L

    override fun onDraw(canvas: Canvas) {
        val now = System.currentTimeMillis()
        val open = usage.hasAccess()
        if (open && now - asked > 55_000) {
            asked = now
            work.execute {
                val t = usage.today(now).entries.mapNotNull { (id, ms) -> name(id)?.let { it to ms } }.sortedByDescending { it.second }
                post { today = t; invalidate() }
            }
        }
        card(canvas, 0xFF1C1C1E.toInt())
        val s = width.toFloat()
        fun text(words: String, size: Float, x: Float, y: Float, colour: Int, face: Typeface = medium) {
            paint.color = colour
            paint.typeface = face
            paint.textSize = s * size
            canvas.fit(words, s * x, s * y, s * (0.89f - x), paint)
        }
        val list = today
        text("Screen time", 0.08f, 0.11f, 0.18f, 0x99FFFFFF.toInt())
        if (!open) {
            text("Tap to allow", 0.1f, 0.11f, 0.38f, Color.WHITE)
            return
        }
        fun time(ms: Long) = (ms / 60_000).let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }
        text(time(list.orEmpty().sumOf { it.second }), 0.17f, 0.11f, 0.38f, Color.WHITE)
        val top = list.orEmpty().take(3)
        val most = top.firstOrNull()?.second ?: 1
        val colours = listOf(0xFF0A84FF.toInt(), 0xFF30D158.toInt(), 0xFFFF9F0A.toInt())
        top.forEachIndexed { i, (app, ms) ->
            val y = 0.52f + i * 0.155f
            text(app, 0.068f, 0.11f, y, 0xE6FFFFFF.toInt())
            paint.color = colours[i]
            canvas.drawRoundRect(s * 0.11f, s * (y + 0.028f), s * (0.11f + 0.78f * (ms.toFloat() / most).coerceIn(0.04f, 1f)), s * (y + 0.056f), s, s, paint)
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
        card(canvas, 0xFF07181C.toInt())
        val s = width.toFloat()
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
        paint.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), 0xFFFF5E62.toInt(), 0xFFFF9966.toInt(), Shader.TileMode.CLAMP)
        card(canvas, Color.WHITE)
        paint.shader = null
        val s = width.toFloat()
        val left = days(date, Calendar.getInstance())
        paint.color = Color.WHITE
        paint.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        paint.textSize = s * 0.38f
        val w = paint.measureText("$left")
        if (w > s * 0.78f) paint.textSize *= s * 0.78f / w
        canvas.drawText("$left", s * 0.1f, s * 0.48f, paint)
        paint.typeface = medium
        paint.textSize = s * 0.09f
        canvas.drawText(if (left == 0L) "it's today" else if (left == 1L) "day until" else "days until", s * 0.11f, s * 0.62f, paint)
        paint.textSize = s * 0.12f
        canvas.fit(title ?: "New Year", s * 0.11f, s * 0.85f, s * 0.78f, paint)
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

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val p = picture
        if (p == null) {
            card(canvas, 0xFF2C2C2E.toInt())
            if (uri != null && !tried) {
                tried = true
                work.execute {
                    val b = load(context, uri)
                    post { picture = b; cache[uri] = b; invalidate() }
                }
            }
            paint.color = 0xB3FFFFFF.toInt()
            paint.typeface = medium
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = s * 0.085f
            if (uri == null || tried) canvas.drawText(if (uri == null) "Tap to add a photo" else "", s / 2, height / 2f, paint)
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
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try { camera?.registerTorchCallback(watch, handler) } catch (_: Exception) { }
    }

    override fun onDetachedFromWindow() {
        try { camera?.unregisterTorchCallback(watch) } catch (_: Exception) { }
        super.onDetachedFromWindow()
    }

    private fun centre(i: Int) = width * (i + 0.5f) / 4

    override fun onDraw(canvas: Canvas) {
        val h = minOf(height.toFloat(), 88 * unit)
        val y = height / 2f
        paint.color = 0xE61C1C1E.toInt()
        canvas.drawRoundRect(0f, y - h / 2, width.toFloat(), y + h / 2, 30 * unit, 30 * unit, paint)
        val r = h * 0.33f
        icons.forEachIndexed { i, d ->
            val lit = i == 0 && torch
            paint.color = if (lit) Color.WHITE else 0x2EFFFFFF
            canvas.drawCircle(centre(i), y, r, paint)
            val s = (r * 0.48f).toInt()
            val x = centre(i).toInt()
            d.setBounds(x - s, y.toInt() - s, x + s, y.toInt() + s)
            d.setTint(if (lit) 0xFF1C1C1E.toInt() else Color.WHITE)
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
