package com.magmaslime.promptlauncher

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout

/** The drawer with every app: when it is built, how it comes up and how it goes away. */
class AllApps(private val home: HomeActivity) {
    var drawer: Drawer? = null
        private set
    private val finds = Finds(home)

    /** How far it is open, 0 to 1. */
    val spring = Spring(0f, 0.4f, 0.92f) { place(it) }

    private fun shown() = home.store.hidden.let { h -> home.apps.all.filter { it.id !in h } }
    private fun high() = (if (home.root.height > 0) home.root.height else home.resources.displayMetrics.heightPixels) - home.desk.paddingTop - home.desk.paddingBottom

    /** The drawer, with every app there is by now. It is built once and then only slides, so opening it never waits. */
    fun ready(): Drawer = drawer?.also {
        val now = shown()
        if (it.apps != now || it.high != high()) it.fill(now, high())
    } ?: Drawer(home, shown(), high(), finds).also {
        drawer = it
        inset()
        it.visibility = View.INVISIBLE
        home.root.addView(it, 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        it.leaves.prepare()
    }

    /** Builds it while nothing else happens, so that not even the first swipe has to wait. */
    val ahead = object : Runnable {
        override fun run() {
            home.main.removeCallbacks(this)
            if (home.away || home.isDestroyed || drawer != null || home.editing || !home.apps.ready) return
            if (home.root.height == 0 || home.moving) home.main.postDelayed(this, 700) else ready()
        }
    }

    fun inset() {
        drawer?.inset(home.insets, home.insets.bottom - home.desk.paddingBottom)
    }

    /** Its apps, or how they look, have changed. If someone is in it, it stays open. */
    fun changed() {
        val d = drawer ?: return
        if (d.visibility == View.VISIBLE) d.fill(shown(), high()) else drop()
    }

    private fun place(at: Float) {
        home.placeHome()
        val d = drawer ?: return
        d.open = at
        if (at <= 0.003f && !d.awake) {
            if (d.visibility == View.VISIBLE) {
                // Ready for next time.
                d.visibility = View.INVISIBLE
                d.reset()
                home.keyboard.stray()
            }
            return
        }
        d.visibility = View.VISIBLE
        d.translationY = (1 - at).coerceAtLeast(0f) * home.root.height * 0.65f
        d.alpha = (at * 1.6f).coerceIn(0f, 1f)
    }

    /** With [search], ready to type as well. */
    fun open(search: Boolean = false) {
        val d = ready()
        d.wake()
        Agenda.refresh(home)
        spring.animateTo(1f)
        // It may be shut again before this is its turn, and then the keyboard would come without it.
        if (search) d.post { if (drawer === d && d.awake) home.keyboard.show(d.field) }
    }

    fun close(velocity: Float = 0f) {
        val d = drawer ?: return
        home.keyboard.hide()
        d.sleep()
        spring.animateTo(0f, velocity)
    }

    /** Home is out of sight: it shuts without ceremony. */
    fun leave() {
        home.main.removeCallbacks(ahead)
        finds.stop()
        home.keyboard.hide()
        drawer?.sleep()
        spring.snapTo(0f)
    }

    /** Takes it down, to be built again when there is time. */
    fun drop() {
        val d = drawer ?: return
        if (d.typing) home.keyboard.hide()
        home.root.removeView(d)
        drawer = null
        spring.snapTo(0f)
        home.main.postDelayed(ahead, 700)
    }

    /** Looks once more for what was typed, because more can be found by now. */
    fun searchAgain() {
        drawer?.field?.let { it.setText(it.text.toString()); it.setSelection(it.text.length) }
    }

    fun end() = finds.end()
}
