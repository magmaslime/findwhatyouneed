package com.magmaslime.promptlauncher

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.Toast

/**
 * Gets into chats. Messengers don't always do what they offer: some chats stay shut, others only come back as they were left.
 * So there are several ways to try, and what opened a chat before is tried first.
 */
class Door(private val home: HomeActivity) {
    /** In the order they are tried. */
    private enum class Way {
        /** As the last notification from there did. */
        NOTE,

        /** As the app offers it, while looking at what that asks for. */
        LOOK,

        /** As the app offers it. */
        OFFER,

        /** The same in a window of its own, whatever the app has open. */
        WINDOW,

        /** With what was seen to open other chats. */
        LIKE,

        /** As a notification did that only has the same name, which two people can share. */
        NAME,

        /** By the links that Messenger has: to a person or a group, to an address on the web, and to a group where nothing tells which of them it is. */
        NUMBER, ADDRESS, GROUP,

        /** As the app offers it, but with all closed that the app has open. */
        FRESH,

        /** Only to the app. */
        APP
    }

    /** What there is to see of home. */
    enum class Home { FRONT, COVERED, GONE }

    /** What is known of the ways into one chat. */
    private class Known {
        /** These led nowhere. */
        val dead = HashSet<Way>()

        /** What the app offers led somewhere else just now, which can depend on what the app has open. */
        var astray = false

        /** This did it where what the app offers did not. */
        var good: Way? = null

        /** Since when the app offers it, and when it was asked for last. */
        var made = 0L
        var at = 0L
    }

    private val known = HashMap<String, Known>()

    /** Which chat of an app was seen to open last, and with what. */
    private val seen = HashMap<String, Pair<String, String>>()
    private val report = Report(home)

    private var chat = ""
    private var last = Way.APP
    private var tried = 0L
    private var next: Runnable? = null
    private var note: Toast? = null

    /** What the app was really asked for, where that shows. */
    private var asked: Intent? = null

    private var sight = Home.FRONT
    private var since = 0L

    /** Android counts home as what is in use. It can be late with that. */
    var top = true

    /** How long home was out of sight the last time. */
    private var visit = 0L

    /** Does what an app offers, such as opening a chat. */
    fun open(q: Quick, from: View? = null) {
        home.keyboard.hide()
        val app = home.apps[q.app]
        if (!q.person || app == null) {
            home.apps.start(q, from)
            return
        }
        val key = Chats.key(q.app, q.id)
        if (next != null && key == chat) return // on its way
        stop()
        home.store.opened(app.id)
        val now = SystemClock.uptimeMillis()
        val k = known.getOrPut(key) { Known() }
        // Whoever comes back at once and asks for the same chat again was led somewhere else, or nowhere if it was only a moment.
        if (key == chat && now - tried < 20_000 && visit < 10_000) miss(k, astray = visit > 1500) else k.astray = false
        // What is offered anew can work again.
        if (k.made != q.made) k.dead -= setOf(Way.LOOK, Way.OFFER, Way.WINDOW, Way.FRESH)
        k.made = q.made
        k.at = now
        chat = key
        visit = 0
        note = null
        report.ask(q)
        attempt(app, q, k, from)
    }

    /** Takes the first way that seems to lead somewhere. If nothing comes of it, the next one has its turn. */
    private fun attempt(app: App, q: Quick, k: Known, from: View?) {
        asked = null
        last = ways(q, k).first { take(it, app, q, from) }
        tried = SystemClock.uptimeMillis()
        report.add(last.name)
        watch(app, q, k, from)
    }

    private fun watch(app: App, q: Quick, k: Known, from: View?) {
        next = Runnable {
            val came = came() ?: return@Runnable watch(app, q, k, from)
            next = null
            report.add(if (came) "arrived $sight" else "nothing $sight")
            if (came) {
                // Whoever ends up in the app without the chat should still read why.
                if (last != Way.APP) note?.cancel()
                // One more window, or none of the others, is too much for someone who only asked twice.
                val much = last == Way.WINDOW || last == Way.FRESH
                if (last > Way.OFFER && last < Way.APP && (Way.OFFER in k.dead || !much)) k.good = last
                if (last == Way.LOOK) asked?.let { learn(q, it) }
            } else if (last != Way.APP) {
                miss(k, astray = false)
                if (note == null) say("${app.label} didn’t open the chat. Trying another way…")
                attempt(app, q, k, from)
            }
        }.also { home.main.postDelayed(it, 100) }
    }

