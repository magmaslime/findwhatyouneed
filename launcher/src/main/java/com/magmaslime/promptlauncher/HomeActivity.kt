package com.magmaslime.promptlauncher

import android.Manifest
import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.TransitionDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.AlarmClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.time.LocalDateTime
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The home screen: its pages and dock, how they move, and everything Android has to say to a launcher.
 * What opens in front of it, and what can be done to it, is in files of its own.
 */
class HomeActivity : Activity(), Blocks.Actions {
    lateinit var store: Store
        private set
    lateinit var apps: Apps
        private set
    lateinit var widgets: HostedWidgets
        private set
    override lateinit var usage: Usage
        private set

    /** What is on the home screen. */
    lateinit var screen: Layout
        private set
    var page = 0
        private set
    var editing = false
        private set

    /** Holds everything there is to see: [desk] at the back, and in front of it whatever is open. */
    lateinit var root: Root
        private set

    /** Pages, search button and dock. */
    lateinit var desk: LinearLayout
        private set
    lateinit var pager: FrameLayout
        private set
    var views: List<PageView> = emptyList()
        private set
    lateinit var dock: LinearLayout
        private set

    /** Position in the layout's dock, and its view. */
    var dockItems: List<Pair<Int, FrameLayout>> = emptyList()
        private set
    lateinit var blocks: Blocks
        private set
    private var dots: Dots? = null
    private var pill: View? = null
    private var banner: View? = null
    private var bannerClosed = false
    private var backdrop: List<Int> = emptyList()

    /** The bars at the edges, and the keyboard. */
    var insets = Rect()
        private set

    /** Something else is in front. */
    var away = false
        private set
    val main = Handler(Looper.getMainLooper())

    val paper = Paper(this)
    val carry = Carry(this)
    val stretch = Stretch(this)
    val allApps = AllApps(this)
    var folder: OpenFolder? = null
        private set
    val keyboard = Keyboard(this)
    val door = Door(this)
    val trial = Trial(this)

    // Everything that moves is one number on a spring. Fingers set it directly; the spring finishes the job.
    val scroll = Spring(0f, 0.42f) { placePages(it) }
    private val arrive = Spring(0f, 0.5f, 0.85f) { placeHome() }
    private var morph: Spring? = null
    private val springs get() = listOfNotNull(scroll, arrive, morph, folder?.spring, allApps.spring, allApps.drawer?.leaves?.spring)
    val moving get() = root.touching || springs.any { it.running }
    val rate = Rate(this) { moving || trial.running }

    /** Apps in the order they are likely to be wanted now. */
    var ranked: List<String> = emptyList()
        private set

    // ---- coming and going

    private val reload = Runnable {
        apps.reload()
        folder?.drop()
        allApps.changed()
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

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        Face.start(this)
        store = Store(this)
        apps = Apps(this).apply { usePack(store.iconPack); reload() }
        usage = Usage(this, store)
        ranked = Usage.rank(store.opens(), System.currentTimeMillis())
        widgets = HostedWidgets(this) { add(it) }
        screen = store.layout() ?: fresh().also { store.save(it, undoable = null) }
        widgets.tidy(store.widgets())

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        rate.hurry()
        desk = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        root = Root(this)
        root.addView(desk, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.setOnApplyWindowInsetsListener { _, i -> inset(i); i }
        if (Build.VERSION.SDK_INT >= 30) root.setWindowInsetsAnimationCallback(keyboard.Ride())
        setContentView(root)
        paper.look()
        couldListen = Badges.allowed(this)
        render()
        Veil.watch = recolour
        apps.watch(appChanges)
    }

    private val recolour = { colour(glide = false) }

    /** The screen a new phone starts with. */
    fun fresh() = Preset.build(apps.names, apps.phone(), apps.favourites(), ranked)

    @Suppress("DEPRECATION")
    private fun inset(i: WindowInsets) {
        val keys = if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.ime()).bottom else 0
        insets = Rect(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, maxOf(i.systemWindowInsetBottom, keys))
        // The home screen ignores the keyboard, which only ever belongs to something in front of it.
        desk.setPadding(i.stableInsetLeft, i.stableInsetTop, i.stableInsetRight, i.stableInsetBottom)
        allApps.inset()
        folder?.inset()
        keyboard.changed(if (Build.VERSION.SDK_INT >= 30) i.isVisible(WindowInsets.Type.ime()) else insets.bottom > i.stableInsetBottom)
    }

