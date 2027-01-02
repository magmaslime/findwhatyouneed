package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.hypot

/** Everything lies in here, so it sees every touch. Once a touch is clearly a swipe it is taken from the views below and moves the screen directly. */
@SuppressLint("ViewConstructor")
class Root(private val home: HomeActivity) : FrameLayout(home) {
    private enum class Drag { NONE, PAGES, DRAWER, LEAVES, OTHER }

    /** A finger is on the screen. */
    var touching = false

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var drag = Drag.NONE
    private var decided = false
    private var held = false

    /** Where the finger came down, where the movement being followed began, and where the finger is. */
    private var startX = 0f
    private var startY = 0f
    private var downX = 0f
    private var downY = 0f
    private var nowX = 0f
    private var nowY = 0f
    private var downTime = 0L
    private var from = 0f
    private var fromPage = 0
    private var speed: VelocityTracker? = null

    /** Something held down: moving on picks it up. */
    private var armed: Held? = null
    private var touched: Held? = null
    private var editTouch = false

    /** What was touched was touched at the grip that makes it larger or smaller. */
    private var gripped = false

    /** When the last swipe up or down at home ended, and which way it went. */
    private var swipedAt = 0L
    private var swiped = 0f

    /** True while the home screen itself is in front. */
    private val front get() = home.folder == null && home.allApps.spring.target == 0f && home.showing == null
    private val active get() = front && !home.editing
    private val drawerReach get() = height * 0.65f

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(e: MotionEvent) {
            if (!front || drag != Drag.NONE || home.carry.lifted != null || home.stretch.on) return
            val what = if (gripped) touched else home.carry.hit(e.x, e.y)
            when {
                home.editing -> if (what != null && e.y >= pagerTop()) hold(what)
                what == null -> {
                    held = true
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    home.edit(true)
                }
                else -> hold(what)
            }
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (active) gesture("doubleTap")
            return true
        }
    })

    /** A long press on [what]: shows its menu, or picks it straight up while editing. */
    fun hold(what: Held) {
        held = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (home.editing) take(what, nowX, nowY) else {
            armed = what
            home.itemMenu(what)
        }
    }

    /** While editing, [what] goes with the finger from now on, or its corner does. */
    private fun take(what: Held, x: Float, y: Float) {
        held = true
        if (gripped) {
            home.stretch.start(what, downX, downY)
            home.stretch.move(x, y)
        } else home.carry.lift(what, downX, downY, x, y)
    }

    private fun pagerTop() = home.pager.inWindow().top

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        home.door.see(hidden = visibility != VISIBLE)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        nowX = ev.x
        nowY = ev.y
        touching = ev.actionMasked != MotionEvent.ACTION_UP && ev.actionMasked != MotionEvent.ACTION_CANCEL
        if (ev.actionMasked != MotionEvent.ACTION_MOVE) home.rate.hurry()
        if (home.carry.lifted != null && ev.actionMasked != MotionEvent.ACTION_DOWN) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> home.carry.move(ev.x, ev.y)
                MotionEvent.ACTION_UP -> home.carry.drop()
                MotionEvent.ACTION_CANCEL -> home.carry.cancel()
            }
            super.dispatchTouchEvent(ev)
            return true
        }
        if (home.stretch.on && ev.actionMasked != MotionEvent.ACTION_DOWN) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> home.stretch.move(ev.x, ev.y)
                MotionEvent.ACTION_UP -> home.stretch.end()
                MotionEvent.ACTION_CANCEL -> home.stretch.cancel()
            }
            super.dispatchTouchEvent(ev)
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(ev)
            MotionEvent.ACTION_MOVE -> {
                val a = armed
                if (a != null) {
                    if (maxOf(abs(ev.x - downX), abs(ev.y - downY)) > slop) {
                        armed = null
                        home.carry.lift(a, downX, downY, ev.x, ev.y)
                    }
                } else if (!decided && !held) decide(ev)
            }
            MotionEvent.ACTION_UP -> if (!decided && !held) {
                if (editTouch) {
                    held = true
                    tapped(touched, ev.x, ev.y)
                } else decide(ev) // Of a very quick swipe, where it ended may be all that came.
            }
        }
        speed?.addMovement(ev)
        if (front) detector.onTouchEvent(ev)
        if (drag != Drag.NONE) when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> move(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(ev)
        }
        super.dispatchTouchEvent(ev)
        return true
    }

    private fun begin(ev: MotionEvent) {
        drag = Drag.NONE
        decided = false
        held = false
        armed = null
        home.carry.cancel()
        home.stretch.cancel()
        downTime = ev.eventTime
        editTouch = home.editing && front && ev.y >= pagerTop()
        val grip = if (editTouch) home.stretch.hit(ev.x, ev.y) else null
        gripped = grip != null
        touched = grip ?: if (editTouch) home.carry.hit(ev.x, ev.y) else null
        startX = ev.x
        startY = ev.y
        downX = ev.x
        downY = ev.y
        fromPage = home.page
        speed?.recycle()
        speed = VelocityTracker.obtain()
        // Catch a page that is still visibly moving.
        if (front && home.scroll.running && abs(home.scroll.value - home.scroll.target) > 0.02f) grab(Drag.PAGES, ev)
    }

    private fun decide(ev: MotionEvent) {
        val dx = ev.x - downX
        val dy = ev.y - downY
        if (maxOf(abs(dx), abs(dy)) <= slop) return
        decided = true
        val sideways = abs(dx) > abs(dy)
        val d = home.allApps.drawer
        when {
            d != null && home.allApps.spring.target > 0f && home.folder == null && home.showing == null -> decide(d, sideways, dy, ev)
            editTouch -> {
                val t = touched
                val flick = sideways && !gripped && home.views.size > 1 && ev.eventTime - downTime < 130
                if (t != null && !flick) take(t, ev.x, ev.y) else if (sideways) grab(Drag.PAGES, ev)
            }
            active && sideways -> grab(Drag.PAGES, ev)
            active && scrolls(downX, downY) -> Unit
            active && dy < 0 && home.screen.gestures["swipeUp"] == "drawer" -> {
                home.allApps.ready().wake()
                grab(Drag.DRAWER, ev)
            }
            active -> grab(Drag.OTHER, ev)
        }
    }

    /** What a swipe over the open drawer does. */
    private fun decide(d: Drawer, sideways: Boolean, dy: Float, ev: MotionEvent) {
        val pages = !d.searching && !d.keeps(downX, downY)
        when {
            d.overLetters(downX, downY) -> Unit
            // Swiped once more because the drawer didn't seem to come: that is no wish to do something in it.
            !sideways && swiped * dy > 0 && downTime - swipedAt < 700 -> held = true
            sideways -> if (pages) {
                home.keyboard.hide()
                grab(Drag.LEAVES, ev)
            }
            // The keyboard goes first, and leaves what is behind it in full sight.
            d.typing && (if (dy < 0) pages else d.canPull()) -> {
                held = true
                home.keyboard.hide()
            }
            dy < 0 -> if (pages) {
                held = true
                d.leaves.scroll(1)
            }
            pages && d.leaves.depth > 0 -> {
                held = true
                d.leaves.scroll(-1)
            }
            // Pulling down closes it.
            d.canPull() -> {
                home.keyboard.hide()
                grab(Drag.DRAWER, ev)
            }
        }
    }

    /** True over a list inside another app's widget, which then gets the finger to itself. */
    private fun scrolls(x: Float, y: Float): Boolean {
        val h = home.carry.hit(x, y) ?: return false
        if (h.item.type == "stack") return true
        if (h.item.type != "widget") return false
        fun look(v: View): Boolean = v.inWindow().contains(x, y) &&
            (v.canScrollVertically(1) || v.canScrollVertically(-1) || (v is ViewGroup && (0 until v.childCount).any { look(v.getChildAt(it)) }))
        return look(h.icon)
    }

    private fun grab(what: Drag, ev: MotionEvent) {
        drag = what
        decided = true
        if (what != Drag.OTHER) {
            downX = ev.x
            downY = ev.y
        }
        when (what) {
            Drag.PAGES -> { home.scroll.stop(); from = home.scroll.value }
            Drag.DRAWER -> { home.allApps.spring.stop(); from = home.allApps.spring.value }
            Drag.LEAVES -> home.allApps.drawer?.leaves?.let { fromPage = it.current; it.spring.stop(); from = it.spring.value }
            else -> Unit
        }
    }

    private fun move(ev: MotionEvent) {
        val across = from - (ev.x - downX) / width
        when (drag) {
            Drag.PAGES -> home.scroll.snapTo(Spring.rubberBand(across, 0f, home.views.lastIndex.toFloat()))
            Drag.LEAVES -> home.allApps.drawer?.leaves?.let { it.spring.follow(Spring.rubberBand(across, 0f, it.pages.lastIndex.toFloat())) }
            Drag.DRAWER -> home.allApps.spring.follow(Spring.rubberBand(from - (ev.y - downY) / drawerReach, 0f, 1f))
            else -> Unit
        }
    }

    /**
     * Lets go: carries on at the finger's speed to wherever that was heading. The whole way of the finger counts.
     * On a busy phone much of a quick swipe has gone by before anything could follow it.
     */
    private fun release(ev: MotionEvent) {
        val s = speed ?: return
        s.computeCurrentVelocity(1000)
        // Android took the finger for itself, to go back or to another app: nothing was meant for here.
        val taken = ev.actionMasked == MotionEvent.ACTION_CANCEL
        when (drag) {
            Drag.PAGES, Drag.LEAVES -> {
                val v = -pace(s.xVelocity, ev.x - startX, ev) / width
                val across = (startX - ev.x) / width
                val to = if (taken) fromPage else Math.round(from + across + v * 0.18f).coerceIn(fromPage - 1, fromPage + 1)
                val on = if (taken) 0f else v.coerceIn(-12f, 12f)
                val end = from - (ev.x - downX) / width
                if (drag == Drag.LEAVES) {
                    home.allApps.drawer?.leaves?.go(to, on)
                    // Pulling past the first page goes back home, the way pulling past home's last page came here.
                    if (!taken && fromPage == 0 && end < -0.3f) home.allApps.close()
                } else {
                    home.goTo(to, on)
                    // Pulling past the last page brings in all apps, like the App Library.
                    val last = home.views.lastIndex
                    if (!taken && !home.editing && fromPage == last && end - last > 0.3f) home.allApps.open()
                }
            }
            Drag.DRAWER -> {
                val v = -pace(s.yVelocity, ev.y - startY, ev) / drawerReach
                val to = from + (startY - ev.y) / drawerReach + v * 0.15f
                // Whoever began to open or close it means it: it doesn't take half the way, only a finger that doesn't turn back.
                val open = when {
                    taken -> from > 0.5f
                    from > 0.5f -> to > 0.65f
                    else -> to > 0.15f
                }
                if (from < 0.5f) swiped(ev, -1f)
                if (open) home.allApps.spring.animateTo(1f, v.coerceIn(-10f, 10f)) else home.allApps.close(v.coerceIn(-10f, 10f))
            }
            Drag.OTHER -> {
                val dy = ev.y - downY
                if (!taken && abs(dy) > dp(48)) {
                    swiped(ev, dy)
                    post { gesture(if (dy < 0) "swipeUp" else "swipeDown") }
                }
            }
            Drag.NONE -> Unit
        }
        // Children still need to see this touch as taken, so the state is cleared on the next one.
        held = true
    }

    /**
     * How fast the finger was going. With more than 40 ms between two points Android can't tell and says 0. If that
     * happens to a quick flick, it had the speed of its whole [way].
     */
    private fun pace(told: Float, way: Float, ev: MotionEvent): Float {
        val took = ev.eventTime - downTime
        return if (told == 0f && took in 1..250) way * 1000 / took else told
    }

    private fun swiped(ev: MotionEvent, way: Float) {
        swipedAt = ev.eventTime
        swiped = way
    }

    /** A tap while editing: the minus removes, a folder opens, a widget shows its sizes, empty space finishes. */
    private fun tapped(h: Held?, x: Float, y: Float) {
        if (h == null) return home.edit(false)
        val badge = h.frame?.badgeCentre()
        when {
            badge != null && hypot(badge.first - x, badge.second - y) < dp(22) -> home.remove(h.from)
            h.item.type == "folder" -> home.openFolder(h.item, h.icon)
            h.item.type != "app" -> home.itemMenu(h)
        }
    }

    private fun gesture(name: String) {
        when (val a = home.screen.gestures[name] ?: "none") {
            "drawer" -> home.allApps.open()
            "search" -> home.allApps.open(search = true)
            "ask" -> home.ask()
            "notifications" -> pullDown()
            "lock" -> if (!Lock.go(home)) home.askHowToLock()
            "none" -> Unit
            else -> home.apps[a.removePrefix("app:")]?.let { home.launch(it) }
        }
    }

    /** Android has no public way to do this; launchers have always used this one. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun pullDown() {
        try {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(context.getSystemService("statusbar"))
        } catch (_: Exception) {
            context.toast("This phone doesn’t allow that gesture")
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = drag != Drag.NONE || held || editTouch || home.carry.lifted != null || home.stretch.on

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent) = true
}