    /** Whether the last way led anywhere. Null if that can't be told yet. */
    private fun came(): Boolean? {
        // How long it has to stay like this, and what it means then.
        val (enough, came) = when {
            // Nobody is back from a chat that soon, but a screen that closes itself is.
            sight == Home.GONE -> 700 to true
            // An app that has to start first takes a while. What is there for longer and doesn't hide home can't be seen.
            sight == Home.COVERED -> (if (note == null) 6000 else 3000) to false
            top || home.root.hasWindowFocus() -> 1000 to false
            // A bubble or a small window leaves home in sight, but not in use.
            else -> 3000 to true
        }
        return if (SystemClock.uptimeMillis() - maxOf(since, tried) >= enough) came else null
    }

    private fun take(way: Way, app: App, q: Quick, from: View?): Boolean = when (way) {
        Way.NOTE -> Chats[chat]?.way?.let { home.follow(it, from, ::heard) } == true
        Way.LOOK -> home.apps.look(q, from, ::heard)
        Way.OFFER -> home.apps.start(q, from, quiet = true)
        Way.WINDOW -> home.apps.start(q, from, quiet = true, window = true)
        Way.LIKE -> like(q)?.let { home.startSafely(it, from) } == true
        Way.NAME -> Chats.with(q.app, q.id, q.name)?.takeIf { it.key != chat }?.way?.let { home.follow(it, from, ::heard) } == true
        Way.NUMBER, Way.ADDRESS, Way.GROUP -> links(q).getOrNull(way.ordinal - Way.NUMBER.ordinal)?.let { home.startSafely(it, from) } == true
        Way.FRESH -> home.apps.fresh(app, q, from)
        Way.APP -> {
            say("${app.label} couldn’t open “${q.name}”")
            home.apps.open(app, from)
            true
        }
    }

    private fun ways(q: Quick, k: Known): List<Way> {
        val shut = Way.OFFER in k.dead
        val first = if (k.astray) Way.FRESH else k.good ?: if (shut) chats(q.app).firstNotNullOfOrNull { it.good } else null
        return Way.entries.filter {
            it !in k.dead && when (it) {
                // Where one chat stays shut, the others show how it is done.
                Way.LOOK -> !shut && !k.astray && chats(q.app).any { other -> Way.OFFER in other.dead }
                Way.OFFER -> !k.astray
                Way.WINDOW, Way.FRESH -> shut || k.astray || k.good == it
                else -> true
            }
        }.sortedByDescending { it == first }
    }

    /** The last way led nowhere, or [astray]. */
    private fun miss(k: Known, astray: Boolean) {
        if (k.good == last) k.good = null
        when {
            // The next notification can do better.
            astray && last == Way.NOTE -> Chats[chat]?.way = null
            astray && last <= Way.OFFER -> k.astray = true
            // Nothing has helped, so it all starts over, with everything closed first.
            last == Way.APP -> {
                k.dead.clear()
                k.astray = true
            }
            else -> k.dead += last
        }
    }

    private fun chats(app: String) = known.filterKeys { it.startsWith("$app/") }.values

    private fun heard(what: Intent) {
        asked = what
        report.add("asks for " + report.words(what))
    }

    /** Keeps [what] opened [q], with marks in place of what is its own, once another chat turns out to be opened with just the same. Anything else could lead to the wrong person. */
    private fun learn(q: Quick, what: Intent) {
        var link = try { what.toUri(Intent.URI_INTENT_SCHEME) } catch (_: Exception) { return }
        for ((mark, own) in marks(q)) link = link.replace(own, mark)
        val (other, same) = seen.put(q.app, chat to link) ?: return
        if (other == chat || same != link || '<' !in link || home.store.likes[q.app] == link) return
        home.store.likes += q.app to link
        known.values.forEach { it.dead -= Way.LIKE }
    }