    override fun onStart() {
        super.onStart()
        Agenda.wake()
        Lock.restore(this)
        Badges.seen = true
        widgets.start()
        main.postDelayed(allApps.ahead, 1500)
        if (Store.changedElsewhere) {
            Store.changedElsewhere = false
            store.layout()?.let { screen = it; render() }
        }
        rankAgain()
        clock.run()
        Veil.used = true
        Veil.look(this)
        if (!away) return
        away = false
        // Coming back from an app: the home screen settles into place.
        arrive.snapTo(1f)
        arrive.animateTo(0f)
    }

    /** Music needs the permission that badges use, which may be given while home is away. */
    private var couldListen = false

    override fun onPause() {
        super.onPause()
        door.see(Door.Home.COVERED)
    }

    override fun onTopResumedActivityChanged(top: Boolean) {
        super.onTopResumedActivityChanged(top)
        door.top = top
    }

    override fun onResume() {
        super.onResume()
        door.see(Door.Home.FRONT)
        rate.askAgain()
        // What was changed in Settings meanwhile can show here.
        val could = couldListen
        couldListen = Badges.allowed(this)
        val other = paper.look()
        if (other || could != couldListen || (banner != null) == (bannerClosed || isDefault())) render()
        freshen.run()
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        main.removeCallbacks(askWhere)
        if (!has) return
        keyboard.stray()
        main.postDelayed(askWhere, 1200)
    }

    override fun onStop() {
        super.onStop()
        away = true
        door.see(Door.Home.GONE)
        widgets.stop()
        Badges.seen = false
        main.removeCallbacks(clock)
        main.removeCallbacks(freshen)
        rate.rest()
        trial.stop()
        // Out of sight, so whatever the app was opened from can go without ceremony.
        root.touching = false
        carry.cancel()
        stretch.cancel()
        showing?.dismiss(atOnce = true)
        folder?.drop()
        allApps.leave()
        Veil.used = false
        Veil.look(this)
        LockScreen.match(this)
    }

    /** The phone is short of memory while something else is in front: what can be built again goes. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (away && level >= TRIM_MEMORY_BACKGROUND) allApps.drop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (Veil.watch === recolour) Veil.watch = null
        allApps.end()
        apps.unwatch(appChanges)
        springs.forEach { it.stop() }
        super.onDestroy()
    }

    /** The Home button was pressed. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        door.called()
        showing?.dismiss()
        folder?.close()
        allApps.close()
        if (editing) edit(false)
        if (away) toFirstPage() else goTo(0)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val d = allApps.drawer
        when {
            showing != null -> showing?.back()
            folder != null -> folder?.close()
            // One step at a time: the keyboard, what was typed, the drawer.
            d != null && allApps.spring.target > 0f -> if (d.typing) keyboard.hide() else if (d.searching) d.field.text.clear() else allApps.close()
            editing -> edit(false)
            page != 0 -> goTo(0)
        }
    }

    // ---- as time goes by

    private val clock = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            followClock()
            main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    /** Changes screen when a focus begins or ends. Waits while something is open or being moved, unless [now]. */
    fun followClock(now: Boolean = false) {
        val due = Focus.due(store.plans, LocalDateTime.now())
        if (due == store.due) return
        if (!now && (editing || carry.lifted != null || folder != null || showing != null || allApps.spring.target != 0f)) return
        store.due = due
        switchMode(due)
    }

    fun switchMode(id: String) {
        if (id == store.mode) return
        if (editing) edit(false)
        folder?.drop()
        val everyday = store.layoutOf("") ?: screen
        screen = store.switchTo(id) { Focus.first(id, everyday, apps.names, ranked) }
        allApps.changed()
        toFirstPage()
        render(glide = true)
        freshen.run()
    }

    private fun showsWeather() = screen.pages.any { p -> p.items.any { i -> i.type in FORECASTS || i.cards.any { it in FORECASTS } } }

