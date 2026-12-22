package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread
import kotlin.math.abs

class HomeActivity : Activity(), Blocks.Actions {
    private lateinit var apps: Apps
    private lateinit var store: Store
    private lateinit var screen: Layout
    private lateinit var blocks: Blocks
    private lateinit var root: Root
    private lateinit var home: LinearLayout
    private lateinit var pager: FrameLayout
    private var views: List<PageView> = emptyList()
    private var dots: Dots? = null
    private var backdrop: Drawable? = null
    private var insets = Rect()
    private var page = 0
    private var editing = false
    private var away = false
    private val main = Handler(Looper.getMainLooper())

    // Everything that moves is one of these numbers. Fingers set them directly; springs finish the job.
    private val scroll = Spring(0f, 0.42f) { placePages(it) }
    private val drawerOpen = Spring(0f, 0.4f, 0.92f) { placeDrawer(it) }
    private val folderOpen = Spring(0f, 0.38f, 0.82f) { placeFolder(it) }
    private val arrive = Spring(0f, 0.5f, 0.85f) { placeHome() }
    private var morph: Spring? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private val reload = Runnable {
        apps.reload()
        dropFolder()
        dropDrawer()
        render()
    }
    private val appChanges = object : LauncherApps.Callback() {
        private fun changed() {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 500)
        }

