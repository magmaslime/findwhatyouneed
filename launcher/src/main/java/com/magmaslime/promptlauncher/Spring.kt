package com.magmaslime.promptlauncher

import android.animation.ValueAnimator
import android.view.Choreographer
import kotlin.math.PI
import kotlin.math.abs

/**
 * A value pulled towards a target like a weight on a spring. It can be grabbed or sent somewhere else
 * at any moment and keeps its speed, which is what makes motion feel continuous.
 *
 * [response] is roughly how long a move takes in seconds. [damping] 1 never overshoots; lower bounces.
 */
class Spring(
    start: Float,
    private val response: Float = 0.38f,
    private val damping: Float = 1f,
    private val onUpdate: (Float) -> Unit,
) : Choreographer.FrameCallback {
    var value = start
        private set
    var target = start
        private set
    var running = false
        private set
    private var velocity = 0f
    private var last = 0L
    private var onEnd: (() -> Unit)? = null

    fun animateTo(to: Float, startVelocity: Float = velocity, end: (() -> Unit)? = null) {
        target = to
        velocity = startVelocity
        onEnd = end
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finish()
            return
        }
        if (!running) {
            running = true
            last = 0
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Stops where it is, for example because a finger caught it. */
    fun stop() {
        running = false
        velocity = 0f
        onEnd = null
        Choreographer.getInstance().removeFrameCallback(this)
    }

    fun snapTo(to: Float) {
        stop()
        value = to
        target = to
        onUpdate(to)
    }

    /** Moves with a finger. Unlike [snapTo] the target stays, so callers can tell open from closed until release. */
    fun follow(to: Float) {
        stop()
        value = to
        onUpdate(to)
    }

    private fun finish() {
        running = false
        velocity = 0f
        value = target
        onUpdate(value)
        onEnd.also { onEnd = null }?.invoke()
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val elapsed = if (last == 0L) 1 / 120f else ((now - last) / 1e9f).coerceIn(0f, 1 / 20f)
        last = now
        val omega = (2 * PI / response).toFloat()
        // Small fixed steps give the same motion on 60 and 120 Hz screens.
        val steps = maxOf(1, (elapsed * 480).toInt())
        val dt = elapsed / steps
        repeat(steps) {
            velocity += (-omega * omega * (value - target) - 2 * damping * omega * velocity) * dt
            value += velocity * dt
        }
        if (abs(value - target) < 0.0005f && abs(velocity) < 0.01f) {
            finish()
            return
        }
        Choreographer.getInstance().postFrameCallback(this)
        onUpdate(value)
    }

    companion object {
        /** Resistance past the end of a range: moves less and less the further the finger pulls. */
        fun rubberBand(v: Float, min: Float, max: Float): Float {
            fun give(d: Float) = 0.3f * (1 - 1 / (d * 1.8f + 1)).coerceAtLeast(0f)
            return when {
                v < min -> min - give(min - v)
                v > max -> max + give(v - max)
                else -> v
            }
        }
    }
}