    /** Keeps the weather up to date for as long as home is in front. */
    private val freshen = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (!showsWeather()) return
            Weather.refresh(this@HomeActivity)
            main.postDelayed(this, 600_000)
        }
    }

    /** Weather for somewhere else is worth little, so whether it may follow the phone is asked once, as soon as nothing else is going on. */
    private val askWhere = object : Runnable {
        override fun run() {
            if (!showsWeather() || !Weather.unasked(this@HomeActivity) || !isDefault()) return
            val busy = root.touching || editing || showing != null || folder != null || allApps.spring.value != 0f
            if (busy) main.postDelayed(this, 1200) else requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), Request.WHERE)
        }
    }

    private fun rankAgain() = thread(priority = Thread.MIN_PRIORITY) {
        val now = usage.rank()
        main.post {
            if (isDestroyed) return@post
            val before = wanted().take(12)
            ranked = now
            // Never swap icons under a finger that is moving things.
            if (wanted().take(12) != before && !editing && carry.lifted == null) blocks.refresh()
        }
    }

    /** Apps in the order they are likely to be wanted, without those that shouldn't be suggested. */
    fun wanted(): List<App> {
        val not = store.hidden + store.unsuggested + apps.launchers
        return (ranked + Preset.SUGGEST).distinct().filter { it !in not }.mapNotNull { apps[it] }
    }

    fun icon(app: App) = apps.icon(app, screen.theme.iconShape)

    /** Builds things for what is dark and in front of the home screen. */
    fun inFront() = Blocks(this, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0, font = "sans"), this)

    // ---- drawing the home screen

    /** Builds the screen anew. With [glide], things that exist before and after travel to their new places, or from where they were [dropped]. */
    fun render(glide: Boolean = false, dropped: Map<String, RectF> = emptyMap()) {
        stretch.drop()
        val before = if (glide) positions() + dropped else emptyMap()
        morph?.stop()
        page = page.coerceIn(0, screen.pages.lastIndex)
        val theme = paper.theme()
        val ink = Color.parseColor(theme.text)
        blocks = Blocks(this, apps, theme, this, editing)
        apps.preload(theme.iconShape) { main.post(allApps.ahead) }
        colour(glide)

        desk.removeAllViews()
        banner = if (editing || bannerClosed || isDefault()) null else homeBanner { bannerClosed = true; render(glide = true) }
        banner?.let { b -> desk.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(14), dp(8), dp(14), 0) }) }
        if (editing) desk.addView(editBar(), LinearLayout.LayoutParams(MATCH_PARENT, dp(52)))
        desk.addView(buildPager(), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        buildMarks(ink)?.let { desk.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, dp(44))) }
        buildDock()
        if (dockItems.isNotEmpty() || editing) {
            desk.addView(dock, LinearLayout.LayoutParams(MATCH_PARENT, dp(84)).also { it.setMargins(dp(16), dp(4), dp(16), dp(8)) })
        }
        carry.hideSource()
        if (!scroll.running) scroll.snapTo(page.toFloat()) else placePages(scroll.value)
        if (glide) glideFrom(before)
        placeHome()
    }

    /** The colours over the wallpaper, unless that has them itself already. When they change, one fades into the other. */
    private fun colour(glide: Boolean) {
        val now = screen.theme.veil.let { if (Veil.set(this, it, glide)) listOf(0, 0) else it }
        if (now == backdrop) return
        fun drawn(c: List<Int>) = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, c.toIntArray())
        root.background = if (glide && backdrop.isNotEmpty()) TransitionDrawable(arrayOf(drawn(backdrop), drawn(now))).apply { isCrossFadeEnabled = true; startTransition(450) }
        else if (now.all { Color.alpha(it) == 0 }) null else drawn(now)
        backdrop = now
    }

    private fun buildPager(): View {
        pager = FrameLayout(this).apply { clipChildren = false }
        views = screen.pages.map { PageView(this, it, editing, blocks::build) }
        // With half a gutter, cards start 16dp in, like the dock.
        for (v in views) pager.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).also { it.setMargins(dp(10), dp(6), dp(10), 0) })
        pager.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) placePages(scroll.value) }
        return pager
    }

    /** Page dots and search button, which take turns in the same place. Null if neither is needed. */
    private fun buildMarks(ink: Int): View? {
        val searchable = !editing && screen.pages.none { p -> p.items.any { it.type == "search" } }
        dots = if (views.size > 1) Dots(this, views.size, ink) else null
        pill = if (searchable) searchRow(ink) else null
        if (dots == null && pill == null) return null
        if (pill != null) dots?.alpha = 0f
        return FrameLayout(this).apply {
            dots?.let { addView(it, FrameLayout.LayoutParams(MATCH_PARENT, dp(18), Gravity.CENTER)) }
            pill?.let { addView(it, FrameLayout.LayoutParams(WRAP_CONTENT, dp(32), Gravity.CENTER)) }
        }
    }

    /** While a focus is on, its symbol sits beside the search button. */
    private fun searchRow(ink: Int): View {
        val mode = Focus.mode(store.mode) ?: return searchButton(ink)
        return LinearLayout(this).apply {
            addView(ImageView(context).apply {
                contentDescription = "Focus: ${mode.name}"
                setImageResource(mode.icon)
                setColorFilter(ink)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = frosted(16 * unit)
                setOnClickListener { focusSheet() }
            }, LinearLayout.LayoutParams(dp(32), dp(32)).also { it.marginEnd = dp(8) })
            addView(searchButton(ink), LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)))
        }
    }

    private fun searchButton(ink: Int) = words("Search", 13f, ink, Face.medium).apply {
        gravity = Gravity.CENTER
        setPadding(dp(13), 0, dp(15), 0)
        background = frosted(16 * unit)
        val glass = getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(13), dp(13)); setTint(ink) }
        setCompoundDrawablesRelative(glass, null, null, null)
        compoundDrawablePadding = dp(5)
        setOnClickListener { allApps.open(search = true) }
    }

    private fun buildDock() {
        dock = LinearLayout(this).apply {
            setPadding(dp(8), dp(10), dp(8), dp(10))
            clipChildren = false
            clipToPadding = false // badges hang over the top
            background = frosted(34 * unit)
        }
        dockItems = screen.dock.withIndex().mapNotNull { (i, id) -> apps[id]?.let { i to blocks.docked(it) } }
        dockItems.forEachIndexed { n, (_, v) ->
            dock.addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            if (editing) {
                v.addBadge()
                v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> v.placeBadge() }
                v.wiggle(1.7f, n + 1)
            }
        }
    }

    private fun editBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(6), dp(14), dp(2))
        addView(barButton("Add", R.drawable.ic_plus) { gallery() })
        addView(barButton("Undo", R.drawable.ic_undo) { undo() })
        addView(barButton("More", R.drawable.ic_more) { moreMenu(it) })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(doneButton())
    }

    fun barButton(name: String, icon: Int, action: (View) -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setPadding(dp(15), dp(8), dp(15), dp(8))
        background = rounded(GLASS, 18 * unit)
        contentDescription = name
        setOnClickListener { action(it) }
        layoutParams = LinearLayout.LayoutParams(dp(50), dp(36)).also { it.marginEnd = dp(8) }
    }

    fun doneButton() = words("Done", 16f, face = Face.medium).apply {
        gravity = Gravity.CENTER
        setPadding(dp(18), 0, dp(18), 0)
        background = rounded(GLASS, 18 * unit)
        setOnClickListener { edit(false) }
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(36))
    }

    // ---- motion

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
                val moves = v.page.items.mapIndexed { i, item -> glide(v.getChildAt(i), before[item.identity()]) }
                morph = Spring(0f, 0.5f, 0.8f) { t -> moves.forEach { it(t) } }.also {
                    it.snapTo(0f)
                    it.animateTo(1f)
                }
            }
        })
    }

    /** Puts [child] somewhere between where it was, [old], and where it belongs. What is new grows in. */
    private fun glide(child: View, old: RectF?): (Float) -> Unit {
        val now = child.inWindow()
        if (old == null || now.width() <= 0f || now.height() <= 0f) return { t ->
            child.scaleX = 0.6f + 0.4f * t
            child.scaleY = child.scaleX
            child.alpha = t.coerceIn(0f, 1f)
        }
        val size = minOf(old.width() / now.width(), old.height() / now.height())
        return { t ->
            val left = 1 - t
            child.translationX = (old.centerX() - now.centerX()) * left
            child.translationY = (old.centerY() - now.centerY()) * left
            child.scaleX = 1 + (size - 1) * left
            child.scaleY = child.scaleX
        }
    }

    private var wallpaperAt = -1f

    /** Puts every page where [at] says; 1.5 is halfway between the second and third page. */
    private fun placePages(at: Float) {
        val width = pager.width.toFloat()
        views.forEachIndexed { i, v ->
            val off = i - at
            v.translationX = off * width
            v.visibility = if (abs(off) < 1f) View.VISIBLE else View.INVISIBLE
        }
        dots?.at = at
        // As on an iPhone, the search button turns into page dots while pages move.
        val d = dots
        val p = pill
        if (d != null && p != null && abs(at - page) > 0.02f) {
            d.animate().cancel()
            p.animate().cancel()
            d.alpha = 1f
            p.alpha = 0f
            main.removeCallbacks(settled)
            main.postDelayed(settled, 1100)
        }
        val token = root.windowToken ?: return
        if (views.size > 1) try {
            val to = (at / (views.size - 1)).coerceIn(0f, 1f)
            if (to != wallpaperAt) WallpaperManager.getInstance(this).setWallpaperOffsets(token, to, 0.5f)
            wallpaperAt = to
        } catch (_: Exception) {
            // The wallpaper just stays still.
        }
    }

    private val settled = Runnable {
        dots?.animate()?.alpha(0f)?.setDuration(250)?.start()
        pill?.animate()?.alpha(1f)?.setDuration(250)?.start()
    }

    fun goTo(to: Int, velocity: Float = 0f) {
        page = to.coerceIn(0, views.lastIndex)
        scroll.animateTo(page.toFloat(), velocity)
    }

    /** At once. */
    fun toFirstPage() {
        page = 0
        scroll.snapTo(0f)
    }

    private var overlayDepth = 0f
    private var blurred = 0

    /** The home screen sinks back and blurs behind an open drawer or folder. */
    fun placeHome() {
        val drawer = allApps.spring.value.coerceIn(0f, 1f)
        val folder = (folder?.spring?.value ?: 0f).coerceIn(0f, 1f)
        val menu = overlayDepth.coerceIn(0f, 1f)
        val scale = 1 - 0.07f * maxOf(drawer, folder) - 0.12f * arrive.value
        desk.scaleX = scale
        desk.scaleY = scale
        desk.alpha = ((1 - drawer * 1.15f) * (1 - 0.85f * folder) * (1 - 0.35f * menu) * (1 - 0.8f * arrive.value)).coerceIn(0f, 1f)
        // Behind the open drawer nothing can be seen, so nothing there needs to tick or be drawn.
        val seen = if (desk.alpha > 0f) View.VISIBLE else View.INVISIBLE
        if (desk.visibility != seen) desk.visibility = seen
        // Status bar icons go dark on a light wallpaper, unless something dark covers it.
        darkBars(paper.darkInk && maxOf(drawer, folder) < 0.35f)
        if (Build.VERSION.SDK_INT >= 31) {
            // The drawer covers what is behind it by itself. Blurring is the dearest thing on the screen, so it changes in steps.
            val r = (maxOf(folder, menu * 0.7f) * 11).roundToInt()
            if (r != blurred) desk.setRenderEffect(if (r == 0) null else (r * dp(2)).toFloat().let { RenderEffect.createBlurEffect(it, it, Shader.TileMode.CLAMP) })
            blurred = r
            // Two steps at once for the wallpaper, because all of it has to be painted again.
            Veil.blur((r + 1) / 2 * dp(4))
        }
    }

    @Suppress("DEPRECATION")
    private fun darkBars(yes: Boolean) {
        val flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val was = window.decorView.systemUiVisibility
        val now = if (yes) was or flags else was and flags.inv()
        if (now != was) window.decorView.systemUiVisibility = now
    }

    // ---- changing it

    /** Every change comes through here, and can be undone. */
    fun apply(new: Layout, dropped: Map<String, RectF> = emptyMap(), glide: Boolean = true) {
        store.save(new, undoable = screen)
        show(new)
        render(glide, dropped)
    }

    private fun show(new: Layout) {
        val same = new.theme == screen.theme
        screen = new
        if (!same) allApps.changed()
    }

    fun undo() {
        val old = store.undo() ?: return toast("Nothing to undo")
        val open = folder?.item
        show(old)
        render(glide = true)
        folder?.undone(open)
    }

    fun edit(on: Boolean) {
        editing = on
        val open = folder?.item
        val tidy = if (on) screen else Edit.tidy(screen)
        if (tidy != screen) {
            screen = tidy
            store.save(tidy, undoable = null)
        }
        render(glide = true)
        if (open != null) folder?.follow(open)
        if (page.toFloat() != scroll.target) goTo(page)
    }

    /** An empty page at the end, which only stays if something is put on it. */
    fun addPage() {
        screen = Edit.newPage(screen)
        render()
    }

    fun add(item: Item) {
        val counts = screen.pages.map { it.items.size }
        val new = Edit.add(screen, item, page) ?: return toast("Every page is full")
        apply(new)
        goTo(new.pages.indices.first { it >= counts.size || new.pages[it].items.size > counts[it] })
    }

    fun remove(from: Place) {
        val open = folder?.item
        apply(Edit.remove(screen, from))
        if (from is Place.InFolder && open != null) folder?.follow(open.copy(apps = open.apps - from.app))
    }

    /** Changes something on the screen, wherever it is by now. */
    fun replace(old: Item, new: Item) {
        val at = Edit.find(screen, old) ?: return
        if (new != old) apply(Edit.replace(screen, at, new))
    }

    // ---- what opens in front of it

    /** The menu or sheet that is open. */
    var showing: Overlay? = null
        private set

    private fun <T : Overlay> front(o: T): T {
        showing?.dismiss(atOnce = true)
        showing = o
        o.show(root, { overlayDepth = it; placeHome() }) { if (showing === o) showing = null }
        return o
    }

    /** A menu of [glass] for what is at [anchor], with the most wanted of its [panes] first. */
    fun pop(anchor: RectF, picture: Bitmap?, glass: Glass, panes: List<View>) { front(PopMenu(this, anchor, picture, insets, glass.dim, panes)) }

    /** With [done] it has a button that says so. */
    fun sheet(title: String, content: View, done: (() -> Unit)? = null) = front(Sheet(this, title, insets.bottom, content, done))

    override fun openFolder(item: Item, from: View) {
        val index = screen.pages[page].items.indexOf(item)
        if (folder != null || index < 0) return
        folder = OpenFolder(this, Place.Cell(page, index), from.inWindow()).also { it.open() }
    }

    fun folderGone() {
        folder = null
        placeHome()
    }

    // ---- what the things on it do

    override fun open(app: App, from: View) {
        if (editing) return
        allApps.drawer?.let { if (allApps.spring.target > 0f && it.query.isNotEmpty()) store.picked(it.query, app.id) }
        launch(app, from)
    }

    fun launch(app: App, from: View? = null) {
        // Android remembers a keyboard that was up when home was left, and brings it back with home.
        keyboard.hide()
        if (apps.open(app, from)) store.opened(app.id)
    }

    override fun shortcut(item: Item) {
        apps.pinned(item.app!!, item.shortcut!!)?.let { door.open(it) } ?: toast("Couldn’t open that app")
    }

    override fun player(pkg: String) {
        apps[pkg]?.let { launch(it) }
    }

    override fun ask() = askClaude()
    override fun weather() = weatherSheet()
    override fun drawer(search: Boolean) = allApps.open(search)
    override fun widget(id: Int) = widgets.view(id)

    override fun suggested(count: Int): List<App> {
        // Apps on later pages still count: a suggestion saves the swipe.
        val seen = screen.dock.toSet() + screen.pages[0].items.mapNotNull { if (it.type == "app") it.app else null }
        return wanted().filter { it.id !in seen }.take(count)
    }

    override fun control(what: String) {
        when (what) {
            "internet" -> startSafely(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS))
            "sound" -> getSystemService(AudioManager::class.java)
                .adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            "timer" -> startSafely(Intent(AlarmClock.ACTION_SHOW_TIMERS))
        }
    }

    override fun touched(item: Item) {
        when (item.type) {
            "countdown" -> if (Edit.find(screen, item) != null) chooseDate(item)
            "screentime" -> if (!usage.hasAccess()) allow(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            "brief", "calendar" -> if (Agenda.allowed(this)) openCalendar() else requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), Request.CALENDAR)
        }
    }

    override fun photo(item: Item, shown: PhotoTile) {
        if (item.text == null && !Photos.allowed(this)) return askForPhotos()
        val uri = shown.turn ?: return photoSheet(item)
        val look = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (!startSafely(look, shown)) toast("There’s no app to show photos with")
    }

    /** The photo widget a picture is being picked for. */
    private var choosing: Item? = null

    fun choosePhoto(item: Item) {
        choosing = item
        pickPicture(Request.PHOTO)
    }

    // ---- asking Android or another app

    /** Asks for something that comes back to [onActivityResult]. If the first way isn't there, the next one is tried. */
    fun request(code: Int, otherwise: String, vararg ways: Intent) {
        for (way in ways) try {
            @Suppress("DEPRECATION")
            return startActivityForResult(way, code)
        } catch (_: Exception) {
            // On to the next.
        }
        toast(otherwise)
    }

    /** The phone's own photo picker: recent pictures in a grid, and albums. Only what is picked can be read. File browsing is for phones without it. */
    fun pickPicture(code: Int) = request(
        code, "There’s no app to pick a picture with",
        Intent("android.provider.action.PICK_IMAGES").setType("image/*"),
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),
    )

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (widgets.result(request, result)) return
        if (request == Request.HOME && !isDefault()) return openHomeSettings()
        val uri = data?.data ?: return
        when (request) {
            Request.BACKUP -> writeBackup(uri)
            Request.RESTORE -> readBackup(uri)
            Request.WALLPAPER -> paper.picked(uri, live = false)
            Request.LIVE -> paper.picked(uri, live = true)
            Request.PHOTO -> choosing?.let {
                choosing = null
                // Otherwise it could only be read until the phone restarts.
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
                replace(it, it.copy(text = uri.toString()))
            }
        }
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<String>, results: IntArray) {
        // Nothing is known if the question was interrupted. Then it comes again another time.
        val yes = (results.firstOrNull() ?: return) == PackageManager.PERMISSION_GRANTED
        // After two refusals Android doesn't show its question any more.
        val never = !yes && !shouldShowRequestPermissionRationale(names[0])
        when (request) {
            Request.CALENDAR -> if (yes) render() else if (never) toast("You can allow the calendar in App info, under Permissions")
            // Allowing only a few photos counts as a no to seeing them all.
            Request.PHOTOS -> if (Photos.allowed(this)) render() else if (never) toast("You can allow photos in App info, under Permissions")
            Request.PEOPLE -> {
                allApps.searchAgain()
                if (never) toast("You can allow contacts in App info, under Permissions")
            }
            // Whoever switched it on in the forecast wants to know what is in the way. Whoever was only asked doesn't.
            Request.PLACE -> locationAnswered(yes, never)
            Request.WHERE -> locationAnswered(yes, never = false)
        }
    }

    private companion object {
        /** Behind the buttons of edit mode. */
        const val GLASS = 0x8C505055.toInt()

        /** What shows the weather. */
        val FORECASTS = setOf("hero", "weather", "brief")
    }
}

/** What an answer from Android or another app belongs to. */
object Request {
    const val HOME = 1
    const val BIND = 2
    const val CONFIGURE = 3
    const val PHOTO = 4
    const val CALENDAR = 5
    const val WALLPAPER = 6
    const val LIVE = 7
    const val BACKUP = 8
    const val RESTORE = 9
    const val PEOPLE = 10
    const val PLACE = 11
    const val WHERE = 12
    const val PHOTOS = 13
}
