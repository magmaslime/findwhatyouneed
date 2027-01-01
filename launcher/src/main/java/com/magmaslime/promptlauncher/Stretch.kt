package com.magmaslime.promptlauncher

import android.graphics.Rect
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Makes the things on a page larger or smaller by a corner. What is pulled follows the finger, its neighbours make room,
 * and when let go it springs to the nearest size there is.
 */
class Stretch(private val home: HomeActivity) {
    /** What is being pulled from [x],[y], and the place it had. */
    private class Pull(val at: Place.Cell, val item: Item, val page: PageView, val rect: RectF, val x: Float, val y: Float)

    private var pull: Pull? = null
    val on get() = pull != null

    /** Holds the thing itself while it is being pulled. */
    private var box: FrameLayout? = null

    /** The size asked for, and whether there is no room for it. */
    private var size = 0 to 0
    private var full = false

    /** The thing and the screen as they would be if the finger let go now. */
    private var next: Pair<Item, Layout>? = null

    /** Ends the way of the last one to its place. */
    private var land: () -> Unit = {}

    /** What has its grip at [x],[y]. */
    fun hit(x: Float, y: Float): Held? {
        val page = home.views.getOrNull(home.page) ?: return null
        fun far(c: Pair<Float, Float>?) = if (c == null) Float.MAX_VALUE else hypot(c.first - x, c.second - y)
        val i = page.page.items.indices.minByOrNull { far(page.frame(it).gripCentre()) } ?: return null
        val f = page.frame(i)
        // On small things the minus is close by.
        val near = far(f.gripCentre())
        return if (near > home.dp(24) || near > far(f.badgeCentre())) null else Held(Place.Cell(home.page, i), page.page.items[i], f, f.anchor)
    }

