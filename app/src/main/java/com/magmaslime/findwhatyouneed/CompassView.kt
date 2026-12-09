package com.magmaslime.findwhatyouneed

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Dark compass dial. The dial turns with real north; the red needle points at the target.
 * With no target, the needle spins around confused.
 */
class CompassView(context: Context) : View(context) {

    /** Where the top of the phone points, degrees clockwise from true north. */
    var heading = 0f
        set(value) {
            field = value
            kick()
        }

    /** Bearing to the target, degrees clockwise from true north. Null = still searching. */
    var bearing: Float? = null
        set(value) {
            field = value
            kick()
        }

    /** True while the needle lines up with where you're facing: the ring glows brighter. */
    var locked = false
        set(value) {
            if (field != value) {
                field = value
                kick()
            }
        }

    /** Drunk mode, 0 = steady, 1 = staggering. The needle sways this much. */
    var wobble = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            kick()
        }

    /**
     * Spin-the-bottle mode: the dial holds still (north up) and the needle only moves
     * when spun, then coasts to a stop on someone.
     */
    var bottleMode = false
        set(value) {
            if (field != value) {
                field = value
                bottleSpinning = false
                needleVel = 0f
                celebrateLeft = 0f
                kick()
            }
        }

    /** Called each time the spinning needle passes a 30° notch (for click sounds). */
    var onBottleNotch: (() -> Unit)? = null

    /** Called once when the spun needle comes to rest. */
    var onBottleStop: (() -> Unit)? = null

    val isBottleSpinning: Boolean
        get() = bottleSpinning

    private var bottleSpinning = false
    private var bottleFriction = 0.35f

    private var dial = 0f
    private var dialVel = 0f
    private var needle = 0f
    private var needleVel = 0f
    private var spinClock = 0f
    private var wobbleClock = 0f
    private var celebrateLeft = 0f
    private var lastFrameNs = 0L
    private var animating = false

    private var cx = 0f
    private var cy = 0f
    private var r = 0f

    private val red = Color.rgb(0xFF, 0x45, 0x3A)
    private val redDark = Color.rgb(0xC4, 0x27, 0x1F)
    private val tail = Color.rgb(0xE8, 0xEA, 0xEE)
    private val tailDark = Color.rgb(0xA9, 0xAD, 0xB5)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = red
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = red
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    fun shake() {
        needleVel += if (Random.nextBoolean()) 900f else -900f
        kick()
    }

    /** Spin the bottle: a hard random spin that slows down and stops. */
    fun spinBottle() {
        val speed = 1100f + Random.nextFloat() * 900f
        needleVel = if (Random.nextBoolean()) speed else -speed
        bottleFriction = 0.28f + Random.nextFloat() * 0.14f
        bottleSpinning = true
        kick()
    }

    /** Treasure found: the needle spins like crazy and the ring pulses for a few seconds. */
    fun celebrate() {
        celebrateLeft = 3f
        kick()
    }

    private fun kick() {
        if (!animating) {
            animating = true
            lastFrameNs = 0L
            postInvalidateOnAnimation()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animating = false
        kick()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = w / 2f
        cy = h / 2f
        r = min(w, h) * 0.42f
        facePaint.shader = RadialGradient(
            cx, cy - r * 0.35f, r * 1.25f,
            Color.rgb(0x20, 0x23, 0x29), Color.rgb(0x0B, 0x0C, 0x0F),
            Shader.TileMode.CLAMP
        )
        ringPaint.strokeWidth = r * 0.028f
        letterPaint.textSize = r * 0.11f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (r <= 0f) return
        step()

        // soft red glow outside the ring: brighter when locked on, pulsing when celebrating
        val glow = when {
            celebrateLeft > 0f -> 1.6f + 1.4f * sin(celebrateLeft * 14f)
            locked -> 2.6f
            else -> 1f
        }
        for (i in 3 downTo 1) {
            glowPaint.strokeWidth = r * 0.028f + i * r * 0.04f * (if (locked) 1.3f else 1f)
            glowPaint.alpha = ((14 + (3 - i) * 16) * glow).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r, glowPaint)
        }
        canvas.drawCircle(cx, cy, r, facePaint)
        ringPaint.strokeWidth = r * (if (locked) 0.04f else 0.028f)
        canvas.drawCircle(cx, cy, r, ringPaint)

        // dial: ticks and N/E/S/W, turning with real north
        canvas.save()
        canvas.rotate(dial, cx, cy)
        val outer = r * 0.90f
        for (i in 0 until 72) {
            val north = i == 0
            val cardinal = i % 18 == 0
            val major = i % 6 == 0
            val len = when {
                north -> r * 0.14f
                cardinal -> r * 0.10f
                major -> r * 0.075f
                else -> r * 0.04f
            }
            tickPaint.color = when {
                north -> red
                major -> Color.rgb(0xC9, 0xCD, 0xD4)
                else -> Color.rgb(0x4A, 0x4E, 0x57)
            }
            tickPaint.strokeWidth = if (major) r * 0.014f else r * 0.008f
            val a = Math.toRadians(i * 5.0)
            val s = sin(a).toFloat()
            val c = cos(a).toFloat()
            canvas.drawLine(
                cx + s * outer, cy - c * outer,
                cx + s * (outer - len), cy - c * (outer - len),
                tickPaint
            )
        }
        val letters = arrayOf("N", "E", "S", "W")
        for (k in 0 until 4) {
            canvas.save()
            canvas.rotate(k * 90f, cx, cy)
            letterPaint.color = if (k == 0) red else Color.rgb(0x8A, 0x8F, 0x98)
            canvas.drawText(letters[k], cx, cy - r * 0.62f + letterPaint.textSize * 0.36f, letterPaint)
            canvas.restore()
        }
        canvas.restore()

        // needle
        canvas.save()
        canvas.rotate(needle, cx, cy)
        val w = r * 0.055f
        val tip = r * 0.80f
        val back = r * 0.50f
        drawHalf(canvas, cy - tip, -w, redDark)
        drawHalf(canvas, cy - tip, w, red)
        drawHalf(canvas, cy + back, -w, tailDark)
        drawHalf(canvas, cy + back, w, tail)
        canvas.restore()

        fillPaint.color = tail
        canvas.drawCircle(cx, cy, r * 0.055f, fillPaint)
        fillPaint.color = Color.rgb(0x15, 0x17, 0x1C)
        canvas.drawCircle(cx, cy, r * 0.022f, fillPaint)

        if (animating) postInvalidateOnAnimation()
    }

    private fun drawHalf(canvas: Canvas, endY: Float, side: Float, color: Int) {
        path.reset()
        path.moveTo(cx, endY)
        path.lineTo(cx + side, cy)
        path.lineTo(cx, cy)
        path.close()
        fillPaint.color = color
        canvas.drawPath(path, fillPaint)
    }

    /** Spring physics so the needle swings and settles like a real one. */
    private fun step() {
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 1f / 60f else ((now - lastFrameNs) / 1e9f).coerceIn(0f, 0.05f)
        lastFrameNs = now

        val dialErr = angleDiff(if (bottleMode) 0f else -heading, dial)
        dialVel += (dialErr * 70f - dialVel * 15f) * dt
        dial = norm(dial + dialVel * dt)

        val b = bearing
        val needleSettled: Boolean
        if (bottleMode) {
            if (bottleSpinning) {
                val before = needle
                val speed = abs(needleVel)
                val slowed = (speed - (260f + bottleFriction * speed) * dt).coerceAtLeast(0f)
                needleVel = if (needleVel >= 0f) slowed else -slowed
                needle = norm(needle + needleVel * dt)
                if (((before / 30f).toInt()) != ((needle / 30f).toInt())) onBottleNotch?.invoke()
                if (slowed < 6f) {
                    needleVel = 0f
                    bottleSpinning = false
                    onBottleStop?.invoke()
                }
            }
            needleSettled = !bottleSpinning
        } else if (celebrateLeft > 0f) {
            celebrateLeft -= dt
            needleVel += (1100f - needleVel) * 4f * dt
            needle = norm(needle + needleVel * dt)
            needleSettled = false
        } else if (b == null) {
            spinClock += dt
            val wanted = 320f * sin(spinClock * 0.8f) + 170f * sin(spinClock * 2.9f + 1f)
            needleVel += (wanted - needleVel) * 3f * dt
            needle = norm(needle + needleVel * dt)
            needleSettled = false
        } else {
            // drunk mode: the target the needle chases sways from side to side
            wobbleClock += dt
            val sway = wobble * (20f * sin(wobbleClock * 1.3f) + 10f * sin(wobbleClock * 3.7f + 0.5f))
            val err = angleDiff(b - heading + sway, needle)
            needleVel += (err * 45f - needleVel * 6.5f) * dt
            needle = norm(needle + needleVel * dt)
            needleSettled = wobble <= 0f && abs(err) < 0.3f && abs(needleVel) < 1f
        }
        animating = !(needleSettled && abs(dialErr) < 0.3f && abs(dialVel) < 1f)
    }

    private fun angleDiff(target: Float, current: Float): Float {
        var d = (target - current) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    private fun norm(a: Float): Float = ((a % 360f) + 360f) % 360f
}
