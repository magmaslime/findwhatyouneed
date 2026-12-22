package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.hypot

/** The apps inside an open folder. While editing they wiggle, and make way for the one being dragged. */
@SuppressLint("ViewConstructor")
class FolderGrid(context: Context, private val actions: Actions) : ViewGroup(context) {
    interface Actions {
        fun build(app: App): FrameLayout

        /** [app] was held; null means the space between apps was. */
        fun held(app: String?, frame: FrameLayout?)
        fun remove(app: String)
    }

    private val unit = resources.displayMetrics.density
    private val rowHeight = (102 * unit).toInt()
    private val frames = HashMap<String, FrameLayout>()
    private var editing = false
    private var glide = false

    var order: List<String> = emptyList()
        private set

    init {
        clipChildren = false
        clipToPadding = false
        val side = (12 * unit).toInt()
        setPadding(side, (16 * unit).toInt(), side, (8 * unit).toInt())
    }

    /** [hidden] is the app being carried, which leaves a gap. */
    fun fill(apps: List<App>, editing: Boolean, hidden: String?) {
        val fresh = editing != this.editing
        this.editing = editing
        val wanted = apps.map { it.id }
        for (id in frames.keys.toList()) if (fresh || id !in wanted) removeView(frames.remove(id))
        apps.forEachIndexed { i, app ->
            val f = frames.getOrPut(app.id) {
                actions.build(app).also { f ->
                    f.getChildAt(0).setOnLongClickListener { actions.held(app.id, f); true }
                    if (editing) {
                        f.addBadge()
                        f.wiggle(1.7f, i)
                    }
                    addView(f)
                }
            }
            f.visibility = if (app.id == hidden) INVISIBLE else VISIBLE
        }
        arrange(wanted, move = !fresh)
    }

    fun arrange(new: List<String>, move: Boolean = true) {
        if (new == order && !isLayoutRequested) return
        order = new
        glide = move
        requestLayout()
    }

    /** The position under a point given in this view's own coordinates. */
    fun positionAt(x: Float, y: Float): Int {
        val col = ((x - paddingLeft) / cellWidth).toInt().coerceIn(0, COLUMNS - 1)
        val row = ((y - paddingTop) / rowHeight).toInt().coerceAtLeast(0)
        return (row * COLUMNS + col).coerceIn(0, maxOf(0, order.size - 1))
    }

    private val cellWidth get() = (width - paddingLeft - paddingRight) / COLUMNS.toFloat()

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val cell = (width - paddingLeft - paddingRight) / COLUMNS
        for (f in frames.values) f.measure(
            MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((94 * unit).toInt(), MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, heightFor(order.size))
    }

    fun heightFor(apps: Int) = (apps + COLUMNS - 1) / COLUMNS * rowHeight + paddingTop + paddingBottom

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        order.forEachIndexed { i, id ->
            val f = frames[id] ?: return@forEachIndexed
            val x = paddingLeft + (i % COLUMNS * cellWidth).toInt()
            val y = paddingTop + i / COLUMNS * rowHeight
            val oldX = f.left + f.translationX
            val oldY = f.top + f.translationY
            val known = f.width > 0
            val moved = f.left != x || f.top != y
            f.layout(x, y, x + f.measuredWidth, y + f.measuredHeight)
            f.placeBadge()
            if (moved) {
                f.animate().cancel()
                if (glide && known) {
                    f.translationX = oldX - x
                    f.translationY = oldY - y
                    f.animate().translationX(0f).translationY(0f).setDuration(260).setInterpolator(DecelerateInterpolator(1.8f)).start()
                } else {
                    f.translationX = 0f
                    f.translationY = 0f
                }
            }
        }
        glide = false
    }

    private fun under(e: MotionEvent) = frames.entries.firstOrNull { (_, f) ->
        f.visibility == VISIBLE && e.x >= f.left && e.x < f.right && e.y >= f.top && e.y < f.bottom
    }

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onLongPress(e: MotionEvent) = under(e).let { actions.held(it?.key, it?.value) }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!editing) return true
            val here = IntArray(2).also { getLocationInWindow(it) }
            // Badges stick out over neighbouring cells, so all are checked.
            frames.entries.firstOrNull { (_, f) ->
                f.badgeCentre()?.let { (x, y) -> hypot(x - here[0] - e.x, y - here[1] - e.y) < 20 * unit } == true
            }?.let { actions.remove(it.key) }
            return true
        }
    })

    /** Apps don't open while editing; taps are for the badges. */
    override fun onInterceptTouchEvent(e: MotionEvent) = editing

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        detector.onTouchEvent(e)
        return true
    }

    private companion object {
        const val COLUMNS = 4
    }
}
