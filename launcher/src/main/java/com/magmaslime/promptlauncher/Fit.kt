package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Finds what a picture is of, so that a wallpaper can be placed around the things on the home screen. */
object Fit {
    /** [box] is where the subject is, or null if the picture has no plain background to tell it from. */
    class Found(val color: Int, val box: Rect?)

    fun find(b: Bitmap): Found {
        val k = minOf(1f, 400f / maxOf(b.width, b.height))
        val w = maxOf(1, (b.width * k).toInt())
        val h = maxOf(1, (b.height * k).toInt())
        val px = IntArray(w * h).also { Bitmap.createScaledBitmap(b, w, h, true).getPixels(it, 0, w, 0, 0, w, h) }
        val edge = ((0 until w).flatMap { listOf(it, (h - 1) * w + it) } + (0 until h).flatMap { listOf(it * w, it * w + w - 1) }).map { px[it] }
        fun middle(part: (Int) -> Int) = edge.map(part).sorted()[edge.size / 2]
        val color = Color.rgb(middle(Color::red), middle(Color::green), middle(Color::blue))
        fun apart(c: Int) = abs(Color.red(c) - Color.red(color)) + abs(Color.green(c) - Color.green(color)) + abs(Color.blue(c) - Color.blue(color))
        if (edge.count { apart(it) < 40 } < edge.size * 0.6f) return Found(color, null)

        val across = IntArray(w)
        val down = IntArray(h)
        for (i in px.indices) if (apart(px[i]) > 90) {
            across[i % w]++
            down[i / w]++
        }
        // A stray dot is not part of the subject.
        val x = across.indices.filter { across[it] > 1 }
        val y = down.indices.filter { down[it] > 1 }
        if (x.isEmpty() || y.isEmpty()) return Found(color, null)
        fun full(v: Int, small: Int, big: Int) = (v * big / small.toFloat()).toInt()
        return Found(color, Rect(full(x.first(), w, b.width), full(y.first(), h, b.height), full(x.last() + 1, w, b.width), full(y.last() + 1, h, b.height)))
    }

    fun load(c: Context, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
            d.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 3000))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        } else c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    }
}

/** The picture behind a see-through copy of the home screen, to be dragged and pinched into place. */
@SuppressLint("ViewConstructor")
class FitView(context: Context, private val picture: Bitmap, private val found: Fit.Found, private val gap: RectF, private val front: Bitmap) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var scale = 1f
    private var left = 0f
    private var top = 0f
    private var lastX = 0f
    private var lastY = 0f

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val to = (scale * d.scaleFactor).coerceIn(0.05f, 20f)
            left = d.focusX - (d.focusX - left) * to / scale
            top = d.focusY - (d.focusY - top) * to / scale
            scale = to
            settle()
            return true
        }
    })

    init {
        val w = front.width.toFloat()
        val h = front.height.toFloat()
        val box = found.box
        if (box != null) {
            scale = minOf(gap.width() / box.width(), gap.height() / box.height())
            left = gap.centerX() - box.exactCenterX() * scale
            top = gap.centerY() - box.exactCenterY() * scale
        } else {
            scale = maxOf(w / picture.width, h / picture.height)
            left = (w - picture.width * scale) / 2
            top = (h - picture.height * scale) / 2
        }
    }

    /** A picture without a plain background can't be extended, so it must keep covering the screen. */
    private fun settle() {
        if (found.box == null) {
            val w = front.width.toFloat()
            val h = front.height.toFloat()
            scale = maxOf(scale, w / picture.width, h / picture.height)
            left = left.coerceIn(minOf(0f, w - picture.width * scale), 0f)
            top = top.coerceIn(minOf(0f, h - picture.height * scale), 0f)
        }
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        // The middle of all fingers; it jumps when one is added or lifted, which must not move the picture.
        val gone = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
        val on = (0 until e.pointerCount).filter { it != gone }
        val x = on.map { e.getX(it) }.average().toFloat()
        val y = on.map { e.getY(it) }.average().toFloat()
        if (e.actionMasked == MotionEvent.ACTION_MOVE) {
            left += x - lastX
            top += y - lastY
            settle()
        }
        lastX = x
        lastY = y
        return true
    }

    private fun wallpaper(canvas: Canvas) {
        canvas.drawColor(found.color)
        canvas.drawBitmap(picture, null, RectF(left, top, left + picture.width * scale, top + picture.height * scale), paint)
    }

    fun result(): Bitmap = Bitmap.createBitmap(front.width, front.height, Bitmap.Config.ARGB_8888).also { wallpaper(Canvas(it)) }

    override fun onDraw(canvas: Canvas) {
        wallpaper(canvas)
        canvas.drawBitmap(front, 0f, 0f, null)
    }
}

/** Covers the whole screen, bars included, so that what is seen is where things end up. */
class FitDialog(context: Context, picture: Bitmap, found: Fit.Found, gap: RectF, front: Bitmap, private val onSet: (Bitmap) -> Unit) :
    Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {
    val view = FitView(context, picture, found, gap, front)

    init {
        val unit = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * unit).toInt()
        fun button(words: String, back: Int, ink: Int, action: () -> Unit) = TextView(context).apply {
            text = words
            textSize = 16f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            gravity = Gravity.CENTER
            setTextColor(ink)
            setPadding(dp(22), 0, dp(22), 0)
            background = GradientDrawable().apply { setColor(back); cornerRadius = 24 * unit }
            setOnClickListener { action() }
        }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            background = GradientDrawable().apply { setColor(0xF21C1C1E.toInt()); cornerRadius = 28 * unit }
            addView(TextView(context).apply {
                text = "Drag to move, pinch to resize"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(0xFFAEAEB2.toInt())
                setPadding(0, 0, 0, dp(12))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(LinearLayout(context).apply {
                addView(button("Cancel", 0x2EFFFFFF, Color.WHITE) { dismiss() }, LinearLayout.LayoutParams(0, dp(48), 1f).also { it.marginEnd = dp(10) })
                addView(button("Set Wallpaper", Color.WHITE, 0xFF1C1C1E.toInt()) { onSet(view.result()); dismiss() }, LinearLayout.LayoutParams(0, dp(48), 1.4f))
            })
        }
        setContentView(FrameLayout(context).apply {
            addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).also { it.setMargins(dp(16), 0, dp(16), dp(28)) })
        })
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            setGravity(Gravity.TOP or Gravity.START)
            setLayout(front.width, front.height)
            if (Build.VERSION.SDK_INT >= 28) attributes = attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}
