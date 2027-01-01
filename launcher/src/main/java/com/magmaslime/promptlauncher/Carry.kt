package com.magmaslime.promptlauncher

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Something that can be picked up, measured and photographed where it was. */
class Held(val from: Place, val item: Item, val frame: FrameLayout?, val icon: View, val suggested: Boolean = false) {
    init {
        // Under the finger it has shrunk a little, which would put it in the wrong place.
        generateSequence(icon) { it.parent as? View }.filter { it.isPressed }.forEach { it.isPressed = false; it.jumpDrawablesToCurrentState() }
    }

    val rect = icon.inWindow()
    private val outer = (frame ?: icon).inWindow()

    // The name hangs below the icon, so the middle of the cell isn't the middle of the icon.
    val shiftX = if (from is Place.Cell) outer.centerX() - rect.centerX() else 0f
    val shiftY = if (from is Place.Cell) outer.centerY() - rect.centerY() else icon.dp(13).toFloat()
    val picture: Bitmap? = if (icon.width > 0 && icon.height > 0) {
        Bitmap.createBitmap(icon.width, icon.height, Bitmap.Config.ARGB_8888).also {
            // A badge hangs over the edge and would be cut off.
            val badge = icon.foreground
            icon.foreground = null
            icon.draw(Canvas(it))
            icon.foreground = badge
        }
    } else null
}

/** Moves things by hand: finds what is under a finger, carries its picture, shows where it would land and puts it there. */
class Carry(private val home: HomeActivity) {
    private sealed interface Target {
        data class Onto(val index: Int) : Target
        data class Cell(val x: Int, val y: Int) : Target
        data class Dock(val index: Int) : Target
        data class InFolder(val order: List<String>) : Target
    }

    /** What is in the hand. */
    var lifted: Held? = null
        private set
    private var ghost: ImageView? = null
    private var target: Target? = null
    private var gripX = 0f
    private var gripY = 0f
    private var turning = 0

    /** What is under a finger on the page or in the dock. */
    fun hit(x: Float, y: Float): Held? {
        val v = home.views.getOrNull(home.page) ?: return null
        v.page.items.forEachIndexed { i, item ->
            val f = v.frame(i)
            if (!f.inWindow().contains(x, y) || f.anchor.visibility != View.VISIBLE) return@forEachIndexed
            // A suggestion can be held, and dragged onto the screen, like any app.
            if (!home.editing) (f.anchor as? Blocks.AppRow)?.shown?.firstOrNull { it.second.inWindow().contains(x, y) }?.let { (app, view) ->
                return Held(Place.New, Item.app(app.id), null, view.anchor, suggested = true)
            }
            return Held(Place.Cell(home.page, i), item, f, f.anchor)
        }
        for ((i, f) in home.dockItems) if (f.inWindow().contains(x, y)) return Held(Place.Dock(i), Item.app(home.screen.dock[i]), f, f.anchor)
        return null
    }

    /** Picks [h] up by the point first touched, so it stays under the finger that is now at [x],[y]. */
    fun lift(h: Held, downX: Float, downY: Float, x: Float, y: Float) {
        home.showing?.dismiss(atOnce = true)
        lifted = h
        target = null
        if (h.from == Place.New) home.allApps.close()
        if (!home.editing) home.edit(true) else hideSource()
        gripX = (h.rect.centerX() - downX).coerceIn(-h.rect.width() / 2, h.rect.width() / 2)
        gripY = (h.rect.centerY() - downY).coerceIn(-h.rect.height() / 2, h.rect.height() / 2)
        ghost = ImageView(home).also {
            it.setImageBitmap(h.picture)
            home.root.addView(it, FrameLayout.LayoutParams(h.rect.width().toInt(), h.rect.height().toInt()))
            it.animate().scaleX(1.12f).scaleY(1.12f).alpha(0.92f).setDuration(160).start()
        }
        move(x, y)
    }

    /** The original stays invisible while its picture is being carried. */
    fun hideSource() {
        val h = lifted ?: return
        when (val f = h.from) {
            is Place.Cell -> home.views.getOrNull(f.page)?.takeIf { f.index < it.childCount }?.frame(f.index)?.visibility = View.INVISIBLE
            is Place.Dock -> home.dockItems.firstOrNull { it.first == f.index }?.second?.visibility = View.INVISIBLE
            is Place.InFolder -> home.folder?.refresh()
            Place.New -> Unit
        }
    }

    fun move(x: Float, y: Float) {
        val h = lifted ?: return
        val g = ghost ?: return
        val cx = x + gripX
        val cy = y + gripY
        g.x = cx - h.rect.width() / 2
        g.y = cy - h.rect.height() / 2

        home.folder?.takeIf { it.spring.target > 0f }?.let { f ->
            f.makeRoom(h.item.app!!, cx, cy)?.let {
                target = Target.InFolder(it)
                return
            }
            // Carried out of the folder and on over the home screen.
            f.close()
        }
        val t = aim(h, cx, cy)
        target = t
        light(h, t)
        val turn = when {
            t is Target.Dock -> 0
            x < home.dp(20) -> -1
            x > home.root.width - home.dp(20) -> 1
            else -> 0
        }
        if (turn != turning) {
            turning = turn
            home.main.removeCallbacks(turner)
            if (turn != 0) home.main.postDelayed(turner, 450)
        }
    }

