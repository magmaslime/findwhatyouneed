package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.roundToInt

/** What frame times say about how smooth things look. */
object Smooth {
    /** [dropped] and [late] are percentages; [worst] is the longest wait for a frame in milliseconds. */
    class Report(val fps: Int, val hz: Int, val best: Int, val dropped: Int, val late: Int, val worst: Int, val verdict: String, val advice: String)

    /** [gaps] are the times between frames while something moved, [late] of [drawn] frames missed their deadline. */
    fun report(gaps: List<Long>, late: Int, drawn: Int, hz: Float, best: Float): Report? {
        if (gaps.size < 20) return null
        val one = 1e9 / hz
        val skipped = gaps.sumOf { ((it / one).roundToInt() - 1).coerceAtLeast(0) }
        val dropped = skipped * 100 / (gaps.size + skipped)
        val slow = if (drawn == 0) 0 else late * 100 / drawn
        val fps = (gaps.size * 1e9 / gaps.sum()).roundToInt()
        // Every frame taking two turns is a limit set by the phone, not a launcher that can't keep up.
        val held = gaps.sorted()[gaps.size / 2] / one in 1.5..4.5 && slow < 20
        val settings = "Look in Settings → Display → Motion smoothness, and turn off power saving."
        val (verdict, advice) = when {
            hz < best - 5 -> "Screen is at ${hz.roundToInt()} Hz, not ${best.roundToInt()}" to settings
            held -> "The phone limits this to $fps fps" to settings
            dropped <= 3 && slow <= 5 -> "Smooth" to "Now swipe around yourself. The numbers keep up."
            dropped <= 10 && slow <= 15 -> "Mostly smooth" to "A few frames came late. Tap Copy and send the numbers to Claude."
            else -> "Dropping frames" to "Tap Copy and send the numbers to Claude."
        }
        return Report(fps, hz.roundToInt(), best.roundToInt(), dropped, slow, (gaps.max() / 1e6).roundToInt(), verdict, advice)
    }
}

/** Sits at the top and measures. Only frames in which [position] changed count, since a still screen has nothing to draw. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class Meter(private val activity: Activity, private val position: () -> Float, private val again: () -> Unit, onClose: () -> Unit) :
    LinearLayout(activity), Choreographer.FrameCallback, Window.OnFrameMetricsAvailableListener {
    private val gaps = ArrayDeque<Long>()
    private var drawn = 0
    private var late = 0
    private var last = 0L
    private var was = position()
    private var moving = false
    private var shown = 0L
    private var hz = 60f
    private var testing = false
    var report: Smooth.Report? = null
        private set

    private val rate = context.words("", 30f, face = Face.bold)
    private val facts = context.words("", 13f, 0xFFAEAEB2.toInt(), Face.medium)
    private val verdict = context.words("", 16f, face = Face.medium)
    private val advice = context.words("", 13f, 0xFFAEAEB2.toInt())
    private val graph = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val one = 1e9f / hz
            val step = width / BARS.toFloat()
            gaps.takeLast(BARS).forEachIndexed { i, g ->
                val turns = g / one
                paint.color = if (turns < 1.5f) 0xFF30D158.toInt() else if (turns < 2.5f) 0xFFFF9F0A.toInt() else Dark.RED
                val h = height * (turns / 4).coerceIn(0.08f, 1f)
                canvas.drawRoundRect(i * step, height - h, i * step + step * 0.7f, height.toFloat(), step, step, paint)
            }
        }
    }

    init {
        orientation = VERTICAL
        contentDescription = "Smoothness check"
        isClickable = true
        setPadding(dp(18), dp(14), dp(18), dp(14))
        background = rounded(0xFF1C1C1E.toInt(), 28 * unit).apply { setStroke(maxOf(1, dp(1) / 2), 0x33FFFFFF) }
        fun button(name: String, action: () -> Unit) = context.words(name, 14f, face = Face.medium).apply {
            gravity = Gravity.CENTER
            background = rounded(0x26FFFFFF, 18 * unit)
            setOnClickListener { action() }
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply { orientation = VERTICAL; addView(rate); addView(facts) }, LayoutParams(0, WRAP_CONTENT, 1.25f))
            addView(graph, LayoutParams(0, dp(48), 1f))
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        addView(verdict, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(8) })
        addView(advice, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(2) })
        addView(LinearLayout(context).apply {
            fun side() = LayoutParams(0, dp(36), 1f)
            addView(button("Test again") { again() }, side().also { it.marginEnd = dp(8) })
            addView(button("Copy") { copy() }, side().also { it.marginEnd = dp(8) })
            addView(button("Close", onClose), side())
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.topMargin = dp(12) })
    }

    fun begin() {
        testing = true
        clear()
        verdict.text = "Testing…"
        advice.text = "Hands off for a few seconds."
        rate.text = "–"
        facts.text = "Moving pages by itself"
    }

    /** Leaves out what was measured so far, such as the moment the screen needs to speed up. */
    fun clear() {
        gaps.clear()
        drawn = 0
        late = 0
        last = 0
    }

    fun done() {
        testing = false
        show()
    }

    private fun show() {
        graph.invalidate()
        val r = Smooth.report(gaps.toList(), late, drawn, hz, best()) ?: return
        report = r
        rate.text = "${r.fps} fps"
        facts.text = "${r.hz} Hz screen · ${r.dropped}% dropped"
        if (testing) return
        verdict.text = r.verdict
        advice.text = r.advice
    }

    private fun copy() {
        val r = report ?: return
        val words = "Prompt Launcher smoothness: ${r.verdict}. ${r.fps} fps on a ${r.hz} Hz screen (can do ${r.best}), ${r.dropped}% dropped, ${r.late}% late, worst ${r.worst} ms. ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}."
        activity.toClipboard("Smoothness", words)
        advice.text = "Copied."
    }

    @Suppress("DEPRECATION")
    private fun screen() = activity.windowManager.defaultDisplay
    private fun best() = screen().let { d -> d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth }.maxOfOrNull { it.refreshRate } ?: hz }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Choreographer.getInstance().postFrameCallback(this)
        try { activity.window.addOnFrameMetricsAvailableListener(this, Handler(Looper.getMainLooper())) } catch (_: Exception) { }
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this)
        try { activity.window.removeOnFrameMetricsAvailableListener(this) } catch (_: Exception) { }
        super.onDetachedFromWindow()
    }

    override fun doFrame(now: Long) {
        Choreographer.getInstance().postFrameCallback(this)
        val at = position()
        val moved = at != was
        was = at
        // The first frame of a movement has no frame before it to be compared with.
        if (moved && moving && last != 0L) {
            gaps += now - last
            if (gaps.size > KEEP) gaps.removeFirst()
        }
        moving = moved
        last = now
        if (now - shown > 400_000_000) {
            shown = now
            hz = screen().refreshRate.takeIf { it > 1 } ?: 60f
            if (moved) show()
        }
    }

    override fun onFrameMetricsAvailable(w: Window, m: FrameMetrics, missed: Int) {
        if (!moving || m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) return
        drawn++
        val limit = if (Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else (2e9 / hz).toLong()
        if (m.getMetric(FrameMetrics.TOTAL_DURATION) > limit) late++
    }

    private companion object {
        const val BARS = 48
        const val KEEP = 1200
    }
}

