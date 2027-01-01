package com.magmaslime.promptlauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View

/** What one waiting notification says. It is read when its app is held, and forgotten with the menu that shows it. */
class Message(private val n: StatusBarNotification) {
    private val extras: Bundle = n.notification.extras
    val key: String get() = n.key
    val app: String get() = n.packageName

    /** The newest line of a conversation. Only notifications of chats have one. */
    @Suppress("DEPRECATION")
    private val last = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull { it is Bundle && !it.getCharSequence("text").isNullOrBlank() } as Bundle?

    @Suppress("DEPRECATION")
    private val writer = if (Build.VERSION.SDK_INT >= 28) last?.getParcelable<Person>("sender_person") else null
    private val group = said(Notification.EXTRA_CONVERSATION_TITLE)

    val title = group ?: said(Notification.EXTRA_TITLE) ?: said(Notification.EXTRA_TITLE_BIG).orEmpty()
    val text = last?.let { line ->
        val who = (if (Build.VERSION.SDK_INT >= 28) writer?.name else null) ?: line.getCharSequence("sender")
        // Android names nobody for what was answered from here.
        (if (who == null) "You: " else if (group != null) "$who: " else "") + line.getCharSequence("text")
    } ?: said(Notification.EXTRA_TEXT) ?: said(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString().orEmpty()
    val time = last?.getLong("time")?.takeIf { it > 0 } ?: n.notification.`when`.takeIf { it > 0 } ?: n.postTime

    private fun said(what: String) = extras.getCharSequence(what)?.toString()?.trim()?.ifEmpty { null }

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
        val who = if (Build.VERSION.SDK_INT >= 28) writer?.icon else null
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