    /** Lights up where [h] would land. */
    private fun light(h: Held, t: Target) {
        val v = home.views[home.page]
        home.views.forEach { if (it !== v) it.light(null) }
        v.light(when (t) {
            is Target.Onto -> {
                val icon = v.frame(t.index).anchor
                val at = icon.inWindow()
                val page = v.inWindow()
                val r = RectF(0f, 0f, icon.width.toFloat(), icon.height.toFloat())
                r.offset(at.left - page.left, at.top - page.top)
                r.apply { inset(-home.dp(9).toFloat(), -home.dp(9).toFloat()) }
            }
            is Target.Cell -> v.cell(t.x, t.y, h.item.w, h.item.h).apply { inset(home.dp(4).toFloat(), home.dp(4).toFloat()) }
            else -> null
        })
    }

    /** Held at the side of the screen: on to the next page, or a fresh one after the last. */
    private val turner = object : Runnable {
        override fun run() {
            val h = lifted ?: return
            val to = home.page + turning
            if (to < 0) return
            if (to > home.views.lastIndex) {
                val here = home.screen.pages[home.page].items
                val alone = here.size == 1 && (h.from as? Place.Cell)?.page == home.page
                if (here.isEmpty() || alone || home.screen.pages.size >= Layout.PAGES) return
                home.addPage()
            }
            home.goTo(to)
            home.main.postDelayed(this, 900)
        }
    }

    private fun aim(h: Held, cx: Float, cy: Float): Target {
        val app = h.item.type == "app"
        if (app && cy > home.dock.inWindow().top - home.dp(6)) {
            val others = home.dockItems.filter { h.from != Place.Dock(it.first) }
            return Target.Dock(others.firstOrNull { cx < it.second.inWindow().centerX() }?.first ?: home.screen.dock.size)
        }
        val v = home.views[home.page]
        // Where the page is going, not where it is mid-turn.
        val o = v.inWindow().apply { offset(-v.translationX, 0f) }
        if (app) v.page.items.forEachIndexed { i, item ->
            if ((item.type == "app" || item.type == "folder") && h.from != Place.Cell(home.page, i)) {
                val r = v.frame(i).anchor.inWindow().apply { offset(-v.translationX, 0f) }
                if (hypot(r.centerX() - cx, r.centerY() - cy) < home.dp(26)) return Target.Onto(i)
            }
        }
        val cw = o.width() / v.page.cols
        val ch = o.height() / v.page.rows
        return Target.Cell(
            ((cx + h.shiftX - o.left) / cw - h.item.w / 2f).roundToInt().coerceIn(0, maxOf(0, v.page.cols - h.item.w)),
            ((cy + h.shiftY - o.top) / ch - h.item.h / 2f).roundToInt().coerceIn(0, maxOf(0, v.page.rows - h.item.h)),
        )
    }

    fun drop() {
        val h = lifted ?: return
        val g = ghost
        val t = target
        letGo()
        val screen = home.screen
        val page = home.page
        val app = h.item.app
        val new = when (t) {
            is Target.Cell -> Edit.toCell(screen, h.from, h.item, page, t.x, t.y)
            is Target.Onto -> Edit.onto(screen, h.from, app!!, page, t.index, folderName(screen.pages[page].items[t.index].app, app))
            is Target.Dock -> Edit.toDock(screen, h.from, app!!, t.index)
            is Target.InFolder -> (h.from as? Place.InFolder)?.let {
                // Apps that are missing from the phone aren't shown, but keep their place in the folder.
                Edit.fillFolder(screen, Place.Cell(it.page, it.index), t.order + (screen.pages[it.page].items[it.index].apps - t.order.toSet()))
            }
            null -> null
        }
        if (new == null) {
            if (t is Target.Dock && h.from !is Place.Dock) home.toast(if (app in screen.dock) "It’s already in the dock" else "The dock is full")
            return flyBack(h, g)
        }
        home.root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        // The real item continues from where the picture was let go.
        val from = if (g != null && t is Target.Cell) {
            val v = home.views[page]
            val w = v.width * h.item.w / v.page.cols.toFloat()
            val high = v.height * h.item.h / v.page.rows.toFloat()
            val x = g.x + g.width / 2f + h.shiftX - w / 2
            val y = g.y + g.height / 2f + h.shiftY - high / 2
            mapOf(h.item.identity() to RectF(x, y, x + w, y + high))
        } else emptyMap()
        h.frame?.visibility = View.VISIBLE
        home.apply(new, from)
        if (t is Target.InFolder) home.folder?.refresh()
        if (t is Target.Cell) home.root.removeView(g)
        else g?.animate()?.scaleX(0.3f)?.scaleY(0.3f)?.alpha(0f)?.setDuration(170)?.withEndAction { home.root.removeView(g) }?.start()
    }

    private fun folderName(a: String?, b: String?) = listOfNotNull(a, b).firstNotNullOfOrNull { home.apps.category(it) } ?: "Folder"

    private fun flyBack(h: Held, g: ImageView?) {
        if (g == null || h.from == Place.New || !ValueAnimator.areAnimatorsEnabled()) return putBack(h, g)
        g.animate().x(h.rect.left).y(h.rect.top).scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(DecelerateInterpolator(1.8f)).withEndAction { putBack(h, g) }.start()
    }

    /** Everything as it was before [h] was lifted. */
    private fun putBack(h: Held, g: ImageView?) {
        h.frame?.visibility = View.VISIBLE
        home.root.removeView(g)
        home.render()
        home.folder?.refresh()
    }

    private fun letGo() {
        home.main.removeCallbacks(turner)
        turning = 0
        lifted = null
        ghost = null
        target = null
        home.views.forEach { it.light(null) }
    }

    fun cancel() {
        val h = lifted ?: return
        val g = ghost
        letGo()
        putBack(h, g)
    }
}
