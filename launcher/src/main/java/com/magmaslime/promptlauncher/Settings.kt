package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// The launcher's own settings.

fun HomeActivity.settings() {
    val rows = Rows(this)
    lateinit var fill: () -> Unit
    fun change(new: Layout?) {
        if (new == null) toast("There isn’t room for everything with that grid") else apply(new)
        fill()
    }
    fun theme(new: Theme) = change(screen.copy(theme = new))
    // Every grid is made from how it was before the first one tried, so stepping back puts everything back in its place.
    var before = screen.pages
    var tried = before
    fun grid(cols: Int, rows: Int) {
        if (screen.pages != tried) before = screen.pages
        change(Edit.regrid(screen.copy(pages = before), cols, rows))
        tried = screen.pages
    }
    /** A row that goes from [least] to [most], [by] at a time. */
    fun step(title: String, now: Int, least: Int, most: Int, by: Int = 1, sign: String = "", set: (Int) -> Unit) =
        rows.stepper(title, "$now$sign", if (now > least) ({ set(now - by) }) else null, if (now < most) ({ set(now + by) }) else null)
    /** A row that offers [options] by name. */
    fun choice(title: String, options: List<Pair<String, String>>, now: String, shown: String = options.firstOrNull { it.first == now }?.second ?: now, pick: (String) -> Unit) =
        rows.link(title, shown) {
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == now }) { d, i -> d.dismiss(); pick(options[i].first) }
                .show()
        }
    fill = {
        rows.clear()
        rows.section("Look")
        val t = screen.theme
        val (cols, high) = screen.pages[0]
        step("Columns", cols, 3, 7) { grid(it, high) }
        step("Rows", high, 4, 10) { grid(cols, it) }
        step("Icon size", (t.iconSize * 100).roundToInt(), 60, 160, by = 10, sign = "%") { theme(t.copy(iconSize = it / 100.0)) }
        rows.toggle("Names under icons", t.labels) { theme(t.copy(labels = !t.labels)) }
        choice("Icon shape", listOf("rounded" to "iPhone", "circle" to "Circle", "square" to "Square", "original" to "As made"), t.iconShape) { theme(t.copy(iconShape = it)) }
        choice("Text colour", listOf("auto" to "Suit the wallpaper", "#FFFFFF" to "White", "#1C1C1E" to "Black"), t.text) { theme(t.copy(text = it)) }
        val paints = listOf("" to "Normal", "grey" to "Grey", "#FF6EA8FF" to "Blue", "#FFFF8FB8" to "Pink", "#FF7FE0A2" to "Green", "#FFFFB860" to "Orange", "#FFC3A0FF" to "Purple")
        choice("Icon colour", paints, t.tint ?: if (t.grayscale) "grey" else "") { theme(t.copy(grayscale = it == "grey", tint = it.takeIf { c -> c.startsWith("#") })) }
        rows.link("Fit wallpaper", note = "Places your picture in the empty space on the first page.") { paper.choose() }
        val matches = LockScreen.on(this)
        rows.link("Lock screen", if (matches) "Matches home" else "", if (matches) "Turns dark with it, too." else "Can show the same picture, and turn dark with it.") { askForLockScreen { fill() } }
        val packs = IconPack.installed(this)
        if (packs.isEmpty()) rows.link("Icon pack", "None") { toast("No icon pack is installed. You can get them from the Play Store.") }
        else choice("Icon pack", listOf("" to "None") + packs, store.iconPack.takeIf { p -> packs.any { it.first == p } }.orEmpty()) {
            store.iconPack = it
            apps.usePack(it)
            allApps.changed()
            render()
            fill()
        }
        rows.link("Sort apps by use") { apply(Edit.sort(screen, ranked)) }

        rows.section("Smart")
        rows.link("Focus", Focus.name(store.mode), "Other screens for work and for the night.") { focusSheet() }
        rows.toggle("Learn from all app use", usage.hasAccess(), "Better suggestions. This is never sent anywhere.") { allow(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        rows.toggle("Badges, messages and music", Badges.allowed(this), "Red numbers on icons, a look into chats when you hold an app, and controls for what is playing. Nothing is sent anywhere.") {
            allow(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        if (store.unsuggested.isNotEmpty()) rows.link("Suggest everything again", "${store.unsuggested.size}") { store.unsuggested = emptySet(); blocks.refresh(); fill() }
        if (store.hidden.isNotEmpty()) rows.link("Hidden apps", "${store.hidden.size}") {
            val hidden = store.hidden.map { it to (apps[it]?.label ?: it) }.sortedBy { it.second }
            AlertDialog.Builder(this).setTitle("Tap to show again")
                .setItems(hidden.map { it.second }.toTypedArray()) { _, i -> store.hidden -= hidden[i].first; allApps.changed(); blocks.refresh(); fill() }
                .show()
        }

        rows.section("Gestures")
        val does = listOf("drawer" to "All apps", "search" to "Search", "notifications" to "Notifications", "lock" to "Lock the screen", "ask" to "Ask Claude", "none" to "Nothing")
        for ((key, name) in listOf("swipeUp" to "Swipe up", "swipeDown" to "Swipe down", "doubleTap" to "Double tap")) {
            val now = screen.gestures[key] ?: "none"
            choice(name, does, now, does.firstOrNull { it.first == now }?.second ?: apps[now.removePrefix("app:")]?.label.orEmpty()) { change(screen.copy(gestures = screen.gestures + (key to it))) }
        }
        if ("lock" in screen.gestures.values || Lock.way(this).isNotEmpty()) {
            val way = if (Lock.ready(this)) Lock.way(this) else ""
            rows.link("How to lock", if (way == Lock.NOW) "Lock at once" else if (way == Lock.DARK) "Go black first" else "Not set up") { askHowToLock() }
            rows.link("Stop locking", note = "Needed before uninstalling if you chose “Lock at once”.") {
                Lock.choose(this, "")
                change(screen.copy(gestures = screen.gestures.mapValues { if (it.value == "lock") "none" else it.value }))
            }
        }

        rows.section("Prompt Launcher")
        if (!isDefault()) rows.link("Make this my home screen") { becomeDefault() }
        rows.link("Claude", if (store.apiKey.isEmpty()) "No key" else "On") { claudeSettings() }
        rows.link("Smoothness check", note = "Shows the real frame rate while things move.") { trial.start() }
        rows.link("Power use", note = "Shows what this launcher costs the battery.") { powerSheet() }
        rows.toggle("People in search", People.allowed(this), "Finds contacts by name. They stay on the phone.") { if (People.allowed(this)) openAppInfo() else askForPeople() }
        rows.link("Back up", note = "Saves your whole setup to a file, except the API key.") { backUp() }
        rows.link("Restore a backup") { pickBackup() }
        rows.link("Start over", note = "Brings back the iPhone-style screen. Undo reverses it.", danger = true) {
            change(if (store.mode.isEmpty()) fresh() else Focus.first(store.mode, store.layoutOf("") ?: screen, apps.names, ranked))
        }
    }
    fill()
    sheet("Settings", rows)
}

/** For what Android switches on in its own settings only, and first blocks for apps from outside the Play Store. */
fun HomeActivity.allow(page: String) {
    val note = if (Build.VERSION.SDK_INT >= 33) "\n\nIf it’s greyed out or “restricted”: tap App info here, then the three dots at the top right, then Allow restricted settings, and try again." else ""
    AlertDialog.Builder(this).setMessage("Turn on Prompt Launcher in the list that opens.$note")
        .setPositiveButton("Continue") { _, _ -> startSafely(Intent(page)) }
        .setNeutralButton("App info") { _, _ -> openAppInfo() }
        .setNegativeButton("Cancel", null).show()
}

/** Shown the first time, and again if what was chosen isn't allowed. */
fun HomeActivity.askHowToLock() {
    fun use(way: String) {
        Lock.choose(this, way)
        if (Lock.ready(this)) toast("Done. The gesture works now") else if (!startSafely(Lock.permission(this), ours = true)) toast("This phone doesn’t offer that. Try the other way")
    }
    AlertDialog.Builder(this).setTitle("How should it lock?")
        .setMessage("Go black first: the screen goes black right away and turns off about 10 seconds later. Your fingerprint keeps working. Until it’s off, a touch brings the screen back.\n\n" +
            "Lock at once: the screen turns off right away. Android may then ask for your PIN instead of your fingerprint.\n\n" +
            "Android asks you to allow it once.")
        .setPositiveButton("Go black first") { _, _ -> use(Lock.DARK) }
        .setNeutralButton("Lock at once") { _, _ -> use(Lock.NOW) }
        .setNegativeButton("Cancel", null).show()
}

/** What an app can do for the lock screen. [done] is called once that has changed. */
fun HomeActivity.askForLockScreen(done: () -> Unit) {
    val on = LockScreen.on(this)
    val live = Live.on(this)
    val ask = AlertDialog.Builder(this).setTitle("Lock screen")
        .setMessage("Android lets an app change only the picture there, not the clock or the buttons.\n\n" +
            (if (on) "It now has the same picture as your home screen, and turns dark with it."
            else "Match home: the same picture as your home screen. It turns dark with it too. This replaces the picture you have there now.") +
            if (live) "\n\nLive: your wallpaper moves there too, if your phone allows that. Android’s own page opens; choose the lock screen there." else "")
        .setNegativeButton("Cancel", null)
    if (on) ask.setPositiveButton("Stop matching") { _, _ -> LockScreen.stop(this); done() }
    else ask.setPositiveButton("Match home") { _, _ ->
        LockScreen.start(this) { fits ->
            if (fits) toast("Your lock screen matches now") else if (LockScreen.possible(this)) toast("This phone didn’t allow changing the lock screen") else {
                toast("Pick your wallpaper once more. Android doesn’t show it to apps")
                pickPicture(Request.WALLPAPER)
            }
            done()
        }
    }
    if (live) ask.setNeutralButton("Live") { _, _ ->
        if (!startSafely(Live.preview(this), ours = true)) toast("This phone doesn’t offer live wallpapers")
    }
    ask.show()
}

/** Which screen shows, and when the others come on by themselves. */
fun HomeActivity.focusSheet() {
    val rows = Rows(this)
    lateinit var fill: () -> Unit
    fill = {
        rows.clear()
        rows.section("Now showing")
        for (id in Focus.IDS) rows.link(Focus.name(id), if (id == store.mode) "✓" else "") {
            showing?.dismiss()
            switchMode(id)
        }
        for (m in Focus.MODES) {
            val p = store.plans.getValue(m.id)
            fun set(new: Focus.Plan) {
                store.plans += m.id to new
                followClock(now = true)
                fill()
            }
            fun time(name: String, at: Int, done: (Int) -> Unit) = rows.link(name, timeOfDay(LocalDateTime.of(2000, 1, 1, at / 60, at % 60))) {
                TimePickerDialog(this, { _, h, min -> done(h * 60 + min) }, at / 60, at % 60, DateFormat.is24HourFormat(this)).show()
            }
            rows.section(m.name)
            rows.toggle("Turn on by itself", p.on, m.note) { set(p.copy(on = !p.on)) }
            if (!p.on) continue
            time("From", p.from) { set(p.copy(from = it)) }
            time("Until", p.to) { set(p.copy(to = it)) }
            val names = (1..7).map { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
            val days = when (p.days) {
                (1..7).toSet() -> "Every day"
                (1..5).toSet() -> "Weekdays"
                setOf(6, 7) -> "Weekends"
                else -> p.days.sorted().joinToString { names[it - 1] }
            }
            rows.link("Days", days) {
                val on = BooleanArray(7) { it + 1 in p.days }
                AlertDialog.Builder(this).setTitle(m.name).setMultiChoiceItems(names.toTypedArray(), on) { _, i, yes -> on[i] = yes }
                    .setPositiveButton("Save") { _, _ ->
                        val chosen = (1..7).filter { on[it - 1] }.toSet()
                        if (chosen.isEmpty()) toast("Choose at least one day") else set(p.copy(days = chosen))
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }
    }
    fill()
    sheet("Focus", rows)
}

/** What this launcher's own battery use has been, and the way to everyone else's. */
fun HomeActivity.powerSheet() {
    val rows = Rows(this)
    val lines = Power.read(this).lines()
    rows.section("This launcher")
    lines.forEach { (name, value) -> rows.link(name, value) {} }
    rows.section("Next to other apps")
    rows.link("Open Android’s battery page", note = "Lists every app’s share. Only Android can see the others.") { startSafely(Intent(Intent.ACTION_POWER_USAGE_SUMMARY)) }
    rows.link("Copy these numbers") {
        toClipboard("Power use", lines.joinToString("\n") { "${it.first}: ${it.second}" })
        toast("Copied")
    }
    sheet("Power use", rows)
}
