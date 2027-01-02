package com.magmaslime.promptlauncher

import android.app.PendingIntent
import kotlin.math.abs

/** One chat, as far as it came in notifications, with the oldest line first. The last of them led there by this [way]. */
class Chat(val key: String, val app: String, val name: String, val lines: List<Line>, var way: PendingIntent? = null) {
    /** Others write here than the one it is named after. */
    val group get() = lines.any { !it.who.isNullOrEmpty() && it.who != name }
}

/**
 * What was said in chats lately, put together from their notifications. A messenger tells the other side that something
 * was read once it opens the chat itself, and never learns that someone looked at a notification.
 * Nothing of this is written down or sent: it is gone when the phone restarts.
 */
object Chats {
    private const val LINES = 50
    private const val CHATS = 50

    /** The same words this soon after each other are one message that was posted twice, for example again with a picture. */
    private const val TWICE = 10_000

    /** The one that was quiet for longest comes first. */
    private val known = LinkedHashMap<String, Chat>()

    operator fun get(key: String) = known[key]

    /** The chat with someone an app offers to write to. */
    fun with(app: String, id: String, name: String) = known[key(app, id)] ?: known.values.lastOrNull { it.app == app && it.name == name }

    fun key(app: String, id: String) = "$app/$id"

    /** Adds what [m] says to its chat. */
    fun hear(m: Message) {
        val old = known.remove(m.chat)
        val before = old?.lines.orEmpty()
        // A messenger lists everything from its first line on, so what was changed or taken back there is here as well.
        val now = if (m.listed) before.filter { old -> old.time < m.lines[0].time && m.lines.none { same(it, old) } } + m.lines
        else before + listOfNotNull(rest(before, m.lines[0]))
        val way = m.way?.takeIf { m.written }
        // Some apps lead all their notifications to what came last. That is not the way to the chats before it any more.
        if (way != null) for (c in known.values) if (c.way == way) c.way = null
        known[m.chat] = Chat(m.chat, m.app, m.title, now.sortedBy { it.time }.takeLast(LINES), way ?: old?.way)
        if (known.size > CHATS) known.remove(known.keys.first())
    }

    private fun same(a: Line, b: Line) = a.who == b.who && a.text == b.text && abs(a.time - b.time) < TWICE

    /** What is new in [line] after [before], if anything. Other apps tell one line at a time, or pile up in one text what was said lately. */
    private fun rest(before: List<Line>, line: Line): Line? {
        if (before.any { same(it, line) }) return null
        for (i in before.indices) {
            val pile = before.drop(i).joinToString("\n") { it.text }
            if (line.text == pile && i < before.lastIndex) return null
            if (line.text.startsWith(pile + "\n")) return Line(line.who, line.text.substring(pile.length + 1), line.time)
        }
        return line
    }

    fun forget() = known.clear()
}