    /** It is the launcher that asks here, so nothing of this may reach further than to the app that it is from. */
    private fun like(q: Quick): Intent? {
        var link = home.store.likes[q.app] ?: return null
        for ((mark, own) in marks(q)) link = link.replace(mark, own)
        if ('<' in link) return null
        val i = try { Intent.parseUri(link, Intent.URI_INTENT_SCHEME) } catch (_: Exception) { return null }
        i.selector = null
        i.`package` = q.app
        i.flags = i.flags and (Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return i.takeIf { it.component == null || it.component?.packageName == q.app }
    }

    /** What stands for [q] in what its app is asked for: the id it has there, its number, and its name. */
    private fun marks(q: Quick): Map<String, String> = if (q.id.length < 5) emptyMap() else listOfNotNull(
        "<id>" to q.id, "<coded id>" to Uri.encode(q.id), number(q)?.let { "<number>" to it }, "=<name>;" to "=${Uri.encode(q.name)};",
    ).toMap()

    /** The number in what its app calls [q]. One that other chats have as well is that of whoever uses the phone. */
    private fun number(q: Quick): String? {
        val others = home.apps[q.app]?.let { home.apps.shortcuts(it) }.orEmpty().map { it.id } - q.id
        return Regex("\\d{5,}").findAll(q.id).map { it.value }.firstOrNull { n -> others.none { n in it } }
    }

    private fun links(q: Quick): List<Intent> {
        val number = if (q.app == "com.facebook.orca") number(q) else null
        val group = Chats.with(q.app, q.id, q.name)?.group == true || q.id.contains("group", ignoreCase = true)
        return if (number == null) emptyList() else listOf("fb-messenger://user/", "https://m.me/", "fb-messenger://groupthreadfbid/").filter { !group || "group" in it }
            .map { Intent(Intent.ACTION_VIEW, Uri.parse(it + number)).setPackage(q.app) }
    }

    private fun say(words: String) {
        note?.cancel()
        note = Toast.makeText(home, words, Toast.LENGTH_LONG).also { it.show() }
    }

    /** What there is to see of home has changed. */
    fun see(now: Home) {
        if (now == sight) return
        val at = SystemClock.uptimeMillis()
        if (sight == Home.GONE) visit = at - since
        sight = now
        since = at
        if (next != null) report.add("home $now")
    }

    /** The window of home is hidden, or not. An app that is slow to show its first screen can hide it long before home is told to stop. */
    fun see(hidden: Boolean) {
        if (hidden) see(Home.GONE) else if (sight == Home.GONE) see(Home.COVERED)
    }

    /** Someone wants to go home. If nothing was to be seen yet, it was the messenger that asked for that, or someone who is tired of waiting. */
    fun called() {
        if (sight == Home.GONE) stop()
    }

    private fun stop() {
        next?.let { home.main.removeCallbacks(it) }
        next = null
    }

    /** It was hard to get into a chat of [app] lately. */
    fun trouble(app: App) = chats(app.component.packageName).any { hard(it) && SystemClock.uptimeMillis() - it.at < 600_000 }

    private fun hard(k: Known) = k.dead.isNotEmpty() || k.astray

    /** Copies what came of it, for whoever has to find out why. */
    fun report(app: App) {
        val these = home.apps.shortcuts(app).filter { q -> known[Chats.key(q.app, q.id)]?.let(::hard) == true }
        // What they ask for only shows when it is done.
        for (q in these) home.apps.look(q, null) { report.add("${report.words(q.id)} asks for ${report.words(it)}") }
        home.main.postDelayed({
            home.toClipboard("Report", report.text(app, these.flatMap(::links)))
            home.toast("Copied. Paste it into your chat with Claude.")
            // That may have put something in front that can't be seen.
            if (sight == Home.COVERED) home.startSafely(Intent(home, HomeActivity::class.java))
        }, 1000)
    }
}
