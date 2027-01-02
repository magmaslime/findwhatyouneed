package com.magmaslime.promptlauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View

/** One thing that was said. [who] is null for what was written on this phone. [picture] can only be read while its notification waits. */
class Line(val who: String?, val text: String, val time: Long, val picture: Uri? = null)

/** What one waiting notification says. */
@Suppress("DEPRECATION")
class Message(private val n: StatusBarNotification) {
    private val extras: Bundle = n.notification.extras
    val key: String get() = n.key
    val app: String get() = n.packageName

    /** Messengers list what was said last. Some add older lines, to remind of what it is about. */
    private val list = listOf(Notification.EXTRA_HISTORIC_MESSAGES, Notification.EXTRA_MESSAGES)
        .flatMap { extras.getParcelableArray(it).orEmpty().filterIsInstance<Bundle>() }
    private val me = if (Build.VERSION.SDK_INT >= 28) extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) else null
    private val group = said(Notification.EXTRA_CONVERSATION_TITLE)
    private val posted = n.notification.`when`.takeIf { it > 0 } ?: n.postTime

    val title = group ?: said(Notification.EXTRA_TITLE) ?: said(Notification.EXTRA_TITLE_BIG).orEmpty()

    /** What it says, the oldest first. Without a list it is one line. */
    val lines: List<Line> = list.mapNotNull { line(it) }.sortedBy { it.time }.ifEmpty {
        val words = listOfNotNull(said(Notification.EXTRA_TEXT), said(Notification.EXTRA_BIG_TEXT), extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString())
        listOf(Line(if (group == null) "" else said(Notification.EXTRA_TITLE).orEmpty(), words.maxByOrNull { it.length }.orEmpty(), posted))
    }
    val listed get() = list.isNotEmpty()
    val time get() = lines.last().time
    val text get() = lines.last().run { (if (who == null) "You: " else if (who.isEmpty() || who == title) "" else "$who: ") + text }

    /** It is from a chat, and neither a letter nor an app telling something. Messengers show that in different ways. */
    val personal = listed || n.notification.run {
        category == Notification.CATEGORY_MESSAGE || category != Notification.CATEGORY_EMAIL &&
            (shortcutId != null || actions.orEmpty().any { a -> a.remoteInputs.orEmpty().any { it.allowFreeFormInput } })
    }

    /** What its chat goes by. */
    val chat = Chats.key(app, n.notification.shortcutId ?: title)

    /** What it belongs to, which is its chat or only itself. */
    val topic get() = if (personal) chat else key

    private fun said(what: String) = extras.getCharSequence(what)?.toString()?.trim()?.ifEmpty { null }

    private fun writer(line: Bundle) = if (Build.VERSION.SDK_INT >= 28) line.getParcelable<Person>("sender_person") else null

    private fun line(b: Bundle): Line? {
        val words = b.getCharSequence("text")?.toString()?.trim().orEmpty()
        val picture = b.getParcelable<Uri>("uri")?.takeIf { b.getString("type").orEmpty().startsWith("image/") }
        if (words.isEmpty() && picture == null) return null
        val person = writer(b)
        val name = (if (Build.VERSION.SDK_INT >= 28) person?.name else null) ?: b.getCharSequence("sender")
        // Mostly, nobody is named for what was answered from here.
        val own = if (person == null) name == null else Build.VERSION.SDK_INT >= 28 && me != null && person.key == me.key && name.toString() == me.name.toString()
        return Line(if (own) null else name?.toString().orEmpty(), words.ifEmpty { "Photo" }, b.getLong("time").takeIf { it > 0 } ?: posted, picture)
    }

    /** How long ago it came, in as few letters as possible. */
    fun ago(now: Long = System.currentTimeMillis()): String {
        val minutes = (now - time) / 60_000
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "$minutes min"
            minutes < 1440 -> "${minutes / 60} h"
            else -> "${minutes / 1440} d"
        }
    }

    /** Who wrote it, or what it is about. Null if the app gave no picture. Not for the main thread. */
    fun face(c: Context): Drawable? {
        val who = if (Build.VERSION.SDK_INT >= 28) list.mapNotNull { writer(it)?.icon }.lastOrNull() else null
        val what = n.notification.getLargeIcon()
        return (if (group == null) listOf(who, what) else listOf(what, who)).firstNotNullOfOrNull { i ->
            try { i?.loadDrawable(c) } catch (_: Exception) { null }
        }
    }

    /** Goes to where it leads, such as its chat, and takes it off the list like a tap on the notification does. False if it leads nowhere. */
    fun open(from: View): Boolean {
        val way = n.notification.contentIntent ?: return false
        val how = ActivityOptions.makeScaleUpAnimation(from, 0, 0, from.width, from.height)
        // Android wants to hear that the other app may come to the front for this.
        if (Build.VERSION.SDK_INT >= 34) how.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        try {
            way.send(from.context, 0, null, null, null, null, how.toBundle())
        } catch (_: PendingIntent.CanceledException) {
            return false
        }
        if (n.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) Badges.clear(key)
        return true
    }
}
