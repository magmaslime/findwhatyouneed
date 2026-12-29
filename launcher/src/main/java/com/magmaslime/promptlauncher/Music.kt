package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.text.TextPaint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * What is playing, with buttons. Gone from sight while nothing is, unless [always].
 * Android lets the notification badges' permission cover this too.
 */
@SuppressLint("ViewConstructor")
class MusicCard(context: Context, private val always: Boolean, private val onOpen: (String) -> Unit) : View(context) {
    private val unit = resources.displayMetrics.density
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private var player: MediaController? = null
    private var art: Bitmap? = null
    private var tint = 0xFF1C1C1E.toInt()
    private val card = RectF()
    private val medium get() = Face.medium

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val changes = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(s: PlaybackState?) = look()
        override fun onMetadataChanged(m: MediaMetadata?) = look()
        override fun onSessionDestroyed() = find()
    }
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            if (playing) postDelayed(this, 1000)
        }
    }
    private val playing get() = player?.playbackState?.state == PlaybackState.STATE_PLAYING

    init {
        contentDescription = "Now playing"
        look()
    }

    private fun find() = try {
        follow(manager.getActiveSessions(ComponentName(context, Badges::class.java)))
    } catch (_: SecurityException) {
        follow(emptyList())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            manager.addOnActiveSessionsChangedListener(sessions, ComponentName(context, Badges::class.java))
        } catch (_: SecurityException) {
            // Not allowed yet; the home screen redraws this after a visit to Settings.
        }
        find()
    }

    override fun onDetachedFromWindow() {
        manager.removeOnActiveSessionsChangedListener(sessions)
        player?.unregisterCallback(changes)
        player = null
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        removeCallbacks(tick)
        if (visible) tick.run()
    }

    private fun follow(all: List<MediaController>) {
        val best = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull { it.metadata != null }
        player?.unregisterCallback(changes)
        player = best
        best?.registerCallback(changes)
        look()
    }

    private fun look() {
        val m = player?.metadata
        show(m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART))
        // Out of sight, but still in its place on the grid.
        visibility = if (always || m?.getString(MediaMetadata.METADATA_KEY_TITLE) != null) VISIBLE else INVISIBLE
        removeCallbacks(tick)
        tick.run()
    }

    private fun show(new: Bitmap?) {
        art = new
        // The card takes on the cover's own colour, darkened so white text reads on it.
        val c = try {
            new?.let { Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0) }
        } catch (_: Exception) {
            null
        }
        tint = if (c == null) 0xFF1C1C1E.toInt() else {
            val hsv = FloatArray(3).also { Color.colorToHSV(c, it) }
            hsv[2] = hsv[2].coerceIn(0.16f, 0.36f)
            Color.HSVToColor(hsv)
        }
    }

    init {
        lift { val h = minOf(height, (88 * unit).toInt()); it.set(0, (height - h) / 2, width, (height + h) / 2) }
    }

    private fun button(i: Int) = card.right - unit * (24 + 44 * (2 - i))

    override fun onDraw(canvas: Canvas) {
        val h = minOf(height.toFloat(), 88 * unit)
        val top = (height - h) / 2
        card.set(0f, top, width.toFloat(), top + h)
        paint.color = tint
        val hsv = FloatArray(3).also { Color.colorToHSV(tint, it) }.also { it[2] = minOf(1f, it[2] * 1.45f) }
        paint.shader = LinearGradient(0f, card.top, card.right, card.bottom, Color.HSVToColor(hsv), tint, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(card, context.corner(h), context.corner(h), paint)
        paint.shader = null
        canvas.rim(card.left, card.top, card.right, card.bottom, context.corner(h), unit)

        val pad = 12 * unit
        val side = h - 2 * pad
        val square = RectF(pad, top + pad, pad + side, top + pad + side)
        val cover = art
        if (cover == null) {
            paint.color = 0x26FFFFFF
            canvas.drawRoundRect(square, 17 * unit, 17 * unit, paint)
            paint.color = Color.WHITE
            paint.textAlign = Paint.Align.CENTER
            paint.textSize = side * 0.5f
            canvas.drawText("♪", square.centerX(), square.centerY() + side * 0.17f, paint)
        } else {
            val scale = side / minOf(cover.width, cover.height)
            paint.color = Color.WHITE
            paint.shader = BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(square.centerX() - cover.width * scale / 2, square.centerY() - cover.height * scale / 2)
                })
            }
            canvas.drawRoundRect(square, 17 * unit, 17 * unit, paint)
            paint.shader = null
        }

        val m = player?.metadata
        val left = square.right + pad
        val room = button(0) - 22 * unit - left
        paint.textAlign = Paint.Align.LEFT
        fun line(words: String, size: Float, y: Float, face: Typeface, colour: Int) {
            paint.typeface = face
            paint.color = colour
            paint.textSize = size * unit
            val fits = if (paint.measureText(words) <= room) words
            else words.take(paint.breakText(words, true, room - paint.measureText("…"), null)).trimEnd() + "…"
            canvas.drawText(fits, left, y, paint)
        }
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        line(title ?: "Nothing playing", 15.5f, top + h * 0.4f, medium, Color.WHITE)
        line(if (title == null) "Shows up with music" else m.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(), 13f, top + h * 0.61f, Face.regular, 0xB3FFFFFF.toInt())

        val s = player?.playbackState
        val length = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        if (s != null && length > 0) {
            val at = s.position + if (playing) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0
            val y = top + h * 0.77f
            paint.color = 0x33FFFFFF
            canvas.drawRoundRect(left, y, left + room, y + 3 * unit, 2 * unit, 2 * unit, paint)
            paint.color = Color.WHITE
            canvas.drawRoundRect(left, y, left + room * (at / length.toFloat()).coerceIn(0f, 1f), y + 3 * unit, 2 * unit, 2 * unit, paint)
        }

        paint.color = Color.WHITE
        val y = card.centerY()
        skip(canvas, button(0), y, -1f)
        val x = button(1)
        if (playing) {
            canvas.drawRoundRect(x - 8 * unit, y - 10 * unit, x - 2.5f * unit, y + 10 * unit, 1.5f * unit, 1.5f * unit, paint)
            canvas.drawRoundRect(x + 2.5f * unit, y - 10 * unit, x + 8 * unit, y + 10 * unit, 1.5f * unit, 1.5f * unit, paint)
        } else triangle(canvas, x - 7 * unit, y, 17 * unit, 11 * unit)
        skip(canvas, button(2), y, 1f)
    }

    private fun triangle(canvas: Canvas, x: Float, y: Float, w: Float, half: Float) = canvas.drawPath(Path().apply {
        moveTo(x, y - half)
        lineTo(x + w, y)
        lineTo(x, y + half)
        close()
    }, paint)

    private fun skip(canvas: Canvas, x: Float, y: Float, way: Float) {
        triangle(canvas, x - 10 * unit * way, y, 10 * unit * way, 7 * unit)
        triangle(canvas, x, y, 10 * unit * way, 7 * unit)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val p = player ?: return false
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            val c = p.transportControls
            when {
                e.x < button(0) - 22 * unit -> onOpen(p.packageName)
                e.x < button(1) - 22 * unit -> c.skipToPrevious()
                e.x < button(2) - 22 * unit -> if (playing) c.pause() else c.play()
                else -> c.skipToNext()
            }
        }
        return true
    }
}
