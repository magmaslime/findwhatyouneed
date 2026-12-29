package com.magmaslime.promptlauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class HomeActivity : Activity(), Blocks.Actions {
    private lateinit var apps: Apps
    private lateinit var store: Store
    private lateinit var screen: Layout
    private lateinit var blocks: Blocks
    private lateinit var root: Root
    private lateinit var home: LinearLayout
    private lateinit var pager: FrameLayout
    private var views: List<PageView> = emptyList()
    private lateinit var dock: LinearLayout

    /** Position in the layout's dock, and its view. */
    private var dockItems: List<Pair<Int, FrameLayout>> = emptyList()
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
    private var showing: Overlay? = null
    private var overlayDepth = 0f

    override lateinit var usage: Usage
    private lateinit var widgets: HostedWidgets

    /** Apps in the order they are likely to be wanted now. */
    private var ranked: List<String> = emptyList()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private val reload = Runnable {
        apps.reload()
        dropFolder()
        drawerChanged()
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
        Face.start(this)
        store = Store(this)
        apps = Apps(this).apply { usePack(store.iconPack); reload() }
        usage = Usage(this, store)
        ranked = Usage.rank(store.opens(), System.currentTimeMillis())
        widgets = HostedWidgets(this) { add(it) }
        // Redesigns are for the everyday screen.
        if (store.design < DESIGN && store.mode.isNotEmpty()) store.layoutOf("")?.let { l -> store.switchTo("") { l } }
        val saved = store.layout()
        screen = if (saved != null && store.preset >= Preset.VERSION) saved else {
            store.preset = Preset.VERSION
            Preset.build(apps.names, apps.favourites()).also { store.save(it, undoable = saved) }
        }

        if (store.design < DESIGN) {
            val old = if (store.upgraded) screen else Preset.upgrade(screen, apps.ids)
            val calm = if (store.design >= 1) old else Preset.calm(old, apps.ids, apps.phone()) ?: old
            store.upgraded = true
            val new = if (store.design >= 3) Preset.fill(calm) else Preset.arrange(calm, ranked)
            store.design = DESIGN
            if (new != screen) {
                store.save(new, undoable = screen)
                screen = new
            }
        }
        widgets.tidy(store.widgets())

        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        hurry(true)
        root = Root()
        root.setOnApplyWindowInsetsListener { _, i ->
            val keys = if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.ime()).bottom else 0
            insets = Rect(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, maxOf(i.systemWindowInsetBottom, keys))
            // The home screen ignores the keyboard, which only ever belongs to the drawer in front of it.
            home.setPadding(i.stableInsetLeft, i.stableInsetTop, i.stableInsetRight, i.stableInsetBottom)
            drawer?.let { inset(it) }
            folder?.setPadding(0, insets.top, 0, insets.bottom)
            keyboardIs(if (Build.VERSION.SDK_INT >= 30) i.isVisible(WindowInsets.Type.ime()) else insets.bottom > i.stableInsetBottom)
            i
        }
        if (Build.VERSION.SDK_INT >= 30) root.setWindowInsetsAnimationCallback(Ride())
        home = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        render()
        apps.watch(appChanges)
    }

    private var quick = false
    private var touching = false
    private var lastMoved = 0L

    /**
     * Asks for the screen's highest refresh rate, such as 120 Hz, or leaves it to the phone.
     * It is only asked for around touches and motion: a still picture at 120 Hz looks the same and costs battery.
     */
    @Suppress("DEPRECATION")
    private fun hurry(on: Boolean) {
        if (on) {
            lastMoved = android.os.SystemClock.uptimeMillis()
            main.removeCallbacks(calm)
            main.postDelayed(calm, REST)
        }
        if (on == quick) return
        val display = windowManager.defaultDisplay ?: return
        val now = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        quick = on
        window.attributes = window.attributes.apply {
            preferredDisplayModeId = if (on) best.modeId else 0
            preferredRefreshRate = if (on) best.refreshRate else 0f
        }
    }

    private val calm = object : Runnable {
        override fun run() {
            val moving = touching || meter != null || listOfNotNull(scroll, drawerOpen, folderOpen, arrive, morph, drawer?.leaves?.spring).any { it.running }
            if (moving || android.os.SystemClock.uptimeMillis() - lastMoved < REST - 100) main.postDelayed(this, REST) else hurry(false)
        }
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        main.removeCallbacks(askWhere)
        if (!has) return
        stray()
        main.postDelayed(askWhere, 1200)
    }

    override fun onResume() {
        super.onResume()
        // The resolution or the default home app may have been changed in Settings meanwhile.
        quick = false
        hurry(true)
        val needed = !isDefault() && !bannerClosed
        val dark = lightWallpaper()
        // Music needs the permission that badges use, which may have just been given.
        val allowed = Badges.allowed(this)
        if (needed != (banner != null) || dark != darkInk || allowed != couldListen) {
            darkInk = dark
            couldListen = allowed
            render()
        }
        freshen()
    }

    private fun showsWeather() = screen.pages.any { p -> p.items.any { it.type == "hero" || it.type == "weather" || it.type == "brief" || "weather" in it.cards || "brief" in it.cards } }

    /** Weather for somewhere else is worth little, so whether it may follow the phone is asked once, as soon as nothing else is going on. */
    private val askWhere = object : Runnable {
        override fun run() {
            if (!showsWeather() || !Weather.unasked(this@HomeActivity) || !isDefault()) return
            val busy = touching || editing || showing != null || folder != null || drawerOpen.value != 0f
            if (busy) main.postDelayed(this, 1200) else requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), WHERE_REQUEST)
        }
    }

    private val again = Runnable { freshen() }

    private fun freshen() {
        main.removeCallbacks(again)
        if (showsWeather()) {
            Weather.refresh(this)
            // Time moves on also while home stays in front.
            main.postDelayed(again, 600_000)
        }
    }

    override fun onStart() {
        super.onStart()
        Agenda.wake()
        Lock.restore(this)
        Badges.seen = true
        widgets.start()
        main.postDelayed(ahead, 1500)
        if (Store.changedElsewhere) {
            Store.changedElsewhere = false
            store.layout()?.let { screen = it; render() }
        }
        rankAgain()
        clock.run()
        if (!away) return
        away = false
        // Coming back from an app: the home screen settles into place.
        arrive.snapTo(1f)
        arrive.animateTo(0f)
    }

    override fun onStop() {
        super.onStop()
        widgets.stop()
        Badges.seen = false
        main.removeCallbacks(clock)
        main.removeCallbacks(calm)
        main.removeCallbacks(looker)
        main.removeCallbacks(ahead)
        main.removeCallbacks(again)
        hurry(false)
        stopMeter()
        away = true
        touching = false
        // Out of sight, so whatever the app was opened from can go without ceremony.
        cancelDrag()
        showing?.dismiss(atOnce = true)
        dropFolder()
        hideKeyboard()
        drawer?.sleep()
        drawerOpen.snapTo(0f)
    }

    /** The phone is short of memory while something else is in front: what can be built again goes. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (away && level >= TRIM_MEMORY_BACKGROUND) dropDrawer()
    }

    override fun onDestroy() {
        main.removeCallbacks(calm)
        main.removeCallbacks(looker)
        main.removeCallbacks(ahead)
        finder.shutdownNow()
        apps.unwatch(appChanges)
        main.removeCallbacks(reload)
        main.removeCallbacks(settled)
        listOfNotNull(scroll, drawerOpen, folderOpen, arrive, morph).forEach { it.stop() }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The Home button was pressed.
        showing?.dismiss()
        closeFolder()
        closeDrawer()
        if (editing) edit(false)
        if (away) scroll.snapTo(0f) else goTo(0)
        page = 0
    }

    // ---- other screens for other times

    private val clock = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            followClock()
            main.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }

    /** Changes screen when a focus begins or ends. Waits while something is open or being moved, unless [now]. */
    private fun followClock(now: Boolean = false) {
        val due = Focus.due(store.plans, java.time.LocalDateTime.now())
        if (due == store.due) return
        if (!now && (editing || lifted != null || folder != null || showing != null || drawerOpen.target != 0f)) return
        store.due = due
        switchMode(due)
    }

    private fun switchMode(id: String) {
        if (id == store.mode) return
        if (editing) edit(false)
        dropFolder()
        val everyday = store.layoutOf("") ?: screen
        screen = store.switchTo(id) { Focus.first(id, everyday, apps.names, ranked) }
        drawerChanged()
        page = 0
        scroll.snapTo(0f)
        render(glide = true)
        freshen()
    }

    private fun focusSheet() {
        val rows = Rows(this)
        lateinit var fill: () -> Unit
        fun clock(t: Int) = android.text.format.DateFormat.getTimeFormat(this).format(java.util.GregorianCalendar(2000, 0, 1, t / 60, t % 60).time)
        fill = {
            rows.clear()
            rows.section("Now showing")
            for (id in listOf("") + Focus.MODES.map { it.id }) rows.link(Focus.name(id), if (id == store.mode) "✓" else "") {
                showing?.dismiss()
                switchMode(id)
            }
            for (m in Focus.MODES) {
                val p = store.plans.getValue(m.id)
                fun set(new: Focus.Plan) {
                    store.plans = store.plans + (m.id to new)
                    followClock(now = true)
                    fill()
                }
                fun time(at: Int, done: (Int) -> Unit) = android.app.TimePickerDialog(this, { _, h, min -> done(h * 60 + min) }, at / 60, at % 60, android.text.format.DateFormat.is24HourFormat(this)).show()
                rows.section(m.name)
                rows.toggle("Turn on by itself", p.on, if (m.id == "work") "A calendar and your work apps." else "Dark and grey, with only a few apps.") { set(p.copy(on = !p.on)) }
                if (!p.on) continue
                rows.link("From", clock(p.from)) { time(p.from) { set(p.copy(from = it)) } }
                rows.link("Until", clock(p.to)) { time(p.to) { set(p.copy(to = it)) } }
                val names = (1..7).map { java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) }
                val days = when (p.days) {
                    (1..7).toSet() -> "Every day"
                    (1..5).toSet() -> "Weekdays"
                    setOf(6, 7) -> "Weekends"
                    else -> p.days.sorted().joinToString { names[it - 1] }
                }
                rows.link("Days", days) {
                    val on = BooleanArray(7) { it + 1 in p.days }
                    AlertDialog.Builder(this).setTitle(m.name).setMultiChoiceItems(names.toTypedArray(), on) { _, i, yes -> on[i] = yes }
                        .setPositiveButton("Save") { _, _ -> (1..7).filter { on[it - 1] }.toSet().let { if (it.isEmpty()) toast("Choose at least one day") else set(p.copy(days = it)) } }
                        .setNegativeButton("Cancel", null).show()
                }
            }
        }
        fill()
        sheet("Focus", rows)
    }

    // ---- backup

    private fun backUp() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, "prompt-launcher-${java.time.LocalDate.now()}.json"), BACKUP_REQUEST,
            )
        } catch (_: Exception) {
            toast("There's no app to save files with")
        }
    }

    private fun writeBackup(uri: android.net.Uri) {
        val text = Backup.write(store, Weather.city(this), widgets::owner).toString(2)
        thread {
            // "wt" empties the file first, for when an older, longer backup is replaced.
            val done = try { contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }; true } catch (_: Exception) { false }
            main.post { toast(if (done) "Backed up" else "The backup couldn’t be saved there") }
        }
    }

    private fun pickBackup() {
        try {
            // Some file apps don't know what kind of file a backup is.
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), RESTORE_REQUEST)
        } catch (_: Exception) {
            toast("There's no app to open files with")
        }
    }

    private fun readBackup(uri: android.net.Uri) = thread {
        val text = try {
            contentResolver.openInputStream(uri)!!.use { s -> s.readNBytesUpTo(4_000_000).toString(Charsets.UTF_8) }
        } catch (_: Exception) {
            ""
        }
        main.post {
            if (isDestroyed) return@post
            val b = Backup.read(text, apps.ids, widgets::owner)
            if (b == null) toast("That file isn’t a Prompt Launcher backup") else AlertDialog.Builder(this).setTitle("Restore this backup?")
                .setMessage("It replaces your screens, focus times and settings." + if (b.missing > 0) "\n\n${b.missing} apps or widgets in it aren’t on this phone and will be left out." else "")
                .setPositiveButton("Restore") { _, _ -> restore(b) }
                .setNegativeButton("Cancel", null).show()
        }
    }

    private fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(16_384)
        while (out.size() < most) out.write(part, 0, read(part).also { if (it < 0) return out.toByteArray() })
        return out.toByteArray()
    }

    private fun restore(b: Backup.Read) {
        showing?.dismiss(atOnce = true)
        switchMode("")
        for (m in Focus.MODES) store.setAside(m.id, b.layouts[m.id])
        store.plans = Focus.plans(b.plans)
        store.due = ""
        store.hidden = b.hidden
        store.unsuggested = b.unsuggested
        if (b.iconPack.isEmpty() || IconPack.installed(this).any { it.first == b.iconPack }) {
            store.iconPack = b.iconPack
            apps.usePack(b.iconPack)
        }
        if (b.city.isNotEmpty() && b.city != Weather.city(this)) Weather.choose(this, b.city)
        page = 0
        scroll.snapTo(0f)
        apply(b.layouts.getValue(""))
        followClock(now = true)
        toast("Restored")
    }

    // ---- smoothness

    private var meter: Meter? = null
    private var steps: List<Runnable> = emptyList()

    private fun checkSmoothness() {
        showing?.dismiss(atOnce = true)
        if (editing) edit(false)
        if (meter == null) meter = Meter(this, { scroll.value + drawerOpen.value + folderOpen.value }, { checkSmoothness() }, { stopMeter() }).also {
            root.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).also { l -> l.setMargins(dp(16), insets.top + dp(8), dp(16), 0) })
        }
        val m = meter!!
        m.begin()
        steps.forEach { main.removeCallbacks(it) }
        val moves = (0 until 8).map { i -> Runnable { if (views.size > 1) goTo(if (i % 2 == 0) 1 else 0) else if (i % 2 == 0) openDrawer(false) else closeDrawer() } }
        val list = moves.mapIndexed { i, r -> 500L + i * 600 to r } + listOf(
            // The first swipe only wakes the screen up to full speed.
            1050L to Runnable { m.clear() },
            5400L to Runnable { openDrawer(false) }, 6200L to Runnable { closeDrawer() },
            7000L to Runnable { m.done() },
        )
        steps = list.map { it.second }
        list.forEach { (at, r) -> main.postDelayed(r, at) }
    }

    private fun stopMeter() {
        steps.forEach { main.removeCallbacks(it) }
        steps = emptyList()
        meter?.let { root.removeView(it) }
        meter = null
    }

    private fun rankAgain() {
        thread(priority = Thread.MIN_PRIORITY) {
            val now = usage.rank()
            main.post {
                if (isDestroyed) return@post
                val before = wanted().take(12)
                ranked = now
                if (wanted().take(12) == before) return@post
                // Never swap icons under a finger that is moving things.
                if (!editing && lifted == null) blocks.refresh()
            }
        }
    }

    private fun wanted() = (ranked + Preset.SUGGEST).distinct().filter { it !in store.hidden && it !in store.unsuggested && it !in apps.launchers }.mapNotNull { apps[it] }

    override fun suggested(count: Int): List<App> {
        // Apps on later pages still count: a suggestion saves the swipe.
        val seen = screen.dock.toSet() + screen.pages[0].items.mapNotNull { if (it.type == "app") it.app else null }
        return wanted().filter { it.id !in seen }.take(count)
    }

    override fun player(pkg: String) {
        apps[pkg]?.let { launch(it, null) }
    }

    /** The photo widget a picture is being picked for. */
    private var choosing: Item? = null

    private fun replace(old: Item, new: Item) {
        val p = screen.pages.indexOfFirst { p -> old in p.items }
        if (p < 0) return
        apply(screen.copy(pages = screen.pages.mapIndexed { i, page ->
            if (i != p) page else page.copy(items = page.items.toMutableList().also { it[it.indexOf(old)] = new })
        }))
    }

    override fun touched(item: Item) {
        when (item.type) {
            "photo" -> {
                choosing = item
                try {
                    @Suppress("DEPRECATION")
                    pickPicture(PHOTO_REQUEST)
                } catch (_: Exception) {
                    toast("There's no app to pick a photo with")
                }
            }
            "countdown" -> chooseDate(item)
            "screentime" -> if (!usage.hasAccess()) allow("Turn on Prompt Launcher in the list that opens.", Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            "brief", "calendar" -> if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), CALENDAR_REQUEST)
            } else startSafely(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/${System.currentTimeMillis()}")))
        }
    }

    override fun onRequestPermissionsResult(request: Int, names: Array<String>, results: IntArray) {
        if (request == PEOPLE_REQUEST && results.isNotEmpty()) {
            // The search that led here goes on, now with people.
            drawer?.field?.let { it.setText(it.text.toString()); it.setSelection(it.text.length) }
            if (results[0] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(names[0])) toast("You can allow contacts in App info, under Permissions")
            return
        }
        // Nothing is known if the question was interrupted. Then it comes again another time.
        if ((request == PLACE_REQUEST || request == WHERE_REQUEST) && results.isNotEmpty()) {
            Weather.asked(this)
            if (results[0] == PackageManager.PERMISSION_GRANTED) {
                Weather.follow(this, true)
                if (!Where.on(this)) AlertDialog.Builder(this).setMessage("The phone’s location is off. Once it is on, the weather follows you.")
                    .setPositiveButton("Switch on") { _, _ -> switchLocationOn() }.setNegativeButton("Not now", null).show()
            } else if (request == PLACE_REQUEST && !shouldShowRequestPermissionRationale(names[0])) {
                // After two refusals Android doesn't show its question any more.
                AlertDialog.Builder(this).setMessage("Location isn’t allowed yet. In App info, tap Permissions, then Location, then “Allow only while using the app”.")
                    .setPositiveButton("App info") { _, _ -> startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
                    .setNegativeButton("Cancel", null).show()
            }
            return
        }
        if (request != CALENDAR_REQUEST || results.isEmpty()) return
        if (results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) render()
        // Android stops asking after two refusals.
        else if (!shouldShowRequestPermissionRationale(names[0])) toast("You can allow the calendar in App info, under Permissions")
    }

    override fun control(what: String) {
        when (what) {
            "internet" -> startSafely(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS))
            "sound" -> getSystemService(android.media.AudioManager::class.java)
                .adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI)
            "timer" -> startSafely(Intent(android.provider.AlarmClock.ACTION_SHOW_TIMERS))
        }
    }

    private fun chooseDate(item: Item) {
        if (screen.pages.none { item in it.items }) return
        val field = EditText(this).apply { hint = "Name, like Holiday"; setText(item.text.orEmpty()); isSingleLine = true }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Count down to").setView(box)
            .setPositiveButton("Choose date") { _, _ ->
                val now = java.util.Calendar.getInstance()
                android.app.DatePickerDialog(this, { _, y, m, d ->
                    replace(item, item.copy(text = field.text.toString().trim().ifEmpty { "The day" }, format = "%04d-%02d-%02d".format(java.util.Locale.US, y, m + 1, d)))
                }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH), now.get(java.util.Calendar.DAY_OF_MONTH)).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun editStack(item: Item) {
        val names = mapOf("weather" to "Weather", "calendar" to "Calendar", "analog" to "Clock", "rings" to "Rings", "screentime" to "Screen time", "breathe" to "Breathe", "countdown" to "New Year countdown", "brief" to "Brief")
        val on = Layout.CARDS.map { it in item.cards }.toBooleanArray()
        AlertDialog.Builder(this).setTitle("Widgets in this stack")
            .setMultiChoiceItems(Layout.CARDS.map { names[it] }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
            .setPositiveButton("Save") { _, _ ->
                val chosen = Layout.CARDS.filterIndexed { i, _ -> on[i] }
                val cards = item.cards.filter { it in chosen } + chosen.filter { it !in item.cards }
                if (cards.size < 2) toast("A stack needs at least two") else replace(item, item.copy(cards = cards))
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** Grows or shrinks a folder where it is, or moves it to where the new size fits. */
    private fun sizeFolder(at: Place.Cell, side: Int) {
        val item = screen.pages[at.page].items[at.index].copy(w = side, h = side)
        val new = Edit.resize(screen, at, side, side)
            ?: Edit.add(screen.copy(pages = screen.pages.mapIndexed { i, p -> if (i != at.page) p else p.copy(items = p.items.filterIndexed { j, _ -> j != at.index }) }), item, at.page)
        if (new == null) toast("There isn't room") else {
            apply(new)
            new.pages.indexOfFirst { p -> p.items.any { it.type == "folder" && it.apps == item.apps } }.let { if (it >= 0 && it != page) goTo(it) }
        }
    }

    override fun weather() {
        Weather.opened(this)
        val panel = Forecast(this, object : Forecast.Does {
            override fun follow(on: Boolean) {
                if (!on || Where.allowed(this@HomeActivity)) return Weather.follow(this@HomeActivity, on)
                Weather.wanted(this@HomeActivity)
                requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), PLACE_REQUEST)
            }

            override fun chooseCity() = this@HomeActivity.chooseCity()
            override fun switchLocationOn() = this@HomeActivity.switchLocationOn()
            override fun source() { startSafely(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://open-meteo.com/"))) }
        })
        val title = sheet("Weather", panel).heading
        title.compoundDrawablePadding = dp(8)
        title.isSingleLine = true
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        panel.titled = { name, here, doing ->
            title.text = if (doing.isEmpty()) name else android.text.SpannableStringBuilder("$name   $doing").apply {
                for (span in listOf(android.text.style.RelativeSizeSpan(0.7f), android.text.style.ForegroundColorSpan(0x99FFFFFF.toInt()))) setSpan(span, name.length, length, 0)
            }
            title.setCompoundDrawablesRelative(if (here) getDrawable(R.drawable.ic_here)!!.apply { setBounds(0, 0, dp(18), dp(18)) } else null, null, null, null)
        }
    }

    private fun switchLocationOn() { startSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }

    private fun chooseCity() {
        val field = EditText(this).apply { setText(Weather.city(context)); isSingleLine = true; selectAll() }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Weather for which city?").setView(box)
            .setMessage("You can add a region or country, like Paris, Texas. Only the city is sent to Open-Meteo.com.")
            .setPositiveButton("Save") { _, _ ->
                val city = field.text.toString().trim()
                if (city.isNotEmpty()) Weather.look(city) { spot, trouble -> if (spot != null) Weather.choose(this, city, spot) else toast(trouble) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** Whether dark writing suits the wallpaper. */
    private fun lightWallpaper(): Boolean {
        glare = false
        if (Live.on(this)) Live.back(this)?.let { back ->
            val l = Color.luminance(back)
            glare = l > 0.7f
            return l > 0.35f
        }
        if (Build.VERSION.SDK_INT < 27) return false
        val c = try {
            WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Exception) {
            null
        } ?: return false
        val dark = Build.VERSION.SDK_INT >= 31 && c.colorHints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        return dark || c.primaryColor.luminance() > 0.35f
    }

    private var darkInk = false

    /** The live wallpaper is so bright that white text would vanish on it, even if white was chosen. */
    private var glare = false
        set(v) { field = v; whiteBehind = v }
    private fun suits() = screen.theme.text == "auto" || (glare && Color.luminance(Color.parseColor(screen.theme.text)) > 0.6f)

    private fun fitWallpaper(live: Boolean = false) {
        toast("Pick your wallpaper picture")
        try {
            @Suppress("DEPRECATION")
            pickPicture(if (live) LIVE_REQUEST else WALLPAPER_REQUEST)
        } catch (_: Exception) {
            toast("There's no app to pick a picture with")
        }
    }

    /** The tallest stretch of rows on the first page with nothing in them, in window coordinates. */
    fun gap(): RectF {
        val v = views[0]
        val free = (0 until v.page.rows).map { y -> v.page.items.none { y >= it.y && y < it.y + it.h } }
        var from = 0
        var count = 0
        var run = 0
        free.forEachIndexed { y, empty ->
            run = if (empty) run + 1 else 0
            if (run > count) { count = run; from = y - run + 1 }
        }
        val r = if (count == 0) v.cell(0, 0, v.page.cols, v.page.rows) else v.cell(0, from, v.page.cols, count)
        // Not inWindow(), which would include the page's place while it slides.
        val p = pager.inWindow()
        r.offset(p.left + v.left, p.top + v.top)
        return r.apply { inset(dp(4).toFloat(), dp(12).toFloat()) }
    }

    fun fit(picture: Bitmap, found: Fit.Found = Fit.find(picture), live: Boolean = false): FitDialog {
        if (editing) edit(false)
        closeFolder()
        showing?.dismiss(atOnce = true)
        page = 0
        scroll.snapTo(0f)
        val front = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val measure = View.MeasureSpec.EXACTLY
        // Leaving edit mode changes the page's size, which has to settle before it is drawn.
        root.measure(View.MeasureSpec.makeMeasureSpec(root.width, measure), View.MeasureSpec.makeMeasureSpec(root.height, measure))
        root.layout(root.left, root.top, root.right, root.bottom)
        home.draw(Canvas(front))
        return FitDialog(this, picture, found, gap(), front, if (live) "Bring to Life" else "Set Wallpaper") { if (live) bringToLife(it) else useWallpaper(it) }.also { it.show() }
    }

    /** Gives the picture to the live wallpaper, and lets Android ask to turn that on if it isn't yet. */
    private fun bringToLife(b: Bitmap) = kotlin.concurrent.thread {
        val done = try { Live.use(this, b); true } catch (_: Exception) { false }
        main.post {
            when {
                !done -> toast("The picture couldn’t be saved")
                Live.on(this) -> toast("Wallpaper changed")
                !startSafely(Live.preview(this)) && !startSafely(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) -> toast("This phone doesn’t offer live wallpapers")
            }
        }
    }

    private fun useWallpaper(b: Bitmap) = kotlin.concurrent.thread {
        val done = try {
            val m = WallpaperManager.getInstance(this)
            m.suggestDesiredDimensions(b.width, b.height)
            // The lock screen keeps its own picture.
            m.setBitmap(b, null, false, WallpaperManager.FLAG_SYSTEM) != 0
        } catch (_: Exception) {
            false
        }
        main.post { toast(if (done) "Wallpaper set" else "The phone didn’t allow changing the wallpaper") }
        // Its colours are worked out a moment later, and decide between black and white text.
        main.postDelayed({
            if (!isDestroyed && lightWallpaper() != darkInk) {
                darkInk = !darkInk
                render()
            }
        }, 1500)
    }

    /** The theme with an actual colour in place of "auto". */
    private fun look(): Theme = screen.theme.let { if (suits()) it.copy(text = if (darkInk) "#1C1C1E" else "#FFFFFF") else it }

    override fun widget(id: Int) = widgets.view(id)
    override fun shortcut(item: Item) {
        apps.openShortcut(item.app!!, item.shortcut!!)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            showing != null -> showing?.dismiss()
            folder != null -> closeFolder()
            // One step at a time: the keyboard, what was typed, the drawer.
            drawerOpen.target > 0f -> drawer?.let { d ->
                if (d.typing) hideKeyboard() else if (d.searching) d.field.text.clear() else closeDrawer()
            }
            editing -> edit(false)
            page != 0 -> goTo(0)
        }
    }

    // ---- drawing the home screen

    /** Rebuilds the screen. With [glide], things that exist before and after travel to their new places. */
    private fun render(glide: Boolean = false, dropped: Map<String, RectF> = emptyMap()) {
        val before = if (glide) positions() + dropped else emptyMap()
        morph?.stop()
        page = page.coerceIn(0, screen.pages.lastIndex)
        val theme = look()
        blocks = Blocks(this, apps, theme, this, editing)
        apps.preload(theme.iconShape) { main.post(ahead) }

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
            PageView(this, p, editing, blocks::build).also {
                // With half a gutter, cards start 16dp in, like the dock.
                pager.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).also { l -> l.setMargins(dp(10), dp(6), dp(10), 0) })
            }
        }
        pager.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) placePages(scroll.value) }

        banner = if (!editing && !bannerClosed && !isDefault()) homeBanner() else null
        banner?.let { b ->
            home.addView(b, 0, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.setMargins(dp(14), dp(8), dp(14), 0) })
        }

        dots = null
        pill = null
        val searchable = !editing && screen.pages.none { p -> p.items.any { it.type == "search" } }
        if (views.size > 1 || searchable) home.addView(FrameLayout(this).apply {
            if (views.size > 1) addView(Dots(context, views.size, Color.parseColor(theme.text)).also { dots = it }, FrameLayout.LayoutParams(MATCH_PARENT, dp(18), Gravity.CENTER))
            if (searchable) addView(searchRow().also { pill = it }, FrameLayout.LayoutParams(WRAP_CONTENT, dp(32), Gravity.CENTER))
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))
        if (pill != null) dots?.alpha = 0f
        if (editing) home.addView(editBar(), 0, LinearLayout.LayoutParams(MATCH_PARENT, dp(52)))
        dock = LinearLayout(this).apply {
            setPadding(dp(8), dp(10), dp(8), dp(10))
            clipChildren = false
            clipToPadding = false // badges hang over the top
            background = frosted(dp(34).toFloat())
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
        if (dockItems.isNotEmpty() || editing) {
            home.addView(dock, LinearLayout.LayoutParams(MATCH_PARENT, dp(84)).also { it.setMargins(dp(16), dp(4), dp(16), dp(8)) })
        }
        hideSource()
        if (!scroll.running) scroll.snapTo(page.toFloat()) else placePages(scroll.value)
        if (glide) glideFrom(before)
        placeHome()
    }

    /** While a focus is on, its symbol sits beside the search button. */
    private fun searchRow(): View {
        val mode = Focus.mode(store.mode) ?: return searchButton()
        return LinearLayout(this).apply {
            addView(android.widget.ImageView(context).apply {
                contentDescription = "Focus: ${mode.name}"
                setImageResource(mode.icon)
                setColorFilter(Color.parseColor(look().text))
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = frosted(dp(16).toFloat())
                setOnClickListener { focusSheet() }
            }, LinearLayout.LayoutParams(dp(32), dp(32)).also { it.marginEnd = dp(8) })
            addView(searchButton(), LinearLayout.LayoutParams(WRAP_CONTENT, dp(32)))
        }
    }

    /** The small capsule above the dock. */
    private fun searchButton() = TextView(this).apply {
        text = "Search"
        textSize = 13f
        gravity = Gravity.CENTER
        typeface = Face.medium
        val ink = Color.parseColor(look().text)
        setTextColor(ink)
        setPadding(dp(13), 0, dp(15), 0)
        background = frosted(dp(16).toFloat())
        val glass = getDrawable(R.drawable.ic_search)!!.mutate().apply { setBounds(0, 0, dp(13), dp(13)); setTint(ink) }
        setCompoundDrawablesRelative(glass, null, null, null)
        compoundDrawablePadding = dp(5)
        setOnClickListener { openDrawer(true) }
    }

    private fun Item.identity() = when (type) {
        "app" -> "app:$app"
        "folder", "text", "photo", "countdown" -> "$type:$text"
        "stack" -> "stack:$cards"
        "widget" -> "widget:$widget"
        "shortcut" -> "shortcut:$shortcut"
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

    private var wallpaperAt = -1f
    private var blurred = 0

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

    private var pill: View? = null
    private val settled = Runnable {
        dots?.animate()?.alpha(0f)?.setDuration(250)?.start()
        pill?.animate()?.alpha(1f)?.setDuration(250)?.start()
    }

    private fun goTo(to: Int, velocity: Float = 0f) {
        page = to.coerceIn(0, views.lastIndex)
        scroll.animateTo(page.toFloat(), velocity)
    }

    /** The home screen sinks back and blurs behind an open drawer or folder. */
    private fun placeHome() {
        val drawer = drawerOpen.value.coerceIn(0f, 1f)
        val folder = folderOpen.value.coerceIn(0f, 1f)
        val menu = overlayDepth.coerceIn(0f, 1f)
        val depth = maxOf(drawer, folder, menu * 0.7f)
        val scale = 1 - 0.07f * maxOf(drawer, folder) - 0.12f * arrive.value
        home.scaleX = scale
        home.scaleY = scale
        home.alpha = ((1 - drawer * 1.15f) * (1 - 0.85f * folder) * (1 - 0.35f * menu) * (1 - 0.8f * arrive.value)).coerceIn(0f, 1f)
        // Behind the open drawer nothing can be seen, so nothing there needs to tick or be drawn.
        val seen = if (home.alpha > 0f) View.VISIBLE else View.INVISIBLE
        if (home.visibility != seen) home.visibility = seen
        // Status bar icons go dark on a light wallpaper, unless something dark covers it.
        val light = darkInk && suits() && depth < 0.35f
        val bars = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        @Suppress("DEPRECATION")
        window.decorView.let { v ->
            val want = if (light) v.systemUiVisibility or bars else v.systemUiVisibility and bars.inv()
            if (want != v.systemUiVisibility) v.systemUiVisibility = want
        }
        if (Build.VERSION.SDK_INT >= 31) {
            // The drawer covers what is behind it by itself. Blurring is the dearest thing on the screen, so it changes in steps.
            val r = (maxOf(folder, menu * 0.7f) * 11).roundToInt()
            if (r != blurred) home.setRenderEffect(if (r == 0) null else (r * dp(2)).toFloat().let { RenderEffect.createBlurEffect(it, it, Shader.TileMode.CLAMP) })
            blurred = r
        }
    }

    private fun apply(new: Layout, dropped: Map<String, RectF> = emptyMap()) {
        store.save(new, undoable = screen)
        show(new)
        render(glide = true, dropped)
    }

    private fun show(new: Layout) {
        val same = new.theme == screen.theme
        screen = new
        if (!same) drawerChanged()
    }

    private fun undo() {
        val old = store.undo()
        if (old == null) toast("Nothing to undo") else {
            val open = folderItem()
            show(old)
            render(glide = true)
            if (folder != null) {
                // The same folder may be somewhere else, or hold other apps, in the older screen.
                if (open != null) findFolder(open)
                val now = folderItem()
                if (now == null) closeFolder() else {
                    folderName?.setText(now.text ?: "Folder")
                    refreshFolder()
                }
            }
        }
    }

    private fun edit(on: Boolean) {
        editing = on
        if (!on) {
            val open = folderItem()
            val tidy = Edit.tidy(screen)
            if (tidy != screen) {
                screen = tidy
                store.save(tidy, null)
                if (folder != null && open != null) findFolder(open)
            }
        }
        render(glide = true)
        refreshFolder()
        if (page.toFloat() != scroll.target) goTo(page)
    }

    // ---- Blocks.Actions

    override fun open(app: App, from: View) {
        if (editing) return
        drawer?.let { if (drawerOpen.target > 0f && it.query.isNotEmpty()) store.picked(it.query, app.id) }
        launch(app, from)
    }
    override fun ask() = showAsk()
    override fun drawer(search: Boolean) = openDrawer(search)

    private fun launch(app: App, from: View?) {
        // Android remembers a keyboard that was up when home was left, and brings it back with home.
        hideKeyboard()
        if (apps.open(app, from)) store.opened(app.id)
    }

    // ---- folders

    private var folder: FrameLayout? = null
    private var folderPanel: View? = null
    private var folderGrid: FolderGrid? = null
    private var folderScroll: ScrollView? = null
    private var folderBar: View? = null
    private var folderName: EditText? = null
    private var folderFrom = RectF()
    private var folderAt = Place.Cell(0, 0)

    private fun folderItem() = screen.pages.getOrNull(folderAt.page)?.items?.getOrNull(folderAt.index)?.takeIf { it.type == "folder" }
    private fun folderApps() = folderItem()?.apps.orEmpty().mapNotNull { apps[it] }

    override fun openFolder(item: Item, from: View) {
        val index = screen.pages[page].items.indexOf(item)
        if (folder != null || index < 0) return
        folderAt = Place.Cell(page, index)
        folderFrom = from.inWindow()
        val title = EditText(this).apply {
            setText(item.text ?: "Folder")
            textSize = 28f
            gravity = Gravity.CENTER
            background = null
            isSingleLine = true
            setTextColor(Color.WHITE)
            contentDescription = "Folder name"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setPadding(0, 0, 0, dp(14))
            setOnEditorActionListener { _, _, _ -> saveName(); folder?.requestFocus(); hideKeyboard(this); true }
        }
        val icons = Blocks(this, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0, font = "sans"), this)
        val grid = FolderGrid(this, object : FolderGrid.Actions {
            override fun build(app: App) = icons.docked(app, labels = true)
            override fun remove(app: String) = remove(Place.InFolder(folderAt.page, folderAt.index, app))
            override fun held(app: String?, frame: FrameLayout?) {
                if (app != null && frame != null) {
                    root.hold(Held(Place.InFolder(folderAt.page, folderAt.index, app), Item("app", 0, 0, 1, 1, app = app), frame, frame.anchor))
                } else if (!editing) {
                    root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    edit(true)
                }
            }
        })
        val list = ScrollView(this).apply {
            background = GradientDrawable().apply { setColor(0x59FFFFFF); cornerRadius = dp(32).toFloat() }
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            addView(grid)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0))
        }
        val cover = FrameLayout(this).apply {
            setBackgroundColor(0x59000000)
            isFocusableInTouchMode = true
            setPadding(0, insets.top, 0, insets.bottom)
            setOnClickListener { closeFolder() }
            addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).also { it.setMargins(dp(22), 0, dp(22), 0) })
        }
        folder = cover
        folderPanel = panel
        folderGrid = grid
        folderScroll = list
        folderName = title
        refreshFolder()
        cover.alpha = 0f
        root.addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        cover.requestFocus()
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeFolder(folderOpen.value) }
        folderOpen.animateTo(1f)
    }

    private fun saveName() {
        val name = folderName?.text?.toString()?.trim().orEmpty()
        val item = folderItem() ?: return
        if (name.isEmpty() || name == item.text) return
        val new = Edit.rename(screen, folderAt.page, folderAt.index, name)
        store.save(new, undoable = screen)
        screen = new
        render()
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
        val f = folder ?: return
        if (folderOpen.target == 0f) return
        hideKeyboard(f)
        saveName()
        folderOpen.animateTo(0f) { dropFolder() }
    }

    private fun dropFolder() {
        folder?.let { root.removeView(it) }
        folder = null
        folderPanel = null
        folderGrid = null
        folderScroll = null
        folderBar = null
        folderName = null
        folderOpen.snapTo(0f)
    }

    // ---- gestures

    private fun gesture(name: String) {
        when (val a = screen.gestures[name] ?: "none") {
            "drawer" -> openDrawer(false)
            "search" -> openDrawer(true)
            "ask" -> showAsk()
            "notifications" -> pullDown()
            "lock" -> if (!Lock.go(this)) askHowToLock()
            "none" -> Unit
            else -> apps[a.removePrefix("app:")]?.let { launch(it, null) }
        }
    }

    /** Android has no public way to do this; launchers have always used this one. */
    @SuppressLint("WrongConstant", "PrivateApi")
    private fun pullDown() {
        try {
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar"))
        } catch (_: Exception) {
            toast("This phone doesn't allow that gesture")
        }
    }

    private enum class Drag { NONE, PAGES, DRAWER, LEAVES, OTHER }

    /** Watches every touch. Once a touch is clearly a swipe it is taken from the views below and moves the screen directly. */
    @SuppressLint("ViewConstructor")
    private inner class Root : FrameLayout(this@HomeActivity) {
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var drag = Drag.NONE
        private var decided = false
        private var held = false
        private var downX = 0f
        private var downY = 0f
        private var startX = 0f
        private var startY = 0f
        private var from = 0f
        private var fromPage = 0
        private var speed: VelocityTracker? = null

        /** Something held down: moving on picks it up. */
        private var armed: Held? = null
        private var touched: Held? = null
        private var editTouch = false
        private var downTime = 0L
        private var x = 0f
        private var y = 0f

        /** True while the home screen itself is in front. */
        private val front get() = folder == null && drawerOpen.target == 0f && showing == null

        /** When the last swipe up or down at home ended, and which way it went. */
        private var swipedAt = 0L
        private var swiped = 0f
        private val active get() = front && !editing
        private val drawerReach get() = height * 0.65f

        private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) {
                if (!front || drag != Drag.NONE || lifted != null) return
                val what = hit(e.x, e.y)
                when {
                    editing -> (what ?: return).let { if (e.y >= pagerTop()) hold(it) }
                    what == null -> {
                        held = true
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        edit(true)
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
            if (editing) lift(what, downX, downY, x, y) else {
                armed = what
                itemMenu(what)
            }
        }

        private fun pagerTop() = pager.inWindow().top

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            x = ev.x
            y = ev.y
            touching = ev.actionMasked != MotionEvent.ACTION_UP && ev.actionMasked != MotionEvent.ACTION_CANCEL
            if (ev.actionMasked != MotionEvent.ACTION_MOVE) hurry(true)
            if (lifted != null && ev.actionMasked != MotionEvent.ACTION_DOWN) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> carry(x, y)
                    MotionEvent.ACTION_UP -> drop()
                    MotionEvent.ACTION_CANCEL -> cancelDrag()
                }
                super.dispatchTouchEvent(ev)
                return true
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag = Drag.NONE
                    decided = false
                    held = false
                    armed = null
                    cancelDrag()
                    downTime = ev.eventTime
                    editTouch = editing && front && ev.y >= pagerTop()
                    touched = if (editTouch) hit(ev.x, ev.y) else null
                    downX = ev.x
                    downY = ev.y
                    startX = ev.x
                    startY = ev.y
                    fromPage = page
                    speed?.recycle()
                    speed = VelocityTracker.obtain()
                    // Catch a page that is still visibly moving.
                    if (front && scroll.running && abs(scroll.value - scroll.target) > 0.02f) grab(Drag.PAGES, ev)
                }
                MotionEvent.ACTION_MOVE -> {
                    val a = armed
                    if (a != null) {
                        if (maxOf(abs(ev.x - downX), abs(ev.y - downY)) > slop) {
                            armed = null
                            lift(a, downX, downY, x, y)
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

        private fun decide(ev: MotionEvent) {
            val dx = ev.x - downX
            val dy = ev.y - downY
            if (maxOf(abs(dx), abs(dy)) <= slop) return
            decided = true
            val sideways = abs(dx) > abs(dy)
            val d = drawer
            if (d != null && drawerOpen.target > 0f && folder == null && showing == null) {
                val pages = !d.searching && !d.keeps(downX, downY)
                when {
                    d.overLetters(downX, downY) -> Unit
                    // Swiped once more because the drawer didn't seem to come: that is no wish to do something in it.
                    !sideways && swiped * dy > 0 && downTime - swipedAt < 700 -> held = true
                    sideways -> if (pages) {
                        hideKeyboard()
                        grab(Drag.LEAVES, ev)
                    }
                    // The keyboard goes first, and leaves what is behind it in full sight.
                    d.typing && (if (dy < 0) pages else d.canPull()) -> {
                        held = true
                        hideKeyboard()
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
                        hideKeyboard()
                        grab(Drag.DRAWER, ev)
                    }
                }
                return
            }
            when {
                editTouch -> {
                    val t = touched
                    val flick = sideways && views.size > 1 && ev.eventTime - downTime < 130
                    if (t != null && !flick) {
                        held = true
                        lift(t, downX, downY, x, y)
                    } else if (sideways) grab(Drag.PAGES, ev)
                }
                active && sideways -> grab(Drag.PAGES, ev)
                active && scrolls(downX, downY) -> Unit
                active && dy < 0 && screen.gestures["swipeUp"] == "drawer" -> {
                    buildDrawer().wake()
                    grab(Drag.DRAWER, ev)
                }
                active -> grab(Drag.OTHER, ev)
            }
        }

        /** True over a list inside another app's widget, which then gets the finger to itself. */
        private fun scrolls(x: Float, y: Float): Boolean {
            val h = hit(x, y) ?: return false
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
                Drag.PAGES -> { scroll.stop(); from = scroll.value }
                Drag.DRAWER -> { drawerOpen.stop(); from = drawerOpen.value }
                Drag.LEAVES -> drawer?.leaves?.let { fromPage = it.current; it.spring.stop(); from = it.spring.value }
                else -> Unit
            }
        }

        private fun move(ev: MotionEvent) {
            when (drag) {
                Drag.PAGES -> scroll.snapTo(Spring.rubberBand(from - (ev.x - downX) / width, 0f, views.lastIndex.toFloat()))
                Drag.LEAVES -> drawer?.leaves?.let { it.spring.follow(Spring.rubberBand(from - (ev.x - downX) / width, 0f, it.pages.lastIndex.toFloat())) }
                Drag.DRAWER -> drawerOpen.follow(Spring.rubberBand(from - (ev.y - downY) / drawerReach, 0f, 1f))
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
            val across = (startX - ev.x) / width
            // Android took the finger for itself, to go back or to another app: nothing was meant for here.
            val taken = ev.actionMasked == MotionEvent.ACTION_CANCEL
            when (drag) {
                Drag.PAGES -> {
                    val v = -pace(s.xVelocity, ev.x - startX, ev) / width
                    val to = if (taken) fromPage else Math.round(from + across + v * 0.18f).coerceIn(fromPage - 1, fromPage + 1)
                    goTo(to, if (taken) 0f else v.coerceIn(-12f, 12f))
                    // Pulling past the last page brings in all apps, like the App Library.
                    val pulled = from - (ev.x - downX) / width - views.lastIndex
                    if (!editing && fromPage == views.lastIndex && ev.actionMasked == MotionEvent.ACTION_UP && pulled > 0.3f) openDrawer(false)
                }
                Drag.LEAVES -> drawer?.leaves?.let {
                    val v = -pace(s.xVelocity, ev.x - startX, ev) / width
                    val to = if (taken) fromPage else Math.round(from + across + v * 0.18f).coerceIn(fromPage - 1, fromPage + 1)
                    it.go(to, if (taken) 0f else v.coerceIn(-12f, 12f))
                    // Pulling past the first page goes back home, the way pulling past home's last page came here.
                    if (fromPage == 0 && ev.actionMasked == MotionEvent.ACTION_UP && from - (ev.x - downX) / width < -0.3f) closeDrawer()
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
                    if (open) drawerOpen.animateTo(1f, v.coerceIn(-10f, 10f)) else closeDrawer(v.coerceIn(-10f, 10f))
                }
                Drag.OTHER -> {
                    val dy = ev.y - downY
                    if (ev.actionMasked == MotionEvent.ACTION_UP && abs(dy) > dp(48)) {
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

        override fun onInterceptTouchEvent(ev: MotionEvent) = drag != Drag.NONE || held || editTouch || lifted != null

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent) = true
    }

    private fun startSafely(i: Intent) = try {
        startActivity(i)
        true
    } catch (_: Exception) {
        false
    }

    // ---- menus

    private fun <T : Overlay> front(o: T): T {
        showing?.dismiss(atOnce = true)
        showing = o
        o.show(root)
        return o
    }

    private fun pop(anchor: RectF, picture: Bitmap?, choices: List<Choice>) {
        lateinit var menu: PopMenu
        menu = PopMenu(this, anchor, picture, insets, choices, { overlayDepth = it; placeHome() }) { if (showing === menu) showing = null }
        front(menu)
    }

    private fun itemMenu(h: Held) {
        val app = h.item.app?.let { apps[it] }
        val from = h.from
        val list = mutableListOf<Choice>()
        if (app != null) {
            apps.shortcuts(app).forEach { (name, start) -> list += Choice(name, R.drawable.ic_apps, action = start) }
            if (from == Place.New) list += Choice("Add to Home Screen", R.drawable.ic_plus) { closeDrawer(); add(h.item) }
            if (from is Place.Cell) list += Choice("Rename", R.drawable.ic_edit) { rename(from) }
            if (from == Place.New) {
                if (h.suggested) list += Choice("Don't Suggest", R.drawable.ic_hide) { store.unsuggested += app.id; blocks.refresh() }
                else list += Choice("Hide App", R.drawable.ic_hide) {
                    store.hidden += app.id
                    drawerChanged()
                    blocks.refresh()
                    toast("Hidden. Bring it back in Settings.")
                }
            }
            list += Choice("App Info", R.drawable.ic_info) { apps.details(app) }
        }
        if (from is Place.Cell && h.item.type == "folder") {
            list += Choice("Rename Folder", R.drawable.ic_edit) {
                views.getOrNull(from.page)?.let { openFolder(h.item, it.frame(from.index).anchor) }
                folderName?.let { f ->
                    f.requestFocus()
                    f.selectAll()
                    f.post { getSystemService(InputMethodManager::class.java).showSoftInput(f, 0) }
                }
            }
        }
        if (from is Place.Cell && h.item.type == "folder") {
            val big = h.item.w >= 2 && h.item.h >= 2
            list += Choice(if (big) "Small Folder" else "Big Folder", if (big) R.drawable.ic_apps else R.drawable.ic_widgets) { sizeFolder(from, if (big) 1 else 2) }
        }
        if (from is Place.Cell && h.item.type == "stack") list += Choice("Edit Stack", R.drawable.ic_edit) { editStack(h.item) }
        if (from is Place.Cell && h.item.type == "photo") list += Choice("Choose Photo", R.drawable.ic_edit) { touched(h.item) }
        if (from is Place.Cell && h.item.type == "countdown") list += Choice("Change Date", R.drawable.ic_edit) { touched(h.item) }
        if (from is Place.Cell && app == null && h.item.type != "folder" && h.item.type != "shortcut") {
            fun size(name: String, icon: Int, dw: Int, dh: Int) {
                val now = screen.pages[from.page].items[from.index]
                val new = Edit.resize(screen, from, now.w + dw, now.h + dh) ?: return
                list += Choice(name, icon) { apply(new) }
            }
            size("Wider", R.drawable.ic_wide, 1, 0)
            size("Narrower", R.drawable.ic_wide, -1, 0)
            size("Taller", R.drawable.ic_tall, 0, 1)
            size("Shorter", R.drawable.ic_tall, 0, -1)
        }
        if (from != Place.New && !editing) list += Choice(if (from is Place.InFolder) "Edit Folder" else "Edit Home Screen", R.drawable.ic_apps) { edit(true) }
        if (from != Place.New) {
            list += Choice(if (from is Place.InFolder) "Remove from Folder" else "Remove from Home Screen", R.drawable.ic_remove, danger = true) { remove(from) }
        }
        if (app != null && apps.removable(app)) list += Choice("Uninstall", R.drawable.ic_trash, danger = true) { apps.uninstall(app) }
        pop(h.rect, h.picture, list)
    }

    private fun rename(at: Place.Cell) {
        val item = screen.pages[at.page].items[at.index]
        val field = EditText(this).apply { setText(item.text ?: apps[item.app!!]?.label); isSingleLine = true; selectAll() }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Rename").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val pages = screen.pages.mapIndexed { i, p ->
                    if (i != at.page) p else p.copy(items = p.items.map { if (it == item) it.copy(text = field.text.toString().trim().ifEmpty { null }) else it })
                }
                apply(screen.copy(pages = pages))
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun moreMenu(from: View) = pop(
        from.inWindow(), null,
        listOf(
            Choice("Ask Claude", R.drawable.ic_ask) { showAsk() },
            Choice("Focus", R.drawable.ic_night) { focusSheet() },
            Choice("Fit Wallpaper", R.drawable.ic_image) { fitWallpaper() },
            Choice("Live Wallpaper", R.drawable.ic_live) { fitWallpaper(live = true) },
            Choice("Change Wallpaper", R.drawable.ic_image) { startSafely(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
            Choice("Paste a Layout", R.drawable.ic_paste) { paste() },
            Choice("Settings", R.drawable.ic_settings) { settings() },
        ),
    )

    // ---- editing by hand

    private fun editBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), dp(6), dp(14), dp(2))
        addView(barButton("Add", R.drawable.ic_plus) { gallery() })
        addView(barButton("Undo", R.drawable.ic_undo) { undo() })
        addView(barButton("More", R.drawable.ic_more) { moreMenu(it) })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(doneButton())
    }

    private fun glass() = GradientDrawable().apply { setColor(0x8C505055.toInt()); cornerRadius = dp(18).toFloat() }

    private fun barButton(name: String, icon: Int, action: (View) -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setPadding(dp(15), dp(8), dp(15), dp(8))
        background = glass()
        contentDescription = name
        setOnClickListener { action(it) }
        layoutParams = LinearLayout.LayoutParams(dp(50), dp(36)).also { it.marginEnd = dp(8) }
    }

    private fun doneButton() = TextView(this).apply {
        text = "Done"
        textSize = 16f
        typeface = Face.medium
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(18), 0, dp(18), 0)
        background = glass()
        setOnClickListener { edit(false) }
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(36))
    }

    /** Everything that can be added besides apps, shown as it will look. */
    private fun gallery() {
        lateinit var sheet: Sheet
        val look = Blocks(this, apps, screen.theme.copy(text = "#FFFFFF", labels = false), this, editing = true)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun card(name: String, shown: View, high: Int, action: () -> Unit) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(Preview(context).apply {
                background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = dp(22).toFloat() }
                setPadding(dp(12), dp(10), dp(12), dp(10))
                contentDescription = "Add $name"
                addView(shown, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                setOnClickListener { sheet.dismiss(); action() }
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(high)))
            addView(TextView(context).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xB3FFFFFF.toInt())
                setPadding(0, dp(6), 0, dp(14))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        fun row(vararg cards: View) = list.addView(LinearLayout(this).apply {
            cards.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).also { l -> l.setMargins(dp(6), 0, dp(6), 0) }) }
        })
        fun symbol(icon: Int) = ImageView(this).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fun block(name: String, item: Item, high: Int) = card(name, look.build(item), high) {
            add(item.copy(w = minOf(item.w, screen.pages[page].cols)))
        }
        row(
            card("Apps", symbol(R.drawable.ic_apps), 72) { chooseApps() },
            card("Widgets", symbol(R.drawable.ic_widgets), 72) { chooseWidget() },
            card("Page", symbol(R.drawable.ic_plus), 72) {
                if (screen.pages.size >= Edit.PAGES) toast("That's the most pages there can be") else {
                    apply(Edit.newPage(screen))
                    goTo(views.lastIndex)
                }
            },
        )
        row(block("Suggestions", Item("suggestions", 0, 0, 4, 1), 104))
        row(block("Big clock", Item("hero", 0, 0, 4, 2), 170))
        row(block("Now playing", Item("music", 0, 0, 4, 1), 108))
        row(block("Weather this week", Item("weather", 0, 0, 4, 2), 190))
        row(block("Weather", Item("weather", 0, 0, 2, 2), 150), block("Rings", Item("rings", 0, 0, 2, 2), 150))
        val stack = Item("stack", 0, 0, 2, 2, cards = listOf("weather", "calendar", "rings", "screentime"))
        row(block("Stack: swipe up and down", stack, 150), block("Photo", Item("photo", 0, 0, 2, 2), 150))
        row(block("Brief", Item("brief", 0, 0, 4, 2), 170))
        row(block("Controls", Item("controls", 0, 0, 4, 1), 108))
        row(block("Screen time", Item("screentime", 0, 0, 2, 2), 150), block("Countdown", Item("countdown", 0, 0, 2, 2), 150))
        row(block("Breathe", Item("breathe", 0, 0, 2, 2), 150), View(this))
        row(block("Calendar and month", Item("calendar", 0, 0, 4, 2), 190))
        row(block("Calendar", Item("calendar", 0, 0, 2, 2), 150), block("Clock", Item("analog", 0, 0, 2, 2), 150))
        row(block("Time", Item("clock", 0, 0, 4, 1), 84), block("Date", Item("date", 0, 0, 4, 1), 84))
        row(block("Battery", Item("battery", 0, 0, 2, 1), 84), card("Text", look.build(Item("text", 0, 0, 4, 1, text = "Abc")), 84) { askText() })
        row(block("Search bar", Item("search", 0, 0, 4, 1), 84))
        row(block("Ask Claude", Item("ask", 0, 0, 4, 1), 84))
        sheet = sheet("Add to Home Screen", list)
    }

    private fun sheet(title: String, content: View, done: (() -> Unit)? = null): Sheet {
        lateinit var s: Sheet
        s = Sheet(this, title, insets.bottom, content, done, { overlayDepth = it; placeHome() }) { if (showing === s) showing = null }
        return front(s)
    }

    /** Ticks for everything on the home screen, with the apps used most next. */
    private fun chooseApps() {
        val before = Edit.apps(screen).filter { it in apps.ids }.toSet()
        val suggestions = wanted().filter { it.id !in before }.take(10)
        val later = suggestions.map { it.id }.toSet()
        val here = apps.all.filter { it.id in before }
        val often = ranked.take(10).toSet()
        val known = ranked.toSet()
        lateinit var s: Sheet
        fun title(n: Int) = if (n == 1) "1 app selected" else "$n apps selected"
        val list = TickList(
            this,
            listOf("On your home screen" to here, "Suggestions" to suggestions, "All apps" to apps.all.filter { it.id !in before && it.id !in later && it.id !in store.hidden }),
            before, { apps.icon(it, screen.theme.iconShape) },
            { if (it.id in often) "Often used" else if (known.size >= 15 && it.id !in known) "Rarely used" else null },
        ) { s.heading.text = title(it.size) }
        s = sheet(title(before.size), list) {
            // In the order they are used, so the best ones get the first gaps.
            val order = ranked + apps.all.map { it.id }
            val new = Edit.choose(screen, order.distinct().filter { it in list.ticked }, page)
            if (new == null) toast("There isn't room for that many") else if (new != screen) apply(new)
        }
    }

    private fun chooseWidget() {
        val all = widgets.all()
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var s: Sheet
        val grid = screen.pages[page]
        val cellW = views[page].width / grid.cols.toFloat()
        val cellH = views[page].height / grid.rows.toFloat()
        val previews = mutableListOf<Pair<android.appwidget.AppWidgetProviderInfo, ImageView>>()
        fun name(pkg: String) = apps[pkg]?.label ?: try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
        for ((app, list) in all.groupBy { name(it.provider.packageName) }.toSortedMap(String.CASE_INSENSITIVE_ORDER)) {
            rows.addView(TextView(this).apply {
                text = app
                textSize = 13f
                setTextColor(0x99FFFFFF.toInt())
                setPadding(dp(10), dp(14), 0, dp(7))
            })
            for (info in list) rows.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(0x1FFFFFFF); cornerRadius = dp(20).toFloat() }
                setPadding(dp(14), dp(10), dp(14), dp(10))
                val picture = ImageView(context)
                previews += info to picture
                val (w, h) = widgets.cells(info, cellW, cellH, grid.cols, grid.rows)
                val title = info.loadLabel(packageManager)
                addView(picture, LinearLayout.LayoutParams(dp(96), dp(72)).also { it.marginEnd = dp(14) })
                addView(TextView(context).apply { text = title; textSize = 16f; setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(TextView(context).apply { text = "$w × $h"; textSize = 14f; setTextColor(0x99FFFFFF.toInt()) })
                contentDescription = title
                setOnClickListener { s.dismiss(); widgets.add(info, cellW, cellH, grid.cols, grid.rows) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(8) })
        }
        if (all.isEmpty()) rows.addView(TextView(this).apply { text = "No installed app offers a widget."; setTextColor(Color.WHITE); setPadding(dp(10), dp(14), 0, 0) })
        s = sheet("Widgets", rows)
        // Pictures can be slow to load, so they appear as they are ready.
        thread {
            for ((info, view) in previews) {
                val d = try {
                    info.loadPreviewImage(this, 0) ?: info.loadIcon(this, 0)
                } catch (_: Exception) {
                    null
                }
                main.post { view.setImageDrawable(d) }
            }
        }
    }

    private fun askText() {
        val field = EditText(this).apply { hint = "Your text" }
        val box = FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("Add text").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val words = field.text.toString().trim()
                if (words.isNotEmpty()) add(Item("text", 0, 0, minOf(4, screen.pages[page].cols), 1, text = words))
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun add(item: Item) {
        val counts = screen.pages.map { it.items.size }
        val new = Edit.add(screen, item, page)
        if (new == null) {
            toast("Every page is full")
            return
        }
        apply(new)
        goTo(new.pages.indices.first { it >= counts.size || new.pages[it].items.size > counts[it] })
    }

    private fun remove(from: Place) {
        apply(Edit.remove(screen, from))
        if (from is Place.InFolder) if (folderItem() == null) closeFolder() else refreshFolder()
    }

    /** Brings an open folder up to date with its contents and with whether things are being edited. */
    private fun refreshFolder() {
        val grid = folderGrid ?: return
        val inside = folderApps()
        grid.fill(inside, editing, (lifted?.from as? Place.InFolder)?.app)
        folderScroll?.let { s ->
            s.layoutParams = s.layoutParams.apply { height = minOf(grid.heightFor(inside.size), root.height * 6 / 10) }
        }
        val cover = folder ?: return
        folderBar?.let { cover.removeView(it) }
        folderBar = if (!editing) null else LinearLayout(this).apply {
            setPadding(dp(14), dp(6), dp(14), dp(2))
            addView(barButton("Add to folder", R.drawable.ic_plus) { chooseForFolder() })
            addView(barButton("Undo in folder", R.drawable.ic_undo) { undo() })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(doneButton().apply { contentDescription = "Finish folder" })
        }.also { cover.addView(it, FrameLayout.LayoutParams(MATCH_PARENT, dp(52), Gravity.TOP)) }
    }

    /** Changes elsewhere can shift where the open folder is. */
    private fun findFolder(item: Item) {
        screen.pages.forEachIndexed { p, page -> page.items.indexOf(item).let { if (it >= 0) folderAt = Place.Cell(p, it) } }
    }

    private fun chooseForFolder() {
        saveName()
        val item = folderItem() ?: return
        val here = item.apps.toSet()
        lateinit var s: Sheet
        fun title(n: Int) = "${item.text ?: "Folder"} · $n"
        val list = TickList(
            this, listOf("In this folder" to folderApps(), "Other apps" to apps.all.filter { it.id !in here && it.id !in store.hidden }),
            here, { apps.icon(it, screen.theme.iconShape) }, { null },
        ) { s.heading.text = title(it.size) }
        s = sheet(title(here.size), list) {
            val inside = item.apps.filter { it in list.ticked } + apps.all.map { it.id }.filter { it in list.ticked && it !in here }
            if (inside == item.apps) return@sheet
            apply(Edit.fillFolder(screen, folderAt, inside))
            findFolder(item.copy(apps = inside))
            if (inside.isEmpty()) closeFolder() else refreshFolder()
        }
    }

    /** A tap while editing: the minus removes, a folder opens, a widget shows its sizes, empty space finishes. */
    private fun tapped(h: Held?, x: Float, y: Float) {
        if (h == null) {
            edit(false)
            return
        }
        val badge = h.frame?.badgeCentre()
        when {
            badge != null && hypot(badge.first - x, badge.second - y) < dp(22) -> remove(h.from)
            h.item.type == "folder" -> openFolder(h.item, h.icon)
            h.item.type != "app" -> itemMenu(h)
        }
    }

    // ---- dragging

    /** Something that can be picked up, measured and photographed where it was. */
    private inner class Held(val from: Place, val item: Item, val frame: FrameLayout?, val icon: View, val suggested: Boolean = false) {
        val rect = icon.inWindow()
        private val outer = (frame ?: icon).inWindow()

        // The name hangs below the icon, so the middle of the cell isn't the middle of the icon.
        val shiftX = if (from is Place.Cell) outer.centerX() - rect.centerX() else 0f
        val shiftY = if (from is Place.Cell) outer.centerY() - rect.centerY() else dp(13).toFloat()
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

    private sealed interface Target {
        data class Onto(val index: Int) : Target
        data class Cell(val x: Int, val y: Int) : Target
        data class Dock(val index: Int) : Target
        data class InFolder(val order: List<String>) : Target
    }

    private var lifted: Held? = null
    private var ghost: ImageView? = null
    private var target: Target? = null
    private var gripX = 0f
    private var gripY = 0f
    private var turning = 0

    private fun hit(x: Float, y: Float): Held? {
        val v = views.getOrNull(page) ?: return null
        v.page.items.forEachIndexed { i, item ->
            val f = v.frame(i)
            if (!f.inWindow().contains(x, y) || f.anchor.visibility != View.VISIBLE) return@forEachIndexed
            // A suggestion can be held, and dragged onto the screen, like any app.
            if (!editing) (f.anchor as? Blocks.AppRow)?.shown?.firstOrNull { it.second.inWindow().contains(x, y) }?.let { (app, view) ->
                return Held(Place.New, Item("app", 0, 0, 1, 1, app = app.id), null, view.anchor, suggested = true)
            }
            return Held(Place.Cell(page, i), item, f, f.anchor)
        }
        for ((i, f) in dockItems) if (f.inWindow().contains(x, y)) {
            return Held(Place.Dock(i), Item("app", 0, 0, 1, 1, app = screen.dock[i]), f, f.anchor)
        }
        return null
    }

    /** Picks [h] up by the point first touched, so it stays under the finger that is now at [x],[y]. */
    private fun lift(h: Held, downX: Float, downY: Float, x: Float, y: Float) {
        showing?.dismiss(atOnce = true)
        lifted = h
        target = null
        if (h.from == Place.New) closeDrawer()
        if (!editing) edit(true) else hideSource()
        gripX = (h.rect.centerX() - downX).coerceIn(-h.rect.width() / 2, h.rect.width() / 2)
        gripY = (h.rect.centerY() - downY).coerceIn(-h.rect.height() / 2, h.rect.height() / 2)
        ghost = ImageView(this).also {
            it.setImageBitmap(h.picture)
            root.addView(it, FrameLayout.LayoutParams(h.rect.width().toInt(), h.rect.height().toInt()))
            it.animate().scaleX(1.12f).scaleY(1.12f).alpha(0.92f).setDuration(160).start()
        }
        carry(x, y)
    }

    /** The original stays invisible while its picture is being carried. */
    private fun hideSource() {
        val h = lifted ?: return
        when (val f = h.from) {
            is Place.Cell -> views.getOrNull(f.page)?.takeIf { f.index < it.childCount }?.frame(f.index)?.visibility = View.INVISIBLE
            is Place.Dock -> dockItems.firstOrNull { it.first == f.index }?.second?.visibility = View.INVISIBLE
            is Place.InFolder -> refreshFolder()
            Place.New -> Unit
        }
    }

    private fun carry(x: Float, y: Float) {
        val h = lifted ?: return
        val g = ghost ?: return
        val cx = x + gripX
        val cy = y + gripY
        g.x = cx - h.rect.width() / 2
        g.y = cy - h.rect.height() / 2

        if (folder != null && folderOpen.target > 0f) {
            val grid = folderGrid ?: return
            val list = folderScroll ?: return
            val r = list.inWindow()
            val near = dp(28).toFloat()
            // A little over the edge still counts as inside, so scrolling a long folder doesn't leave it.
            if (cx > r.left - near && cx < r.right + near && cy > r.top - near && cy < r.bottom + near) {
                val o = grid.inWindow()
                val mine = h.item.app!!
                val order = (grid.order - mine).toMutableList()
                order.add(grid.positionAt(cx - o.left, cy - o.top).coerceAtMost(order.size), mine)
                grid.arrange(order)
                target = Target.InFolder(order)
                folderPull = if (cy < r.top + near) -1 else if (cy > r.bottom - near) 1 else 0
                main.removeCallbacks(folderScroller)
                if (folderPull != 0) main.postDelayed(folderScroller, 16)
                return
            }
            main.removeCallbacks(folderScroller)
            // Carried out of the folder and on over the home screen.
            closeFolder()
        }
        target = aim(h, cx, cy)
        val v = views[page]
        views.forEach { if (it !== v) it.light(null) }
        when (val t = target) {
            is Target.Onto -> {
                val r = RectF(0f, 0f, v.frame(t.index).anchor.width * 1f, v.frame(t.index).anchor.height * 1f)
                val a = v.frame(t.index).anchor.inWindow()
                val o = v.inWindow()
                r.offsetTo(a.left - o.left, a.top - o.top)
                r.inset(-dp(9) * 1f, -dp(9) * 1f)
                v.light(r)
            }
            is Target.Cell -> v.light(v.cell(t.x, t.y, h.item.w, h.item.h).apply { inset(dp(4) * 1f, dp(4) * 1f) })
            else -> v.light(null)
        }
        val turn = when {
            target is Target.Dock -> 0
            x < dp(20) -> -1
            x > root.width - dp(20) -> 1
            else -> 0
        }
        if (turn != turning) {
            turning = turn
            main.removeCallbacks(turner)
            if (turn != 0) main.postDelayed(turner, 450)
        }
    }

    private var folderPull = 0

    /** Scrolls a long folder while an app is held at its top or bottom edge. */
    private val folderScroller = object : Runnable {
        override fun run() {
            val list = folderScroll ?: return
            if (lifted == null || !list.canScrollVertically(folderPull)) return
            list.scrollBy(0, folderPull * dp(5))
            main.postDelayed(this, 16)
        }
    }

    /** Held at the side of the screen: on to the next page, or a fresh one after the last. */
    private val turner = object : Runnable {
        override fun run() {
            val h = lifted ?: return
            if (page + turning < 0) return
            if (page + turning > views.lastIndex) {
                val alone = screen.pages[page].items.size == 1 && (h.from as? Place.Cell)?.page == page
                if (screen.pages[page].items.isEmpty() || alone || screen.pages.size >= Edit.PAGES) return
                screen = Edit.newPage(screen)
                render()
            }
            goTo(page + turning)
            main.postDelayed(this, 900)
        }
    }

    private fun aim(h: Held, cx: Float, cy: Float): Target? {
        val app = h.item.type == "app"
        val d = dock.inWindow()
        if (app && cy > d.top - dp(6)) {
            val others = dockItems.filter { h.from != Place.Dock(it.first) }
            return Target.Dock(others.firstOrNull { cx < it.second.inWindow().centerX() }?.first ?: screen.dock.size)
        }
        val v = views[page]
        // Where the page is going, not where it is mid-turn.
        val o = v.inWindow().apply { offset(-v.translationX, 0f) }
        if (app) v.page.items.forEachIndexed { i, item ->
            if ((item.type == "app" || item.type == "folder") && h.from != Place.Cell(page, i)) {
                val r = v.frame(i).anchor.inWindow().apply { offset(-v.translationX, 0f) }
                if (hypot(r.centerX() - cx, r.centerY() - cy) < dp(26)) return Target.Onto(i)
            }
        }
        val cw = o.width() / v.page.cols
        val ch = o.height() / v.page.rows
        return Target.Cell(
            ((cx + h.shiftX - o.left) / cw - h.item.w / 2f).roundToInt().coerceIn(0, maxOf(0, v.page.cols - h.item.w)),
            ((cy + h.shiftY - o.top) / ch - h.item.h / 2f).roundToInt().coerceIn(0, maxOf(0, v.page.rows - h.item.h)),
        )
    }

    private fun drop() {
        val h = lifted ?: return
        val g = ghost
        val t = target
        stopCarrying()
        val app = h.item.app
        val new = when (t) {
            is Target.Cell -> Edit.toCell(screen, h.from, h.item, page, t.x, t.y)
            is Target.Onto -> Edit.onto(screen, h.from, app!!, page, t.index, folderNameFor(screen.pages[page].items[t.index].app, app))
            is Target.Dock -> Edit.toDock(screen, h.from, app!!, t.index)
            is Target.InFolder -> (h.from as? Place.InFolder)?.let {
                // Apps that are missing from the phone aren't shown, but keep their place in the folder.
                Edit.fillFolder(screen, Place.Cell(it.page, it.index), t.order + (screen.pages[it.page].items[it.index].apps - t.order.toSet()))
            }
            null -> null
        }
        if (new == null) {
            if (t is Target.Dock && h.from !is Place.Dock) toast(if (app in screen.dock) "It's already in the dock" else "The dock is full")
            flyBack(h, g)
            return
        }
        root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        // The real item continues from where the picture was let go.
        val cell = views[page].let { RectF(0f, 0f, it.width * h.item.w / it.page.cols * 1f, it.height * h.item.h / it.page.rows * 1f) }
        val from = if (g != null && t is Target.Cell) {
            cell.offsetTo(g.x + g.width / 2f + h.shiftX - cell.width() / 2, g.y + g.height / 2f + h.shiftY - cell.height() / 2)
            mapOf(h.item.identity() to cell)
        } else emptyMap()
        h.frame?.visibility = View.VISIBLE
        apply(new, from)
        if (t is Target.InFolder) refreshFolder()
        if (t is Target.Cell) root.removeView(g)
        else g?.animate()?.scaleX(0.3f)?.scaleY(0.3f)?.alpha(0f)?.setDuration(170)?.withEndAction { root.removeView(g) }?.start()
    }

    private fun folderNameFor(a: String?, b: String?) = listOfNotNull(a, b).firstNotNullOfOrNull { apps.category(it) } ?: "Folder"

    private fun flyBack(h: Held, g: ImageView?) {
        val show = {
            render()
            h.frame?.visibility = View.VISIBLE
            refreshFolder()
            root.removeView(g)
        }
        if (g == null || h.from == Place.New || !ValueAnimator.areAnimatorsEnabled()) show()
        else g.animate().x(h.rect.left).y(h.rect.top).scaleX(1f).scaleY(1f).setDuration(260)
            .setInterpolator(DecelerateInterpolator(1.8f)).withEndAction { show() }.start()
    }

    private fun stopCarrying() {
        main.removeCallbacks(turner)
        main.removeCallbacks(folderScroller)
        turning = 0
        lifted = null
        ghost = null
        target = null
        views.forEach { it.light(null) }
    }

    private fun cancelDrag() {
        val h = lifted ?: return
        val g = ghost
        stopCarrying()
        h.frame?.visibility = View.VISIBLE
        root.removeView(g)
        render()
        refreshFolder()
    }

    // ---- all apps

    private var drawer: Drawer? = null

    private fun inset(d: Drawer) = d.inset(insets, insets.bottom - home.paddingBottom)
    private fun shownApps() = store.hidden.let { h -> apps.all.filter { it.id !in h } }
    private fun usable() = (if (root.height > 0) root.height else resources.displayMetrics.heightPixels) - home.paddingTop - home.paddingBottom

    /** The drawer is built once and then only slides, so opening it never waits. Even so, it has to have every app there is. */
    private fun buildDrawer(): Drawer = drawer?.also {
        val now = shownApps()
        if (it.apps != now || it.high != usable()) it.fill(now, usable())
    } ?: Drawer(this, shownApps(), usable(), finds).also {
        drawer = it
        inset(it)
        it.visibility = View.INVISIBLE
        root.addView(it, 1, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        it.leaves.prepare()
    }

    /** Builds it while nothing else happens, so that not even the first swipe has to wait. */
    private val ahead = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (away || isDestroyed || drawer != null || editing || !apps.ready) return
            val busy = root.height == 0 || touching || listOfNotNull(scroll, folderOpen, arrive, morph).any { it.running }
            if (busy) main.postDelayed(this, 700) else buildDrawer()
        }
    }

    /** Its apps, or how they look, have changed. If someone is in it, it stays open. */
    private fun drawerChanged() {
        val d = drawer ?: return
        if (d.visibility == View.VISIBLE) d.fill(shownApps(), usable()) else dropDrawer()
    }

    private val finder = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var look: (() -> Unit)? = null
    private val looker = Runnable { look?.invoke() }

    /** What the drawer shows and finds. */
    private val finds = object : Drawer.Host {
        override fun frame(app: App) = Blocks(this@HomeActivity, apps, screen.theme.copy(text = "#FFFFFF", iconSize = 1.0, font = "sans"), this@HomeActivity).docked(app, labels = true).apply {
            getChildAt(0).setOnLongClickListener { root.hold(Held(Place.New, Item("app", 0, 0, 1, 1, app = app.id), this, anchor)); true }
        }

        override fun wanted(count: Int) = this@HomeActivity.wanted().take(count)
        override fun ranks() = ranked.withIndex().associate { it.value to it.index }
        override fun picks() = store.picks
        override fun open(app: App, from: View?, query: String) {
            store.picked(query, app.id)
            launch(app, from)
        }

        override fun quick(query: String): List<Hit> {
            if (query.length < 2) return emptyList()
            val now = java.time.LocalDateTime.now()
            val events = Agenda.coming(Agenda.events, now).map { it.second }.filter { Search.fits(query, it.title, it.place) }.take(2).map { e ->
                val day = e.start.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM"))
                val time = if (e.allDay) "all day" else android.text.format.DateFormat.getTimeFormat(this@HomeActivity).format(java.util.Date.from(e.start.atZone(java.time.ZoneId.systemDefault()).toInstant()))
                Hit(e.title, listOf("$day, $time", e.place).filter { it.isNotEmpty() }.joinToString("  ·  "), R.drawable.ic_day) {
                    val at = e.start.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    startSafely(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("content://com.android.calendar/time/$at")))
                }
            }
            val own = OWN.filter { Search.fits(query, it.first, it.second) }.take(1).map { (name, _, go) ->
                Hit(name, "This launcher", R.drawable.ic_apps) { closeDrawer(); go(this@HomeActivity) }
            }
            val places = Search.SETTINGS.filter { Search.fits(query, it.name, it.words) }.sortedBy { if (Search.fits(query, it.name)) 0 else 1 }.take(2).map {
                Hit(it.name, "Phone settings", R.drawable.ic_settings) { if (!startSafely(Intent(it.action))) startSafely(Intent(Settings.ACTION_SETTINGS)) }
            }
            return events + places + own
        }

        override fun slow(query: String, top: List<App>, then: (List<Hit>) -> Unit) {
            main.removeCallbacks(looker)
            if (query.length < 2) return
            val asked = People.ask(query)
            look = {
                finder.execute {
                    val people = if (!People.allowed(this@HomeActivity)) emptyList() else People.find(this@HomeActivity, asked?.first ?: query).map { p ->
                        val call = { startSafely(Intent(Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", p.number, null))); Unit }
                        val write = { startSafely(Intent(Intent.ACTION_SENDTO, android.net.Uri.fromParts("smsto", p.number, null))); Unit }
                        Hit(p.name, (if (asked?.second == true) "Message " else "Call ") + p.number, p.face ?: R.drawable.ic_person, R.drawable.ic_message to write, if (asked?.second == true) write else call)
                    }
                    // Things to do inside the best match, such as a new message.
                    val doings = top.take(1).flatMap { a -> apps.shortcuts(a).take(2).map { (name, go) -> Hit(name, a.label, apps.icon(a, screen.theme.iconShape), action = go) } }
                    main.post { if (!isDestroyed) then(people + doings) }
                }
            }
            // Not for every letter of a word that is still being typed.
            main.postDelayed(looker, 120)
        }

        override fun elsewhere(query: String): List<Pair<String, () -> Unit>> {
            val text = android.net.Uri.encode(query)
            fun view(uri: String) = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri))
            val away = mutableListOf<Pair<String, () -> Unit>>("Web" to { searchWeb(query) })
            if (!People.allowed(this@HomeActivity) && !store.offeredPeople) away += "Find people too" to { askForPeople() }
            if (apps["com.anthropic.claude"] != null) away += "Claude" to { startSafely(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, query).setPackage("com.anthropic.claude")); Unit }
            away += "Maps" to { startSafely(view("geo:0,0?q=$text")); Unit }
            if (apps["com.google.android.youtube"] != null) away += "YouTube" to { startSafely(view("https://www.youtube.com/results?search_query=$text").setPackage("com.google.android.youtube")); Unit }
            away += "Play Store" to { startSafely(view("market://search?q=$text")); Unit }
            return away
        }

        override fun copy(text: String) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Answer", text))
            toast("Copied $text")
        }
    }

    private fun askForPeople() {
        store.offeredPeople = true
        requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), PEOPLE_REQUEST)
    }

    /** What this launcher's own battery use has been, and the way to everyone else's. */
    private fun powerSheet() {
        val rows = Rows(this)
        val p = Power.read(this)
        rows.section("This launcher")
        p.lines().forEach { (name, value) -> rows.link(name, value) {} }
        rows.section("Next to other apps")
        rows.link("Open Android's battery page", note = "Lists every app's share. Only Android can see the others.") { startSafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
        rows.link("Copy these numbers") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Power use", p.lines().joinToString("\n") { "${it.first}: ${it.second}" }))
            toast("Copied")
        }
        sheet("Power use", rows)
    }

    private fun searchWeb(words: String) {
        val q = words.trim()
        if (q.isEmpty()) return
        if (!startSafely(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", q))) {
            startSafely(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(q))))
        }
    }

    private fun placeDrawer(at: Float) {
        placeHome()
        val d = drawer ?: return
        d.open = at
        if (at <= 0.003f && !d.awake) {
            if (d.visibility == View.VISIBLE) {
                // Ready for next time.
                d.visibility = View.INVISIBLE
                d.reset()
                stray()
            }
            return
        }
        d.visibility = View.VISIBLE
        d.translationY = (1 - at).coerceAtLeast(0f) * root.height * 0.65f
        d.alpha = (at * 1.6f).coerceIn(0f, 1f)
    }

    /** All apps; with [search], ready to type as well. */
    private fun openDrawer(search: Boolean) {
        val d = buildDrawer()
        d.wake()
        Agenda.refresh(this)
        drawerOpen.animateTo(1f)
        if (search) d.post {
            // It may have been shut again meanwhile, and then the keyboard would come without it.
            if (drawer !== d || !d.awake) return@post
            d.field.requestFocus()
            getSystemService(InputMethodManager::class.java).showSoftInput(d.field, 0)
        }
    }

    private fun closeDrawer(velocity: Float = 0f) {
        val d = drawer ?: return
        hideKeyboard()
        d.sleep()
        drawerOpen.animateTo(0f, velocity)
    }

    private fun dropDrawer() {
        val d = drawer ?: return
        if (d.typing) hideKeyboard()
        root.removeView(d)
        drawer = null
        drawerOpen.snapTo(0f)
        main.postDelayed(ahead, 700)
    }

    // ---- the keyboard

    private var keyboard = false

    private fun hideKeyboard(v: View) {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
        // That only works for a box that still has the cursor. This always does.
        if (Build.VERSION.SDK_INT >= 30) root.windowInsetsController?.hide(WindowInsets.Type.ime())
    }

    private fun hideKeyboard() {
        hideKeyboard(root)
        drawer?.rest()
    }

    /** Putting the keyboard away is the end of typing, however that was done. */
    private fun keyboardIs(up: Boolean) {
        val was = keyboard
        keyboard = up
        if (was && !up) drawer?.rest()
        if (up && !was) stray()
    }

    /** A keyboard that came without a box to type in, for example late, after the drawer was shut again. */
    private fun stray() {
        if (keyboard && root.hasWindowFocus() && root.findFocus() !is EditText) hideKeyboard(root)
    }

    /** Lets the search box ride up and down on the keyboard. */
    @TargetApi(30)
    private inner class Ride : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
        /** Where the top of the keyboard is, or of the bar at the bottom, counted from below. */
        private var at = 0
        private var moving = false

        // Everything has been laid out for where it ends by the time it starts, so it has to be shown where it still is.
        override fun onPrepare(a: WindowInsetsAnimation) {
            if (!moving) at = insets.bottom
            moving = true
        }

        override fun onStart(a: WindowInsetsAnimation, b: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
            place()
            return b
        }

        override fun onProgress(i: WindowInsets, all: List<WindowInsetsAnimation>): WindowInsets {
            at = maxOf(i.getInsets(WindowInsets.Type.ime()).bottom, i.getInsets(WindowInsets.Type.systemBars()).bottom)
            place()
            return i
        }

        override fun onEnd(a: WindowInsetsAnimation) {
            moving = false
            at = insets.bottom
            place()
        }

        private fun place() {
            drawer?.ride((insets.bottom - at).toFloat())
        }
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
                "it opens with your request, then you copy the reply and choose Paste a Layout." else ""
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
                claudeSettings()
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
            toast("Copy Claude's reply, then hold an empty spot on the home screen, tap ••• and choose Paste a Layout")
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

    private fun settings() {
        val rows = Rows(this)
        lateinit var fill: () -> Unit
        fun change(new: Layout?) {
            if (new == null) toast("There isn't room for everything with that grid") else apply(new)
            fill()
        }
        fun theme(new: Theme) = change(screen.copy(theme = new))
        fun choose(title: String, options: List<Pair<String, String>>, now: String, pick: (String) -> Unit) {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == now }) { d, i -> d.dismiss(); pick(options[i].first) }
                .show()
        }
        fill = {
            rows.clear()
            val t = screen.theme
            val cols = screen.pages[0].cols
            val high = screen.pages[0].rows
            rows.section("Look")
            rows.stepper("Columns", "$cols", if (cols > 3) ({ change(Edit.regrid(screen, cols - 1, high)) }) else null, if (cols < 7) ({ change(Edit.regrid(screen, cols + 1, high)) }) else null)
            rows.stepper("Rows", "$high", if (high > 4) ({ change(Edit.regrid(screen, cols, high - 1)) }) else null, if (high < 10) ({ change(Edit.regrid(screen, cols, high + 1)) }) else null)
            val size = (t.iconSize * 100).roundToInt()
            rows.stepper("Icon size", "$size%", if (size > 60) ({ theme(t.copy(iconSize = (size - 10) / 100.0)) }) else null, if (size < 160) ({ theme(t.copy(iconSize = (size + 10) / 100.0)) }) else null)
            rows.toggle("Names under icons", t.labels) { theme(t.copy(labels = !t.labels)) }
            val shapes = listOf("rounded" to "iPhone", "circle" to "Circle", "square" to "Square", "original" to "As made")
            rows.link("Icon shape", shapes.first { it.first == t.iconShape }.second) { choose("Icon shape", shapes, t.iconShape) { theme(t.copy(iconShape = it)) } }
            val inks = listOf("auto" to "Suit the wallpaper", "#FFFFFF" to "White", "#1C1C1E" to "Black")
            rows.link("Text colour", inks.firstOrNull { it.first == t.text }?.second ?: t.text) { choose("Text colour", inks, t.text) { theme(t.copy(text = it)) } }
            val paints = listOf("" to "Normal", "grey" to "Grey", "#FF6EA8FF" to "Blue", "#FFFF8FB8" to "Pink", "#FF7FE0A2" to "Green", "#FFFFB860" to "Orange", "#FFC3A0FF" to "Purple")
            val paint = t.tint ?: if (t.grayscale) "grey" else ""
            rows.link("Icon colour", paints.firstOrNull { it.first == paint }?.second ?: paint) {
                choose("Icon colour", paints, paint) { theme(t.copy(grayscale = it == "grey", tint = it.takeIf { c -> c.startsWith("#") })) }
            }
            rows.link("Fit wallpaper", note = "Places your picture in the empty space on the first page.") { fitWallpaper() }
            val packs = listOf("" to "None") + IconPack.installed(this)
            rows.link("Icon pack", packs.firstOrNull { it.first == store.iconPack }?.second ?: "None") {
                if (packs.size == 1) toast("No icon pack is installed. You can get them from the Play Store.") else choose("Icon pack", packs, store.iconPack) {
                    store.iconPack = it
                    apps.usePack(it)
                    drawerChanged()
                    render()
                    fill()
                }
            }
            rows.link("Sort apps by use") { apply(Edit.sort(screen, ranked)) }

            rows.section("Smart")
            rows.link("Focus", Focus.name(store.mode), "Other screens for work and for the night.") { focusSheet() }
            rows.toggle("Learn from all app use", usage.hasAccess(), "Better suggestions. This is never sent anywhere.") {
                allow("Turn on Prompt Launcher in the list that opens.", Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            rows.toggle("Badges and music", Badges.allowed(this), "Red numbers on icons, and controls for what is playing. Nothing is sent anywhere.") {
                allow("Turn on Prompt Launcher in the list that opens.", Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            if (store.unsuggested.isNotEmpty()) rows.link("Suggest everything again", "${store.unsuggested.size}") { store.unsuggested = emptySet(); blocks.refresh(); fill() }
            if (store.hidden.isNotEmpty()) rows.link("Hidden apps", "${store.hidden.size}") {
                val hidden = store.hidden.sortedBy { apps[it]?.label ?: it }
                AlertDialog.Builder(this).setTitle("Tap to show again")
                    .setItems(hidden.map { apps[it]?.label ?: it }.toTypedArray()) { _, i -> store.hidden -= hidden[i]; drawerChanged(); blocks.refresh(); fill() }
                    .show()
            }

            rows.section("Gestures")
            val does = listOf("drawer" to "All apps", "search" to "Search", "notifications" to "Notifications", "lock" to "Lock the screen", "ask" to "Ask Claude", "none" to "Nothing")
            for ((key, name) in listOf("swipeUp" to "Swipe up", "swipeDown" to "Swipe down", "doubleTap" to "Double tap")) {
                val now = screen.gestures[key] ?: "none"
                rows.link(name, does.firstOrNull { it.first == now }?.second ?: apps[now.removePrefix("app:")]?.label.orEmpty()) {
                    choose(name, does, now) { change(screen.copy(gestures = screen.gestures + (key to it))) }
                }
            }

            if ("lock" in screen.gestures.values || Lock.way(this).isNotEmpty()) {
                val ways = listOf(Lock.NOW to "Lock at once", Lock.DARK to "Go black first")
                rows.link("How to lock", ways.firstOrNull { it.first == Lock.way(this) && Lock.ready(this) }?.second ?: "Not set up") { askHowToLock() }
                rows.link("Stop locking", note = "Needed before uninstalling if you chose “Lock at once”.") {
                    Lock.choose(this, "")
                    change(screen.copy(gestures = screen.gestures.mapValues { if (it.value == "lock") "none" else it.value }))
                }
            }

            rows.section("Prompt Launcher")
            if (!isDefault()) rows.link("Make this my home screen") { becomeDefault() }
            rows.link("Claude", if (store.apiKey.isEmpty()) "No key" else "On") { claudeSettings() }
            rows.link("Smoothness check", note = "Shows the real frame rate while things move.") { checkSmoothness() }
            rows.link("Power use", note = "Shows what this launcher costs the battery.") { powerSheet() }
            rows.toggle("People in search", People.allowed(this), "Finds contacts by name. They stay on the phone.") {
                if (People.allowed(this)) startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) else askForPeople()
            }
            rows.link("Back up", note = "Saves your whole setup to a file, except the API key.") { backUp() }
            rows.link("Restore a backup") { pickBackup() }
            rows.link("Start over", note = "Brings back the iPhone-style screen. Undo reverses it.", danger = true) {
                if (store.mode.isNotEmpty()) {
                    change(Focus.first(store.mode, store.layoutOf("") ?: screen, apps.names, ranked))
                    return@link
                }
                val fresh = Preset.build(apps.names, apps.favourites())
                change(Preset.arrange(Preset.calm(fresh, apps.ids, apps.phone()) ?: fresh, ranked))
            }
        }
        fill()
        sheet("Settings", rows)
    }

    /** Android switches these on in its own settings only, and first blocks them for apps from outside the Play Store. */
    /** Shown the first time, and again if what was chosen isn't allowed. */
    private fun askHowToLock() {
        fun use(way: String) {
            Lock.choose(this, way)
            if (Lock.ready(this)) toast("Done. The gesture works now") else if (!startSafely(Lock.permission(this))) toast("This phone doesn’t offer that. Try the other way")
        }
        AlertDialog.Builder(this).setTitle("How should it lock?")
            .setMessage("Go black first: the screen goes black right away and turns off about 10 seconds later. Your fingerprint keeps working. Until it’s off, a touch brings the screen back.\n\n" +
                "Lock at once: the screen turns off right away. Android may then ask for your PIN instead of your fingerprint.\n\n" +
                "Android asks you to allow it once.")
            .setPositiveButton("Go black first") { _, _ -> use(Lock.DARK) }
            .setNeutralButton("Lock at once") { _, _ -> use(Lock.NOW) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun allow(what: String, page: Intent) {
        val note = if (Build.VERSION.SDK_INT >= 33) "\n\nIf it's greyed out or “restricted”: tap App info here, then the three dots at the top right, then Allow restricted settings, and try again." else ""
        AlertDialog.Builder(this).setMessage(what + note)
            .setPositiveButton("Continue") { _, _ -> startSafely(page) }
            .setNeutralButton("App info") { _, _ ->
                startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun claudeSettings() {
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
            if (store.apiKey.isNotEmpty()) addView(Button(context).apply {
                text = "Forget the API key"
                setOnClickListener { store.apiKey = ""; toast("Key removed"); visibility = View.GONE }
            })
        }
        AlertDialog.Builder(this).setTitle("Claude")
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
    private var couldListen = false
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
    /** The phone's own photo picker: recent pictures in a grid, and albums. Only what is picked can be read. File browsing is for phones without it. */
    private fun pickPicture(request: Int) = try {
        startActivityForResult(Intent("android.provider.action.PICK_IMAGES").setType("image/*"), request)
    } catch (_: android.content.ActivityNotFoundException) {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), request)
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (widgets.result(request, result)) return
        if (request == BACKUP_REQUEST) {
            data?.data?.let { writeBackup(it) }
            return
        }
        if (request == RESTORE_REQUEST) {
            data?.data?.let { readBackup(it) }
            return
        }
        if (request == WALLPAPER_REQUEST || request == LIVE_REQUEST) {
            val uri = data?.data ?: return
            kotlin.concurrent.thread {
                val picture = Fit.load(this, uri)
                val found = picture?.let { Fit.find(it) }
                main.post {
                    if (picture == null || found == null) toast("That picture couldn’t be opened") else if (request == LIVE_REQUEST && found.box == null) toast("Living pictures need a plain background, like your cats on white")
                    else if (!isDestroyed) fit(picture, found, live = request == LIVE_REQUEST)
                }
            }
            return
        }
        if (request == PHOTO_REQUEST) {
            val uri = data?.data ?: return
            val at = choosing ?: return
            choosing = null
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) { }
            replace(at, at.copy(text = uri.toString()))
            return
        }
        if (request == HOME_REQUEST && !isDefault()) openHomeSettings()
    }

    private fun openHomeSettings() {
        if (startSafely(Intent(Settings.ACTION_HOME_SETTINGS))) toast("Choose Prompt Launcher here")
        else if (startSafely(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))) toast("Tap Home app, then Prompt Launcher")
        else toast("Open Settings → Apps → Choose default apps → Home app")
    }

    private companion object {
        const val HOME_REQUEST = 1
        const val PEOPLE_REQUEST = 76
        const val PLACE_REQUEST = 78
        const val WHERE_REQUEST = 79

        /** How long after the last movement the screen may slow down, in milliseconds. */
        const val REST = 3000L

        /** This launcher's own places that search can find: name, other words, and what opens. */
        val OWN: List<Triple<String, String, (HomeActivity) -> Unit>> = listOf(
            Triple("Launcher settings", "home screen options icons", { it.settings() }),
            Triple("Focus", "work night mode", { it.focusSheet() }),
            Triple("Weather", "forecast rain temperature location city", { it.weather() }),
            Triple("Live wallpaper", "cats animated background", { it.fitWallpaper(live = true) }),
            Triple("Smoothness check", "fps frame rate hz", { it.checkSmoothness() }),
            Triple("Power use", "battery launcher", { it.powerSheet() }),
            Triple("Rearrange the home screen", "edit move widgets", { it.edit(true) }),
        )

        /** Raise to give existing phones a redesign made from what is on their screen. */
        const val DESIGN = 4
        const val PHOTO_REQUEST = 71
        const val WALLPAPER_REQUEST = 73
        const val LIVE_REQUEST = 77
        const val BACKUP_REQUEST = 74
        const val RESTORE_REQUEST = 75
        const val CALENDAR_REQUEST = 72
    }
}
