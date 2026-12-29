package com.magmaslime.promptlauncher

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
import android.view.View
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.concurrent.Executors

/** What the drawer shows, and what a search in it finds. */
class Finds(private val home: HomeActivity) : Drawer.Host {
    override fun frame(app: App) = home.inFront().docked(app, labels = true).apply {
        getChildAt(0).setOnLongClickListener { home.root.hold(Held(Place.New, Item.app(app.id), this, anchor)); true }
    }

    override fun wanted(count: Int) = home.wanted().take(count)
    override fun ranks() = home.ranked.withIndex().associate { it.value to it.index }
    override fun picks() = home.store.picks

    override fun open(app: App, from: View?, query: String) {
        home.store.picked(query, app.id)
        home.launch(app, from)
    }

    override fun quick(query: String): List<Hit> {
        if (query.length < 2) return emptyList()
        val events = Agenda.coming(Agenda.events, LocalDateTime.now()).map { it.second }.filter { Search.fits(query, it.title, it.place) }.take(2).map { e ->
            val start = e.start.atZone(ZoneId.systemDefault()).toInstant()
            val day = e.start.format(DateTimeFormatter.ofPattern("EEE d MMM"))
            val time = if (e.allDay) "all day" else DateFormat.getTimeFormat(home).format(Date.from(start))
            Hit(e.title, listOf("$day, $time", e.place).filter { it.isNotEmpty() }.joinToString("  ·  "), R.drawable.ic_day) { home.openCalendar(start.toEpochMilli()) }
        }
        val places = Search.SETTINGS.filter { Search.fits(query, it.name, it.words) }.sortedBy { if (Search.fits(query, it.name)) 0 else 1 }.take(2).map {
            Hit(it.name, "Phone settings", R.drawable.ic_settings) { home.startSafely(Intent(it.action)) || home.startSafely(Intent(Settings.ACTION_SETTINGS)) }
        }
        val own = OWN.filter { Search.fits(query, it.name, it.words) }.take(1).map {
            Hit(it.name, "This launcher", R.drawable.ic_apps) { home.allApps.close(); it.go(home) }
        }
        return events + places + own
    }

    private val finder = Executors.newSingleThreadExecutor()
    private var next: Runnable? = null

    override fun slow(query: String, top: List<App>, then: (List<Hit>) -> Unit) {
        stop()
        if (query.length < 2) return
        // Not for every letter of a word that is still being typed.
        next = Runnable {
            finder.execute {
                val found = people(query) + doings(top)
                home.main.post { if (!home.isDestroyed) then(found) }
            }
        }.also { home.main.postDelayed(it, 120) }
    }

    fun stop() {
        next?.let { home.main.removeCallbacks(it) }
        next = null
    }

    fun end() {
        finder.shutdownNow()
    }

    private fun people(query: String): List<Hit> {
        if (!People.allowed(home)) return emptyList()
        val (name, message) = People.ask(query) ?: (query to false)
        return People.find(home, name).map { p ->
            fun to(action: String, scheme: String) { home.startSafely(Intent(action, Uri.fromParts(scheme, p.number, null))) }
            val write = { to(Intent.ACTION_SENDTO, "smsto") }
            val call = { to(Intent.ACTION_DIAL, "tel") }
            Hit(p.name, (if (message) "Message " else "Call ") + p.number, p.face ?: R.drawable.ic_person, R.drawable.ic_message to write, if (message) write else call)
        }
    }

    /** Things to do inside the best match, such as a new message. */
    private fun doings(top: List<App>) = top.take(1).flatMap { a ->
        home.apps.shortcuts(a).take(2).map { (name, go) -> Hit(name, a.label, home.icon(a), action = go) }
    }

    override fun elsewhere(query: String): List<Pair<String, () -> Unit>> {
        val text = Uri.encode(query)
        val away = mutableListOf<Pair<String, () -> Unit>>("Web" to { searchWeb(query) })
        if (!People.allowed(home) && !home.store.offeredPeople) away += "Find people too" to { home.askForPeople() }
        if (home.apps[CLAUDE] != null) away += "Claude" to { home.startSafely(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, query).setPackage(CLAUDE)) }
        away += "Maps" to { home.visit("geo:0,0?q=$text") }
        if (home.apps[YOUTUBE] != null) away += "YouTube" to { home.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$text")).setPackage(YOUTUBE)) }
        away += "Play Store" to { home.visit("market://search?q=$text") }
        return away
    }

    private fun searchWeb(query: String) {
        if (!home.startSafely(Intent(Intent.ACTION_WEB_SEARCH).putExtra("query", query))) home.visit("https://www.google.com/search?q=" + Uri.encode(query))
    }

    override fun copy(text: String) {
        home.toClipboard("Answer", text)
        home.toast("Copied $text")
    }

    /** One of this launcher's own places, and other [words] it is found by. */
    private class Own(val name: String, val words: String, val go: HomeActivity.() -> Unit)

    private companion object {
        const val YOUTUBE = "com.google.android.youtube"

        val OWN = listOf(
            Own("Launcher settings", "home screen options icons") { settings() },
            Own("Focus", "work night mode") { focusSheet() },
            Own("Weather", "forecast rain temperature location city") { weather() },
            Own("Live wallpaper", "cats animated background") { paper.choose(live = true) },
            Own("Smoothness check", "fps frame rate hz") { trial.start() },
            Own("Power use", "battery launcher") { powerSheet() },
            Own("Rearrange the home screen", "edit move widgets") { edit(true) },
        )
    }
}

/** The Claude app. */
const val CLAUDE = "com.anthropic.claude"

fun HomeActivity.askForPeople() {
    store.offeredPeople = true
    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), Request.PEOPLE)
}
