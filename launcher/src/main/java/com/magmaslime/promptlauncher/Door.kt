package com.magmaslime.promptlauncher

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View

/** Gets into chats. Messengers don't always do what they offer: some chats stay shut, others only come back as they were left. So there are several ways to try. */
class Door(private val home: HomeActivity) {
    private enum class Way {
        /** As the last notification from there did. */
        NOTE,

        /** As the app offers it. */
        OFFER,

        /** The same, but with all closed that the app has open. */
        FRESH,

        /** As a notification did that only has the same name, which two people can share. */
        NAME,

        /** By its number: as what it seems to be, a person or a group, and as the other. */
        NUMBER, OTHER,

        /** Only to the app. */
        APP
    }

    private var chat = ""
    private var at = 0L
    private var last = Way.APP
    private var left = emptyList<Way>()
    private var next: Runnable? = null

    /** Chats that did not open as their app offers it. */
    private val shut = HashSet<String>()

    /** Does what an app offers, such as opening a chat. */
    fun open(q: Quick, from: View? = null) {
        home.keyboard.hide()
        val app = home.apps[q.app]
        val key = Chats.key(q.app, q.id)
        if (!q.person || app == null) {
            home.apps.start(q, from)
            return
        }
        if (next != null && key == chat) return // on its way
        stop()
        home.store.opened(app.id)
        val now = SystemClock.uptimeMillis()
        // Whoever asks for the same chat again at once was led somewhere else.
        if (key != chat || now - at > 20_000 || left.isEmpty())
            left = if (key in shut) listOf(Way.NOTE, Way.NAME, Way.NUMBER, Way.OTHER, Way.OFFER, Way.APP) else Way.entries - Way.FRESH
        else if (last == Way.OFFER) left = listOf(Way.FRESH) + left
        chat = key
        at = now
        attempt(app, q, from)
    }

    /** Takes the first way that seems to lead somewhere. If home is still in front a moment later it didn't, and the next one has its turn. */
    private fun attempt(app: App, q: Quick, from: View?) {
        last = left.first { take(it, app, q, from) }
        left = left.drop(left.indexOf(last) + 1)
        if (left.isEmpty()) return
        val end = SystemClock.uptimeMillis() + 5000
        next = object : Runnable {
            override fun run() {
                if (home.front && home.root.hasWindowFocus()) {
                    stop()
                    if (last == Way.OFFER) shut += chat
                    attempt(app, q, from)
                } else if (SystemClock.uptimeMillis() < end) home.main.postDelayed(this, 500) // an app that has to start first takes a while
                else stop()
            }
        }.also { home.main.postDelayed(it, 1000) }
    }

    private fun take(way: Way, app: App, q: Quick, from: View?): Boolean = when (way) {
        Way.NOTE -> Chats[chat]?.way?.let { home.follow(it, from) } == true
        Way.OFFER -> home.apps.start(q, from, quiet = true)
        Way.FRESH -> home.apps.fresh(app, q, from)
        Way.NAME -> Chats.with(q.app, q.id, q.name)?.takeIf { it.key != chat }?.way?.let { home.follow(it, from) } == true
        Way.NUMBER -> number(q, group(q), from)
        Way.OTHER -> number(q, !group(q), from)
        Way.APP -> {
            home.toast("${app.label} couldn’t open “${q.name}”")
            home.apps.open(app, from)
            true
        }
    }

    private fun group(q: Quick) = q.id.contains("group", ignoreCase = true)

    /** Messenger has links to its chats. They need a number, which is part of what it calls the chat. */
    private fun number(q: Quick, group: Boolean, from: View?): Boolean {
        val number = Regex("\\d{5,}").find(q.id)?.value
        if (q.app != "com.facebook.orca" || number == null) return false
        return home.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("fb-messenger://${if (group) "groupthreadfbid" else "user"}/$number")).setPackage(q.app), from)
    }

    /** Something came to the front, or whoever asked for it is back home. */
    fun stop() {
        next?.let { home.main.removeCallbacks(it) }
        next = null
    }
}