        override fun onPackageRemoved(p: String, u: UserHandle) = changed()
        override fun onPackageAdded(p: String, u: UserHandle) = changed()
        override fun onPackageChanged(p: String, u: UserHandle) = changed()
        override fun onPackagesAvailable(p: Array<String>, u: UserHandle, r: Boolean) = changed()
        override fun onPackagesUnavailable(p: Array<String>, u: UserHandle, r: Boolean) = changed()
    }

    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        apps = Apps(this).apply { reload() }
        val saved = store.layout()
        screen = if (saved != null && store.preset >= Preset.VERSION) saved else {
            store.preset = Preset.VERSION
            Preset.build(apps.names, apps.favourites()).also { store.save(it, undoable = saved) }
        }

        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        useFastestRefreshRate()
        root = Root()
        root.setOnApplyWindowInsetsListener { _, i ->
            insets = Rect(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            // The home screen ignores the keyboard, which only ever belongs to the drawer in front of it.
            home.setPadding(i.stableInsetLeft, i.stableInsetTop, i.stableInsetRight, i.stableInsetBottom)
            drawer?.let { inset(it) }
            i
        }
        home = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        render()
        apps.watch(appChanges)
    }

    /** Asks for the screen's highest refresh rate at its current resolution, such as 120 Hz. */
    @Suppress("DEPRECATION")
    private fun useFastestRefreshRate() {
        val display = windowManager.defaultDisplay ?: return
        val now = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = best.modeId
            preferredRefreshRate = best.refreshRate
        }
    }

    override fun onResume() {
        super.onResume()
        // The resolution or the default home app may have been changed in Settings meanwhile.
        useFastestRefreshRate()
        val needed = !isDefault() && !bannerClosed
        if (needed != (banner != null)) render()
    }

    override fun onStart() {
        super.onStart()
        if (!away) return
        away = false
        // Coming back from an app: the home screen settles into place.
        arrive.snapTo(1f)
        arrive.animateTo(0f)
    }

    override fun onStop() {
        super.onStop()
        away = true
        // Out of sight, so whatever the app was opened from can go without ceremony.
        dropFolder()
        hideKeyboard()
        drawerOpen.snapTo(0f)
    }

    override fun onDestroy() {
        apps.unwatch(appChanges)
        main.removeCallbacks(reload)
        listOfNotNull(scroll, drawerOpen, folderOpen, arrive, morph).forEach { it.stop() }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The Home button was pressed.
        closeFolder()
        closeDrawer()
        if (editing) edit(false)
        if (away) scroll.snapTo(0f) else goTo(0)
        page = 0
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            folder != null -> closeFolder()
            drawerOpen.target > 0f -> closeDrawer()
            editing -> edit(false)
            page != 0 -> goTo(0)
        }
    }

    // ---- drawing the home screen

    /** Rebuilds the screen. With [glide], things that exist before and after travel to their new places. */
    private fun render(glide: Boolean = false) {
        val before = if (glide) positions() else emptyMap()
        morph?.stop()
        page = page.coerceIn(0, screen.pages.lastIndex)
        val theme = screen.theme
        blocks = Blocks(this, apps, theme, this)
        apps.preload(theme.iconShape)

        val top = Color.parseColor(theme.background)
        val new = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, theme.background2?.let { Color.parseColor(it) } ?: top),
        )
        val old = backdrop
        root.background = if (glide && old != null) {
            TransitionDrawable(arrayOf(old, new)).apply { isCrossFadeEnabled = true; startTransition(450) }
        } else new
        backdrop = new.constantState?.newDrawable()

        home.removeAllViews()
        home.clipChildren = false
        pager = FrameLayout(this).apply { clipChildren = false }
        home.addView(pager, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        views = screen.pages.map { p ->
            PageView(this, p, blocks::build).also {
                it.editing = editing
                it.onDrop = ::drop
                it.onPick = ::pick
                pager.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).also { l -> l.setMargins(dp(10), dp(6), dp(10), 0) })
            }
        }
        pager.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) placePages(scroll.value) }

        banner = if (!editing && !bannerClosed && !isDefault()) homeBanner() else null
        banner?.let { b ->
            home.addView(b, 0, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(14), dp(8), dp(14), 0) })
        }

        dots = null
        if (views.size > 1) home.addView(
            Dots(this, views.size, Color.parseColor(theme.text)).also { dots = it }, LinearLayout.LayoutParams(MATCH_PARENT, dp(18)),
        )
        if (!editing && screen.pages.none { p -> p.items.any { it.type == "search" } }) {
            home.addView(searchButton(), LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)).also {
                it.gravity = Gravity.CENTER_HORIZONTAL
                it.setMargins(0, dp(4), 0, dp(8))
            })
        }
        if (editing) home.addView(editBar(), LinearLayout.LayoutParams(MATCH_PARENT, dp(84)))
        else {
            val dock = screen.dock.mapNotNull { apps[it] }
            if (dock.isNotEmpty()) home.addView(LinearLayout(this).apply {
                setPadding(dp(8), dp(10), dp(8), dp(10))
                clipChildren = false
                background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(34).toFloat() }
                dock.forEach { addView(blocks.appView(it, null, labels = false), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(84)).also { it.setMargins(dp(12), dp(4), dp(12), dp(8)) })
        }
        if (!scroll.running) scroll.snapTo(page.toFloat()) else placePages(scroll.value)
        if (glide) glideFrom(before)
    }

    /** The small capsule above the dock. */
    private fun searchButton() = TextView(this).apply {
        text = "Search"
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(13), 0, dp(15), 0)
        background = GradientDrawable().apply { setColor(0x73505055); cornerRadius = dp(16).toFloat() }
        val glass = getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(13), dp(13)); setTint(Color.WHITE) }
        setCompoundDrawablesRelative(glass, null, null, null)
        compoundDrawablePadding = dp(5)
        setOnClickListener { openDrawer(true) }
    }

    private fun Item.identity() = when (type) {
        "app" -> "app:$app"
        "folder", "text" -> "$type:$text"
        else -> type
    }

    private fun View.inWindow(): RectF {
        val p = IntArray(2)
        getLocationInWindow(p)
        return RectF(p[0].toFloat(), p[1].toFloat(), p[0] + width * scaleX, p[1] + height * scaleY)
    }

    private fun positions(): Map<String, RectF> {
        val v = views.getOrNull(page) ?: return emptyMap()
        return v.page.items.withIndex().associate { (i, item) ->
            // Rotation from edit mode would skew the measurement.
            item.identity() to v.getChildAt(i).also { it.rotation = 0f }.inWindow()
        }
    }

    private fun glideFrom(before: Map<String, RectF>) {
        val v = views.getOrNull(page) ?: return
        v.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(x: View, a: Int, b: Int, c: Int, d: Int, e: Int, f: Int, g: Int, h: Int) {
                v.removeOnLayoutChangeListener(this)
                val moves = v.page.items.mapIndexed { i, item ->
                    val child = v.getChildAt(i)
                    val now = child.inWindow()
                    val old = before[item.identity()]
                    if (old == null || now.width() <= 0f || now.height() <= 0f) { t: Float ->
                        // New here: grows in.
                        child.scaleX = 0.6f + 0.4f * t
                        child.scaleY = child.scaleX
                        child.alpha = t.coerceIn(0f, 1f)
                    } else { t: Float ->
                        val left = 1 - t
                        child.translationX = (old.centerX() - now.centerX()) * left
                        child.translationY = (old.centerY() - now.centerY()) * left
                        val size = minOf(old.width() / now.width(), old.height() / now.height())
                        child.scaleX = 1 + (size - 1) * left
                        child.scaleY = child.scaleX
                    }
                }
                morph = Spring(0f, 0.5f, 0.8f) { t -> moves.forEach { it(t) } }.also {
                    it.snapTo(0f)
                    it.animateTo(1f)
                }
            }
        })
    }

    /** Puts every page where [at] says; 1.5 is halfway between the second and third page. */
    private fun placePages(at: Float) {
        val width = pager.width.toFloat()
        views.forEachIndexed { i, v ->
            val off = i - at
            v.translationX = off * width
            v.visibility = if (abs(off) < 1f) View.VISIBLE else View.INVISIBLE
        }
        dots?.at = at
        val token = root.windowToken ?: return
        if (views.size > 1) try {
            WallpaperManager.getInstance(this).setWallpaperOffsets(token, (at / (views.size - 1)).coerceIn(0f, 1f), 0.5f)
        } catch (_: Exception) {
            // The wallpaper just stays still.
        }
    }

    private fun goTo(to: Int, velocity: Float = 0f) {
        page = to.coerceIn(0, views.lastIndex)
        scroll.animateTo(page.toFloat(), velocity)
    }

    /** The home screen sinks back and blurs behind an open drawer or folder. */
    private fun placeHome() {
        val drawer = drawerOpen.value.coerceIn(0f, 1f)
        val folder = folderOpen.value.coerceIn(0f, 1f)
        val depth = maxOf(drawer, folder)
        val scale = 1 - 0.07f * depth - 0.12f * arrive.value
        home.scaleX = scale
        home.scaleY = scale
        home.alpha = ((1 - drawer * 1.15f) * (1 - 0.85f * folder) * (1 - 0.8f * arrive.value)).coerceIn(0f, 1f)
        if (Build.VERSION.SDK_INT >= 31) {
            val r = depth * dp(22)
            home.setRenderEffect(if (r < 1f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        }
    }

    private fun apply(new: Layout) {
        store.save(new, undoable = screen)
        screen = new
        dropDrawer()
        render(glide = true)
    }

    private fun undo() {
        val old = store.undo()
        if (old == null) toast("Nothing to undo") else {
            screen = old
            dropDrawer()
            render(glide = true)
        }
    }

    private fun edit(on: Boolean) {
        editing = on
        render(glide = true)
    }

    // ---- Blocks.Actions

    override fun open(app: App, from: View) = launch(app, from)
    override fun ask() = showAsk()
    override fun drawer(search: Boolean) = openDrawer(search)

    private fun launch(app: App, from: View?) {
        if (apps.open(app, from)) store.opened(app.id)
    }

    // ---- folders

    private var folder: View? = null
    private var folderPanel: View? = null
    private var folderFrom = RectF()

    override fun openFolder(item: Item, from: View) {
        if (folder != null) return
        val inside = item.apps.mapNotNull { apps[it] }
        folderFrom = from.inWindow()
        val rows = (inside.size + 3) / 4
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            addView(TextView(context).apply {
                text = item.text ?: "Folder"
                textSize = 26f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(0, 0, 0, dp(14))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(appGrid({ inside }).apply {
                background = GradientDrawable().apply { setColor(0x59FFFFFF); cornerRadius = dp(32).toFloat() }
                clipToOutline = true
                setPadding(dp(12), dp(16), dp(12), dp(16))
            }, LinearLayout.LayoutParams(MATCH_PARENT, minOf(rows * dp(102) + dp(24), root.height * 6 / 10)))
        }
        val cover = FrameLayout(this).apply {
            setBackgroundColor(0x59000000)
            setOnClickListener { closeFolder() }
            addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).also { it.setMargins(dp(22), 0, dp(22), 0) })
        }
        folder = cover
        folderPanel = panel
        cover.alpha = 0f
        root.addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeFolder(folderOpen.value) }
        folderOpen.animateTo(1f)
    }

    private fun placeFolder(at: Float) {
        placeHome()
        val panel = folderPanel ?: return
        if (panel.width == 0) return
        val small = folderFrom.width() / panel.width
        val scale = small + (1 - small) * at
        panel.scaleX = scale
        panel.scaleY = scale
        panel.translationX = (folderFrom.centerX() - (panel.left + panel.width / 2f)) * (1 - at)
        panel.translationY = (folderFrom.centerY() - (panel.top + panel.height / 2f)) * (1 - at)
        folder?.alpha = (at * 2.2f).coerceIn(0f, 1f)
    }

    private fun closeFolder() {
        if (folder == null) return
        folderOpen.animateTo(0f) { dropFolder() }
    }

    private fun dropFolder() {
        folder?.let { root.removeView(it) }
        folder = null
        folderPanel = null
        folderOpen.snapTo(0f)
    }

    // ---- gestures

    private fun gesture(name: String) {
        when (val a = screen.gestures[name] ?: "none") {
            "drawer" -> openDrawer(false)
            "search" -> openDrawer(true)
            "ask" -> showAsk()
            "none" -> Unit
            else -> apps[a.removePrefix("app:")]?.let { launch(it, null) }
        }
    }

    private enum class Drag { NONE, PAGES, DRAWER, OTHER }

    /** Watches every touch. Once a touch is clearly a swipe it is taken from the views below and moves the screen directly. */
    @SuppressLint("ViewConstructor")
    private inner class Root : FrameLayout(this@HomeActivity) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var drag = Drag.NONE
        private var decided = false
        private var held = false
        private var downX = 0f
        private var downY = 0f
        private var from = 0f
        private var fromPage = 0
        private var speed: VelocityTracker? = null

        /** True while the home screen itself is in front. */
        private val active get() = folder == null && drawerOpen.target == 0f && !editing
        private val drawerReach get() = height * 0.65f

        private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (!active || drag != Drag.NONE) return
                held = true
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                showMenu()
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (active) gesture("doubleTap")
                return true
            }
        })

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag = Drag.NONE
                    decided = false
                    held = false
                    downX = ev.x
                    downY = ev.y
                    fromPage = page
                    speed?.recycle()
                    speed = VelocityTracker.obtain()
                    // Catch a page that is still visibly moving.
                    if (active && scroll.running && abs(scroll.value - scroll.target) > 0.02f) grab(Drag.PAGES, ev)
                }
                MotionEvent.ACTION_MOVE -> if (!decided && !held) decide(ev)
            }
            speed?.addMovement(ev)
            if (active) detector.onTouchEvent(ev)
            if (drag != Drag.NONE) when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> move(ev)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(ev)
            }
            super.dispatchTouchEvent(ev)
            return true
        }

        private fun decide(ev: MotionEvent) {
            val dx = ev.x - downX
            val dy = ev.y - downY
            if (maxOf(abs(dx), abs(dy)) <= slop) return
            decided = true
            val sideways = abs(dx) > abs(dy)
            when {
                active && sideways -> grab(Drag.PAGES, ev)
                active && dy < 0 && screen.gestures["swipeUp"] == "drawer" -> {
                    buildDrawer()
                    grab(Drag.DRAWER, ev)
                }
                active -> grab(Drag.OTHER, ev)
                // Pull the drawer down once its list is at the top.
                folder == null && drawerOpen.target > 0f && !sideways && dy > 0 && drawerGrid?.canScrollVertically(-1) != true -> {
                    hideKeyboard()
                    grab(Drag.DRAWER, ev)
                }
            }
        }

        private fun grab(what: Drag, ev: MotionEvent) {
            drag = what
            decided = true
            if (what != Drag.OTHER) {
                downX = ev.x
                downY = ev.y
            }
            when (what) {
                Drag.PAGES -> { scroll.stop(); from = scroll.value }
                Drag.DRAWER -> { drawerOpen.stop(); from = drawerOpen.value }
                else -> Unit
            }
        }

        private fun move(ev: MotionEvent) {
            when (drag) {
                Drag.PAGES -> scroll.snapTo(Spring.rubberBand(from - (ev.x - downX) / width, 0f, views.lastIndex.toFloat()))
                Drag.DRAWER -> drawerOpen.follow(Spring.rubberBand(from - (ev.y - downY) / drawerReach, 0f, 1f))
                else -> Unit
            }
        }

        /** Lets go: carries on at the finger's speed to wherever that was heading. */
        private fun release(ev: MotionEvent) {
            val s = speed ?: return
            s.computeCurrentVelocity(1000)
            when (drag) {
                Drag.PAGES -> {
                    val v = -s.xVelocity / width
                    val to = Math.round(scroll.value + v * 0.18f).coerceIn(fromPage - 1, fromPage + 1)
                    goTo(to, v.coerceIn(-12f, 12f))
                    // Pulling past the last page brings in all apps, like the App Library.
                    val pulled = from - (ev.x - downX) / width - views.lastIndex
                    if (fromPage == views.lastIndex && ev.actionMasked == MotionEvent.ACTION_UP && pulled > 0.3f) openDrawer(false)
                }
                Drag.DRAWER -> {
                    val v = -s.yVelocity / drawerReach
                    if (drawerOpen.value + v * 0.15f > 0.5f) drawerOpen.animateTo(1f, v.coerceIn(-10f, 10f))
                    else closeDrawer(v.coerceIn(-10f, 10f))
                }
                Drag.OTHER -> {
                    val dy = ev.y - downY
                    if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dy) > dp(48)) post { gesture(if (dy < 0) "swipeUp" else "swipeDown") }
                }
                Drag.NONE -> Unit
            }
            // Children still need to see this touch as taken, so the state is cleared on the next one.
            held = true
        }

        override fun onInterceptTouchEvent(ev: MotionEvent) = drag != Drag.NONE || held

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent) = true
    }

    private fun showMenu() {
        val options = listOf<Pair<String, () -> Unit>>(
            "Ask Claude" to { showAsk() },
            "Move things by hand" to { edit(true) },
            "Undo last change" to { undo() },
            "Paste a layout" to { paste() },
            "Change wallpaper" to { startSafely(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
            "Settings" to { showSettings() },
        )
        AlertDialog.Builder(this).setItems(options.map { it.first }.toTypedArray()) { _, i -> options[i].second() }.show()
    }

    private fun startSafely(i: Intent) = try {
        startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    // ---- editing by hand

    private fun editBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(0xCC26221E.toInt())
        addView(TextView(context).apply {
            text = "Drag to move. Tap to resize or remove."
            setTextColor(Color.WHITE)
            setPadding(dp(16), 0, dp(8), 0)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(Button(context).apply {
            text = "Done"
            setOnClickListener { edit(false) }
        })
    }

    private fun setItems(change: (Page) -> Page?): Boolean {
        val new = change(screen.pages[page])
        if (new == null) toast("There's no room for that") else
            apply(screen.copy(pages = screen.pages.mapIndexed { i, p -> if (i == page) new else p }))
        return new != null
    }

    private fun drop(i: Int, x: Int, y: Int): Boolean {
        val p = screen.pages[page]
        val item = p.items[i]
        val moved = item.copy(x = x.coerceIn(0, p.cols - item.w), y = y.coerceIn(0, p.rows - item.h))
        if (moved == item) return false
        val hit = p.items.withIndex().filter { (j, o) -> j != i && o.overlaps(moved) }
        return setItems {
            when {
                hit.isEmpty() -> p.copy(items = p.items.mapIndexed { j, o -> if (j == i) moved else o })
                // Dropped on something the same size: trade places.
                hit.size == 1 && hit[0].value.w == item.w && hit[0].value.h == item.h -> {
                    val o = hit[0]
                    p.copy(items = p.items.mapIndexed { j, k ->
                        when (j) {
                            i -> item.copy(x = o.value.x, y = o.value.y)
                            o.index -> k.copy(x = item.x, y = item.y)
                            else -> k
                        }
                    })
                }
                else -> null
            }
        }
    }

    private fun pick(i: Int) {
        fun resize(dw: Int, dh: Int) = setItems { p ->
            val new = p.items[i].let { it.copy(w = it.w + dw, h = it.h + dh) }
            if (p.fits(new, ignore = i)) p.copy(items = p.items.mapIndexed { j, o -> if (j == i) new else o }) else null
        }
        val options = arrayOf("Wider", "Narrower", "Taller", "Shorter", "Remove")
        AlertDialog.Builder(this).setItems(options) { _, o ->
            when (o) {
                0 -> resize(1, 0)
                1 -> resize(-1, 0)
                2 -> resize(0, 1)
                3 -> resize(0, -1)
                else -> setItems { p -> p.copy(items = p.items.filterIndexed { j, _ -> j != i }) }
            }
        }.show()
    }

    // ---- all apps

    private fun appGrid(shown: () -> List<App>) = GridView(this).apply {
        numColumns = 4
        verticalSpacing = dp(8)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        selector = ColorDrawable(Color.TRANSPARENT)
        val look = Blocks(context, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0, font = "sans"), this@HomeActivity)
        // Views are kept per app, so scrolling back and forth builds nothing.
        val made = HashMap<String, View>()
        adapter = object : BaseAdapter() {
            override fun getCount() = shown().size
            override fun getItem(i: Int) = shown()[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getItemViewType(i: Int) = IGNORE_ITEM_VIEW_TYPE
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val app = shown()[i]
                made[app.id]?.let { if (it.parent == null) return it }
                return look.appView(app, null, labels = true).apply {
                    layoutParams = android.widget.AbsListView.LayoutParams(MATCH_PARENT, dp(94))
                    setOnLongClickListener { appMenu(app); true }
                    made[app.id] = this
                }
            }
        }
    }

    private var drawer: View? = null
    private var drawerField: EditText? = null
    private var drawerGrid: GridView? = null
    private var drawerTop: LinearLayout? = null

    private fun inset(panel: View) = panel.setPadding(insets.left, insets.top, insets.right, insets.bottom)

    /** The drawer is built once and then only slides, so opening it never waits. */
    private fun buildDrawer() {
        if (drawer != null) return
        var shown = apps.all
        val grid = appGrid { shown }
        val field = EditText(this).apply {
            hint = "Search apps"
            setTextColor(Color.WHITE)
            setHintTextColor(0x99FFFFFF.toInt())
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(14).toFloat() }
            setPadding(dp(14), dp(12), dp(16), dp(12))
            textSize = 17f
            val glass = getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(20), dp(20)); setTint(0xB3FFFFFF.toInt()) }
            setCompoundDrawablesRelative(glass, null, null, null)
            compoundDrawablePadding = dp(10)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable) {
                    val q = s.toString().trim()
                    // Names that start with the search come first.
                    shown = apps.all.filter { it.label.contains(q, true) }.sortedBy { !it.label.startsWith(q, true) }
                    drawerTop?.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
                    (grid.adapter as BaseAdapter).notifyDataSetChanged()
                }
            })
            setOnEditorActionListener { _, _, _ ->
                shown.firstOrNull()?.let { launch(it, null) }
                true
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xD9121216.toInt())
            isClickable = true
            isFocusableInTouchMode = true
            visibility = View.INVISIBLE
            addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(16), dp(12), dp(16), dp(10)) })
            addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(8), 0, dp(8), 0) })
            addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        inset(panel)
        root.addView(panel, 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        drawer = panel
        drawerField = field
        drawerGrid = grid
        drawerTop = top
        suggest()
    }

    /** The apps opened most, in a row above the full list. */
    private fun suggest() {
        val top = drawerTop ?: return
        val used = store.mostUsed().mapNotNull { apps[it] }.take(4)
        top.removeAllViews()
        if (used.isEmpty()) return
        fun heading(s: String) = top.addView(TextView(this).apply {
            text = s
            textSize = 13f
            setTextColor(0x99FFFFFF.toInt())
            setPadding(dp(12), dp(4), 0, dp(6))
        })
        val look = Blocks(this, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0, font = "sans"), this)
        heading("Most used")
        top.addView(LinearLayout(this).apply {
            for (i in 0 until 4) addView(
                used.getOrNull(i)?.let { look.appView(it, null, labels = true) } ?: View(context), LinearLayout.LayoutParams(0, dp(94), 1f),
            )
        })
        heading("All apps")
    }

    private fun placeDrawer(at: Float) {
        placeHome()
        val d = drawer ?: return
        if (at <= 0f && drawerOpen.target <= 0f) {
            if (d.visibility == View.VISIBLE) {
                // Ready for next time.
                d.visibility = View.INVISIBLE
                drawerField?.text?.clear()
                drawerGrid?.setSelection(0)
                suggest()
            }
            return
        }
        d.visibility = View.VISIBLE
        d.translationY = (1 - at).coerceAtLeast(0f) * root.height * 0.65f
        d.alpha = (at * 1.6f).coerceIn(0f, 1f)
    }

    private fun openDrawer(search: Boolean) {
        buildDrawer()
        drawerOpen.animateTo(1f)
        if (search) drawerField?.let { f ->
            f.post {
                f.requestFocus()
                getSystemService(InputMethodManager::class.java).showSoftInput(f, 0)
            }
        }
    }

    private fun hideKeyboard() {
        val d = drawer ?: return
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(d.windowToken, 0)
        d.requestFocus()
    }

    private fun closeDrawer(velocity: Float = 0f) {
        if (drawer == null) return
        hideKeyboard()
        drawerOpen.animateTo(0f, velocity)
    }

    /** Throws the drawer away, because its apps or their look changed. */
    private fun dropDrawer() {
        drawer?.let { root.removeView(it) }
        drawer = null
        drawerField = null
        drawerGrid = null
        drawerTop = null
        drawerOpen.snapTo(0f)
    }

    private fun appMenu(app: App) {
        AlertDialog.Builder(this).setTitle(app.label)
            .setItems(arrayOf("Add to home screen", "App info", "Uninstall")) { _, i ->
                when (i) {
                    0 -> {
                        closeFolder()
                        setItems { p -> p.place(Item("app", 0, 0, 1, 1, app = app.id))?.let { p.copy(items = p.items + it) } }
                    }
                    1 -> apps.details(app)
                    else -> apps.uninstall(app)
                }
            }.show()
    }

    // ---- asking Claude

    private fun showAsk() {
        closeDrawer()
        val key = store.apiKey
        val field = EditText(this).apply {
            hint = "e.g. Put the clock at the bottom and make everything green"
            minLines = 2
            maxLines = 6
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val status = TextView(this).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
            text = if (key.isEmpty()) "To change the screen from right here, add an API key in Settings. Without one, use the Claude app: " +
                "it opens with your request, then you copy the reply and choose Paste a layout." else ""
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(field)
            addView(status)
        }
        val dialog = AlertDialog.Builder(this).setTitle("What should change?").setView(box)
            .setPositiveButton(if (key.isEmpty()) "Add key" else "Change it", null)
            .setNeutralButton("Claude app", null)
            .setNegativeButton("Close", null)
            .create()
        var client: ClaudeClient? = null
        dialog.setOnDismissListener { client?.cancel() }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )
        dialog.show()
        field.requestFocus()

        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val ask = field.text.toString().trim()
            if (ask.isEmpty()) status.text = "Type what you want first." else {
                dialog.dismiss()
                handOver(ask)
            }
        }
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            if (key.isEmpty()) {
                dialog.dismiss()
                showSettings()
                return@setOnClickListener
            }
            val ask = field.text.toString().trim()
            if (ask.isEmpty()) {
                status.text = "Type what you want first."
                return@setOnClickListener
            }
            send.isEnabled = false
            field.isEnabled = false
            status.text = "Claude is rearranging your screen…"
            val request = Prompt.request(ask, screen, apps.names, mostUsed(), store.recent)
            val known = apps.ids.toSet()
            val c = ClaudeClient(key, store.model).also { client = it }
            thread {
                val result = runCatching { c.ask(request, known) }
                main.post {
                    if (c.cancelled || isDestroyed) return@post
                    send.isEnabled = true
                    field.isEnabled = true
                    result.onSuccess { answer ->
                        status.text = answer.message
                        if (answer.layout != null) {
                            store.recent += ask
                            apply(answer.layout)
                            field.setText("")
                            field.hint = "Anything else?"
                            // Undo sits in the same place as the hand-over button until the dialog closes.
                            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).apply {
                                text = "Undo"
                                setOnClickListener { undo(); status.text = "Undone." }
                            }
                        }
                    }.onFailure { status.text = if (it is ClaudeError) it.message else "Something went wrong. Try again." }
                }
            }
        }
    }

    private fun mostUsed() = store.mostUsed().filter { it in apps.ids }

    /** No API key needed: send the request to the Claude app and bring the answer back with the clipboard. */
    private fun handOver(ask: String) {
        val text = Prompt.forChat(ask, screen, apps.names, mostUsed())
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Launcher request", text))
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (startSafely(Intent(send).setPackage("com.anthropic.claude"))) {
            toast("Copy Claude's reply, then long-press the home screen and choose Paste a layout")
        } else {
            startSafely(Intent.createChooser(send, "Send to Claude"))
        }
    }

    private fun paste() {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this).toString() else ""
        val json = Layout.extractJson(text)
        if (json == null) {
            toast("There's no layout on the clipboard. Copy Claude's whole reply first.")
            return
        }
        val parsed = Layout.parse(json, apps.ids)
        apply(parsed.layout)
        toast(if (parsed.problems.isEmpty()) "New layout applied" else "Applied. ${parsed.problems.size} thing(s) didn't fit and were moved or left out.")
    }

    // ---- settings

    private fun showSettings() {
        val key = EditText(this).apply {
            hint = if (store.apiKey.isEmpty()) "Claude API key (sk-ant-…)" else "Key saved. Type here to replace it"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val models = RadioGroup(this).apply {
            Store.MODELS.forEachIndexed { i, (id, name) ->
                addView(RadioButton(context).apply { this.id = i + 1; text = name; isChecked = id == store.model })
            }
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(key)
            addView(TextView(context).apply {
                text = "Get a key at platform.claude.com. It is billed per use, separately from a Claude subscription, and is stored encrypted on this phone. " +
                    "Each request sends Anthropic your words, your layout, the names of your installed apps and which ones you open most from here."
                setPadding(dp(4), dp(4), dp(4), dp(12))
            })
            addView(models)
            addView(Button(context).apply { text = "Make this my home screen"; setOnClickListener { becomeDefault() } })
            addView(Button(context).apply {
                text = "Start over with the iPhone-style layout"
                setOnClickListener {
                    apply(Preset.build(apps.names, apps.favourites()))
                    toast("Done. Undo brings your old screen back.")
                }
            })
            if (store.apiKey.isNotEmpty()) addView(Button(context).apply {
                text = "Forget the API key"
                setOnClickListener { store.apiKey = ""; toast("Key removed"); visibility = View.GONE }
            })
        }
        AlertDialog.Builder(this).setTitle("Settings")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save") { _, _ ->
                store.model = Store.MODELS.getOrNull(models.checkedRadioButtonId - 1)?.first ?: store.model
                val typed = key.text.toString().trim()
                if (typed.isNotEmpty()) try {
                    store.apiKey = typed
                } catch (_: Exception) {
                    toast("This phone couldn't store the key safely, so it wasn't saved")
                }
            }
            .setNegativeButton("Close", null).show()
    }

    private var banner: View? = null
    private var bannerClosed = false

    private fun homeBanner() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(0xF2D97757.toInt()); cornerRadius = dp(20).toFloat() }
        setPadding(dp(18), 0, dp(6), 0)
        addView(TextView(context).apply {
            text = "Set as home screen"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { becomeDefault() }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = "✕"
            contentDescription = "Not now"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { bannerClosed = true; render(glide = true) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
    }

    private fun isDefault(): Boolean {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
    }

    @Suppress("DEPRECATION")
    private fun becomeDefault() {
        if (isDefault()) {
            toast("This is already your home screen")
            return
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = getSystemService(RoleManager::class.java)
            if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) try {
                startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), HOME_REQUEST)
                return
            } catch (_: Exception) {
                // Fall through to the settings page.
            }
        }
        openHomeSettings()
    }

    /** Android can turn the request down without showing anything, so then its own settings page opens. */
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (request == HOME_REQUEST && !isDefault()) openHomeSettings()
    }

    private fun openHomeSettings() {
        if (startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) toast("Choose Prompt Launcher here")
        else if (startSafely(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))) toast("Tap Home app, then Prompt Launcher")
        else toast("Open Settings → Apps → Choose default apps → Home app")
    }

    private companion object {
        const val HOME_REQUEST = 1
    }
}