    /** Takes [h] by its grip, at the point [x],[y] that was touched first. */
    fun start(h: Held, x: Float, y: Float) {
        val at = h.from as Place.Cell
        val page = home.views[at.page]
        val frame = page.frame(at.index)
        frame.rotation = 0f
        val rect = h.icon.inWindow()
        pull = Pull(at, h.item, page, rect, x, y)
        size = h.item.w to h.item.h
        next = null
        full = false
        frame.visibility = View.INVISIBLE
        // The thing itself is moved, not a picture of it, so that it can use the room it is given at once.
        frame.removeAllViews()
        box = FrameLayout(home).also {
            fill(it, h.icon)
            it.addGrip(page.gripsLeft(h.item))
            it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> it.placeGrip() }
            home.root.addView(it, FrameLayout.LayoutParams(0, 0))
        }
        put(box!!, rect)
        home.root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun fill(box: FrameLayout, body: View) {
        (body.parent as? ViewGroup)?.removeView(body)
        box.clipChildren = false
        box.tag = body
        box.addView(body, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun put(b: FrameLayout, r: RectF) {
        b.layoutParams = b.layoutParams.apply { width = maxOf(r.width().roundToInt(), 1); height = maxOf(r.height().roundToInt(), 1) }
        b.x = r.left
        b.y = r.top
    }

    fun move(x: Float, y: Float) {
        val p = pull ?: return
        val i = p.item
        val grid = p.page.page
        val left = p.page.gripsLeft(i)
        val cw = p.page.width / grid.cols.toFloat()
        val ch = p.page.height / grid.rows.toFloat()
        val across = if (left) i.x + i.w else grid.cols - i.x
        val down = if (i.type in ROWS) i.h else grid.rows - i.y
        val narrow = if (i.type in WORDS) 2 else 1
        // How much is added, in cells, with more and more resistance where no more can be had.
        fun more(now: Int, by: Float, least: Int, most: Int) = Spring.rubberBand(now + by, minOf(least, now).toFloat(), most.toFloat()) - now
        val dx = (if (left) p.x - x else x - p.x) / cw
        val dy = (y - p.y) / ch
        val side = minOf(i.w, i.h)
        val both = if (i.type in SQUARE) more(side, (dx + dy) / 2, narrow, minOf(across, down, if (i.type == "folder") 2 else side + 9)) else null
        val w = both ?: more(i.w, dx, narrow, across)
        val h = both ?: more(i.h, dy, 1, down)
        val least = home.dp(28).toFloat()
        val wide = maxOf(p.rect.width() + w * cw, least)
        val high = if (both != null) wide else maxOf(p.rect.height() + h * ch, least)
        val edge = if (left) p.rect.right - wide else p.rect.left
        put(box!!, RectF(edge, p.rect.top, edge + wide, p.rect.top + high))
        fun cells(now: Int, by: Float) = now + by.roundToInt()
        if (both == null) aim(p, minOf(cells(i.w, w), across), minOf(cells(i.h, h), down))
        else cells(side, both).let { if (it == side) aim(p, i.w, i.h) else aim(p, it, it) }
    }

    /** Shows what it would be like with a size of [w] by [h]. */
    private fun aim(p: Pull, w: Int, h: Int) {
        if (size == w to h) return
        size = w to h
        val left = p.page.gripsLeft(p.item)
        val item = p.item.copy(x = if (left) p.item.x + p.item.w - w else p.item.x, w = w, h = h)
        val new = if (item == p.item) home.screen else Edit.resize(home.screen, p.at, w, h, left, spill = true)
        full = new == null
        if (new == null) return
        next = item to new
        home.root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        p.page.light(p.page.cell(item.x, item.y, w, h).apply { inset(home.dp(4).toFloat(), home.dp(4).toFloat()) })
        makeRoom(p, new)
        if (item.type in REBUILT) box?.let { b ->
            val old = b.anchor
            fill(b, home.blocks.build(item).run { removeAllViews(); anchor })
            old.animate().alpha(0f).setDuration(160).withEndAction { b.removeView(old) }.start()
        }
    }

    /** Sends the neighbours to where they are in [new]. Those that have to go to another page fade away. */
    private fun makeRoom(p: Pull, new: Layout) {
        val there = new.pages[p.at.page].items.toMutableList()
        val staying = p.page.page.items.map { there.remove(it) }
        p.page.page.items.forEachIndexed { i, old ->
            if (i == p.at.index) return@forEachIndexed
            val now = if (staying[i]) old else there.firstOrNull { it.copy(x = old.x, y = old.y) == old }?.also { there -= it }
            val from = p.page.cell(old.x, old.y, old.w, old.h)
            val to = if (now == null) RectF(from).apply { offset(p.page.width * 0.25f, 0f) } else p.page.cell(now.x, now.y, now.w, now.h)
            p.page.frame(i).animate().translationX(to.left - from.left).translationY(to.top - from.top).alpha(if (now == null) 0f else 1f)
                .setDuration(300).setInterpolator(DecelerateInterpolator(1.8f)).start()
        }
    }

    /** Lets go. */
    fun end() {
        val p = pull ?: return
        val b = box ?: return
        pull = null
        if (full) home.toast("There isn’t room for that")
        val (item, new) = next ?: (p.item to home.screen)
        val moved = new.pages[p.at.page].items.size < home.screen.pages[p.at.page].items.size
        // It doesn't need to travel underneath, because this one is still on its way there. Only other apps' widgets can't be in two places.
        val cell = p.page.cell(item.x, item.y, item.w, item.h).apply { p.page.inWindow().let { offset(it.left, it.top) } }
        val from = mapOf(item.identity() to if (item.type == "widget") b.inWindow() else cell)
        if (new == home.screen) home.render(glide = true, dropped = from) else home.apply(new, from)
        if (moved) home.toast("What didn’t fit is on another page now")
        val page = home.views[p.at.page]
        val frame = page.page.items.indexOf(item).takeIf { it >= 0 }?.let { page.frame(it) }
        if (frame == null || item.type == "widget") return home.root.removeView(b)
        frame.alpha = 0f
        land = {
            land = {}
            frame.alpha = 1f
            home.root.removeView(b)
        }
        page.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, bo: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                v.removeOnLayoutChangeListener(this)
                fly(b, frame, page)
            }
        })
    }

    /** Brings [b] to where the thing now is, which then takes over. */
    private fun fly(b: FrameLayout, frame: FrameLayout, page: PageView) {
        if (b.parent == null) return
        val a = RectF(b.x, b.y, b.x + b.width, b.y + b.height)
        val z = RectF(Rect(0, 0, frame.anchor.width, frame.anchor.height).also { page.offsetDescendantRectToMyCoords(frame.anchor, it) })
        page.inWindow().let { z.offset(it.left, it.top) }
        val done = land
        val way = Spring(0f, 0.4f, 0.78f) { t ->
            fun mix(from: Float, to: Float) = from + (to - from) * t
            put(b, RectF(mix(a.left, z.left), mix(a.top, z.top), mix(a.right, z.right), mix(a.bottom, z.bottom)))
        }
        land = { way.stop(); done() }
        way.animateTo(1f) { land() }
    }

    /** Lets go without changing anything. */
    fun cancel() {
        if (drop()) home.render(glide = true)
    }

    /** Forgets what is being pulled, because the screen is being built anew. True if there was anything. */
    fun drop(): Boolean {
        land()
        if (pull == null) return false
        pull = null
        home.root.removeView(box)
        return true
    }

    /** Shows where [item] can be taken. */
    fun hint(item: Item) {
        if (!home.editing) home.edit(true)
        val at = Edit.find(home.screen, item) ?: return
        home.views[at.page].frame(at.index).pulseGrip()
        home.toast("Drag the corner to change the size")
    }

    companion object {
        /** What has one side only. */
        private val SQUARE = setOf("folder", "analog", "rings", "screentime", "breathe", "countdown")

        /** What can't be read in a single column. */
        private val WORDS = setOf("hero", "brief", "date", "music", "screentime")

        /** What fills one row and has no use for a second. */
        private val ROWS = setOf("music", "controls", "suggestions", "ask", "search", "drawer")

        /** What holds other things when it is larger. */
        private val REBUILT = setOf("folder", "stack", "suggestions")

        fun can(item: Item) = item.type != "app" && item.type != "shortcut"
    }
}
