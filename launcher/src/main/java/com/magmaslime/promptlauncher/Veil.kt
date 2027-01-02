package com.magmaslime.promptlauncher

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/** What a theme lays over the wallpaper: a colour at the top and one at the bottom. */
val Theme.veil: List<Int> get() = Color.parseColor(background).let { listOf(it, background2?.let(Color::parseColor) ?: it) }

/** Lays two such colours over everything on a canvas. */
fun Canvas.cover(veil: List<Int>, paint: Paint) {
    if (veil.all { Color.alpha(it) == 0 }) return
    paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), veil[0], veil[1], Shader.TileMode.CLAMP)
    drawPaint(paint)
}

/**
 * What is in front of our own live wallpaper: the colours of the home screen, and a blur while something is open there.
 * The wallpaper draws both itself. That way the lock screen turns dark together with the home screen, which has less to draw.
 * All of this happens on the main thread.
 */
object Veil {
    /** The live wallpaper, once it has something to show. */
    interface Wall {
        /** It is behind the home screen, and not only on the lock screen. */
        val behindHome: Boolean
        fun repaint()

        /** Its colours aren't what they were. */
        fun tell()
    }

    private val walls = LinkedHashSet<Wall>()
    private val paint = Paint()

    /** Told when a wallpaper comes that draws this, and when it goes. */
    var watch: (() -> Unit)? = null

    /** The colours of the home screen as it was last shown. Null until they are known. */
    private var home: List<Int>? = null

    /** The colours wanted, and the ones on the way there. */
    private var goal = listOf(0, 0)
    private var now = goal
    private var way: ValueAnimator? = null

    /** How blurred the picture is, in pixels. */
    var blur = 0
        private set

    /** Our home screen can be seen. */
    var used = false

    /** Another app is the home screen, and has nothing to do with these colours. */
    private var idle = false

    private fun prefs(c: Context) = c.getSharedPreferences("live", Context.MODE_PRIVATE)

    fun add(w: Wall) {
        if (walls.add(w)) watch?.invoke()
    }

    fun remove(w: Wall) {
        if (walls.remove(w)) watch?.invoke()
    }

    /** The home screen wants [veil] in front of the picture. False if there is no wallpaper that draws it, so it has to do that itself. */
    fun set(c: Context, veil: List<Int>, slowly: Boolean): Boolean {
        val there = walls.any { it.behindHome }
        if (veil != home) prefs(c).edit().putInt("top", veil[0]).putInt("bottom", veil[1]).apply()
        home = veil
        want(wanted(c, veil), slowly && there)
        return there
    }

    /** The clock may have asked for another screen since home was last seen. It changes once it is shown, and the lock screen is seen before that. */
    private fun wanted(c: Context, last: List<Int>) = (if (used) null else Store(c).coming()?.veil) ?: last

    /** Looks at what is wanted now, which is nothing at all if another app is the home screen. */
    fun look(c: Context) {
        val last = home ?: prefs(c).run { listOf(getInt("top", 0), getInt("bottom", 0)) }.also { home = it }
        want(wanted(c, last), slowly = false)
        val other = !used && c.homeApp().let { it != null && it != c.packageName && it != "android" }
        if (other == idle) return
        idle = other
        walls.forEach { it.repaint(); it.tell() }
    }

    private fun want(veil: List<Int>, slowly: Boolean) {
        if (veil == goal) return
        goal = veil
        way?.cancel()
        if (slowly) {
            val from = now
            val mix = ArgbEvaluator()
            way = ValueAnimator.ofFloat(0f, 1f).setDuration(450).apply {
                addUpdateListener { a -> show(veil.indices.map { mix.evaluate(a.animatedFraction, from[it], veil[it]) as Int }) }
                start()
            }
        } else show(veil)
        walls.forEach { it.tell() }
    }

    private fun show(veil: List<Int>) {
        now = veil
        walls.forEach { it.repaint() }
    }

    fun blur(pixels: Int) {
        if (pixels == blur) return
        blur = pixels
        walls.forEach { it.repaint() }
    }

    fun draw(c: Canvas) {
        if (!idle) c.cover(now, paint)
    }

    /** What is left of [colour] behind it. Only its brightness changes, never its tint. */
    fun over(colour: Int): Int {
        if (idle) return colour
        val (top, bottom) = goal.map {
            val grey = (Color.red(it) * 0.3f + Color.green(it) * 0.59f + Color.blue(it) * 0.11f).toInt()
            over(Color.argb(Color.alpha(it), grey, grey, grey), colour)
        }
        return over(Color.argb(128, Color.red(top), Color.green(top), Color.blue(top)), bottom)
    }
}