/** Moves the home screen by itself for a few seconds while a [Meter] watches. */
class Trial(private val home: HomeActivity) {
    private var meter: Meter? = null
    private var steps: List<Runnable> = emptyList()
    val running get() = meter != null

    fun start() {
        home.showing?.dismiss(atOnce = true)
        if (home.editing) home.edit(false)
        steps.forEach { home.main.removeCallbacks(it) }
        val m = meter ?: Meter(home, { home.scroll.value + home.allApps.spring.value + (home.folder?.spring?.value ?: 0f) }, ::start, ::stop).also {
            meter = it
            val top = home.insets.top + home.dp(8)
            home.root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).also { l -> l.setMargins(home.dp(16), top, home.dp(16), 0) })
        }
        m.begin()
        // There and back, over and over.
        val pages = home.views.size > 1
        val moves = (0 until 8).map { i ->
            500L + i * 600 to Runnable { if (pages) home.goTo((i + 1) % 2) else if (i % 2 == 0) home.allApps.open() else home.allApps.close() }
        }
        val list = moves + listOf(
            // The first swipe only wakes the screen up to full speed.
            1050L to Runnable { m.clear() },
            5400L to Runnable { home.allApps.open() }, 6200L to Runnable { home.allApps.close() },
            7000L to Runnable { m.done() },
        )
        steps = list.map { it.second }
        list.forEach { (at, step) -> home.main.postDelayed(step, at) }
    }

    fun stop() {
        steps.forEach { home.main.removeCallbacks(it) }
        steps = emptyList()
        meter?.let { home.root.removeView(it) }
        meter = null
    }
}

/**
 * Asks for the screen's highest refresh rate, such as 120 Hz, or leaves it to the phone.
 * It is only asked for around touches and motion: a still picture at 120 Hz looks the same and costs battery.
 */
class Rate(private val activity: Activity, private val moving: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private var fast = false
    private var last = 0L
    private val calm = object : Runnable {
        override fun run() {
            if (moving() || SystemClock.uptimeMillis() - last < REST - 100) main.postDelayed(this, REST) else ask(false)
        }
    }

    /** Something moves, or is about to. */
    fun hurry() {
        last = SystemClock.uptimeMillis()
        main.removeCallbacks(calm)
        main.postDelayed(calm, REST)
        ask(true)
    }

    fun rest() {
        main.removeCallbacks(calm)
        ask(false)
    }

    /** The screen may have another resolution by now, which has modes of its own. */
    fun askAgain() {
        fast = false
        hurry()
    }

    @Suppress("DEPRECATION")
    private fun ask(now: Boolean) {
        if (now == fast) return
        val display = activity.windowManager.defaultDisplay ?: return
        val mode = display.mode
        val best = display.supportedModes.filter { it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        fast = now
        activity.window.attributes = activity.window.attributes.apply {
            preferredDisplayModeId = if (now) best.modeId else 0
            preferredRefreshRate = if (now) best.refreshRate else 0f
        }
    }

    private companion object {
        /** How long after the last movement the screen may slow down, in milliseconds. */
        const val REST = 3000L
    }
}
