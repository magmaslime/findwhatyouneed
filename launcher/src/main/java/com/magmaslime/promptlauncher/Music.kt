package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent

/**
 * What is playing, with buttons. Gone from sight while nothing is, unless [always].
 * Android lets the notification badges' permission cover this too.
 */
@SuppressLint("ViewConstructor")
class MusicCard(context: Context, private val always: Boolean, private val onOpen: (String) -> Unit) : Bar(context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(context, Badges::class.java)

    /** What plays, and what it last said about itself. Asking again means asking another app, so that isn't done while drawing. */
    private var player: MediaController? = null
    private var song: MediaMetadata? = null
    private var state: PlaybackState? = null
    private val title get() = song?.getString(MediaMetadata.METADATA_KEY_TITLE)
    private val playing get() = state?.state == PlaybackState.STATE_PLAYING

    private var art: Bitmap? = null
    private var tint = 0
    private var light = 0
    private val square = RectF()
    private val shape = Path()

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val changes = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(s: PlaybackState?) {
            state = s
            show()
        }

        override fun onMetadataChanged(m: MediaMetadata?) {
            song = m
            show()
        }

        override fun onSessionDestroyed() = find()
    }

    /** The bar under the title moves on every second, as long as someone can see it. */
    private var seen = false
    private val tick = object : Runnable {
        override fun run() {
            removeCallbacks(this)
            if (!seen) return
            invalidate()
            if (playing) postDelayed(this, 1000)
        }
    }

    init {
        contentDescription = "Now playing"
        paint(null)
        show()
    }

    private fun find() = try {
        follow(manager.getActiveSessions(listener))
    } catch (_: SecurityException) {
        follow(emptyList())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            manager.addOnActiveSessionsChangedListener(sessions, listener)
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
        seen = visible
        tick.run()
    }

    private fun follow(all: List<MediaController>) {
        player?.unregisterCallback(changes)
        player = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull { it.metadata != null }
        player?.registerCallback(changes)
        song = player?.metadata
        state = player?.playbackState
        show()
    }

    private fun show() {
        val cover = song?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: song?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        if (cover !== art) {
            art = cover
            paint(cover)
        }
        // Out of sight, but still in its place on the grid.
        visibility = if (always || title != null) VISIBLE else INVISIBLE
        tick.run()
    }

    /** The card takes on the [cover]'s own colour, darkened so white text reads on it. */
    private fun paint(cover: Bitmap?) {
        val c = try {
            cover?.let { Bitmap.createScaledBitmap(it, 1, 1, true).getPixel(0, 0) }
        } catch (_: Exception) {
            null
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(c ?: 0xFF1C1C1E.toInt(), hsv)
        if (c != null) hsv[2] = hsv[2].coerceIn(0.16f, 0.36f)
        tint = Color.HSVToColor(hsv)
        hsv[2] = minOf(1f, hsv[2] * 1.45f)
        light = Color.HSVToColor(hsv)
    }

    private fun button(i: Int) = area.right - unit * (24 + 44 * (2 - i))

    /** A narrow card goes without the button back, and one as small as an icon without any. */
    private val first get() = if (width > 290 * unit) 0 else if (width > 165 * unit) 1 else 3

    override fun onDraw(canvas: Canvas) {
        card(canvas, light, tint, slant = true)
        val pad = 12 * unit
        val y = area.centerY()
        val side = minOf(area.width(), area.height()) - 2 * pad
        square.set(0f, y - side / 2, side, y + side / 2)
        square.offsetTo(if (first > 2) (area.width() - side) / 2 else pad, square.top)
        val cover = art
        if (cover == null) {
            paint.color = 0x26FFFFFF
            canvas.drawRoundRect(square, 17 * unit, 17 * unit, paint)
            canvas.drawText("♪", square.centerX(), square.centerY() + side * 0.17f, paint.lettering(side * 0.5f, Color.WHITE, align = Paint.Align.CENTER))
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

        if (first > 2) return
        val left = square.right + pad
        val room = button(first) - 22 * unit - left
        if (room > 40 * unit) words(canvas, left, room)
        paint.color = Color.WHITE
        if (first == 0) skip(canvas, button(0), y, -1f)
        val x = button(1)
        if (playing) {
            canvas.drawRoundRect(x - 8 * unit, y - 10 * unit, x - 2.5f * unit, y + 10 * unit, 1.5f * unit, 1.5f * unit, paint)
            canvas.drawRoundRect(x + 2.5f * unit, y - 10 * unit, x + 8 * unit, y + 10 * unit, 1.5f * unit, 1.5f * unit, paint)
        } else triangle(canvas, x - 7 * unit, y, 17 * unit, 11 * unit)
        skip(canvas, button(2), y, 1f)
    }

    /** What is playing, who by, and how far it is. */
    private fun words(canvas: Canvas, left: Float, room: Float) {
        val top = area.top
        val h = area.height()
        val low = h < 60 * unit
        canvas.fit(title ?: "Nothing playing", left, if (low) area.centerY() + 5.5f * unit else top + h * 0.4f, room, paint.lettering(15.5f * unit, Color.WHITE))
        val by = if (title == null) "Shows up with music" else song?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        if (!low) canvas.fit(by, left, top + h * 0.61f, room, paint.lettering(13 * unit, 0xB3FFFFFF.toInt(), Face.regular))
        val length = song?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        val s = state
        if (s != null && length > 0) {
            val at = s.position + if (playing) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0
            val y = top + h * 0.77f
            paint.color = 0x33FFFFFF
            canvas.drawRoundRect(left, y, left + room, y + 3 * unit, 2 * unit, 2 * unit, paint)
            paint.color = Color.WHITE
            canvas.drawRoundRect(left, y, left + room * (at / length.toFloat()).coerceIn(0f, 1f), y + 3 * unit, 2 * unit, 2 * unit, paint)
        }
    }

    private fun triangle(canvas: Canvas, x: Float, y: Float, w: Float, half: Float) {
        shape.rewind()
        shape.moveTo(x, y - half)
        shape.lineTo(x + w, y)
        shape.lineTo(x, y + half)
        shape.close()
        canvas.drawPath(shape, paint)
    }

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
                e.x < button(first) - 22 * unit -> onOpen(p.packageName)
                e.x < button(1) - 22 * unit -> c.skipToPrevious()
                e.x < button(2) - 22 * unit -> if (playing) c.pause() else c.play()
                else -> c.skipToNext()
            }
        }
        return true
    }
}
