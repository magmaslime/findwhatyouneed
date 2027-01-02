package com.magmaslime.promptlauncher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

class Opened(val app: String, val at: Long)

/** Works out which apps are wanted now: opened often, lately, and around this time of day. */
class Usage(private val context: Context, private val store: Store) {
    /** With usage access, apps opened from anywhere count; without it, only those opened from this launcher. */
    @Suppress("DEPRECATION")
    fun hasAccess(): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val name = AppOpsManager.OPSTR_GET_USAGE_STATS
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(name, Process.myUid(), context.packageName)
        else ops.checkOpNoThrow(name, Process.myUid(), context.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    /** App ids, most wanted first. Reads a lot, so not for the main thread. */
    fun rank(now: Long = System.currentTimeMillis()): List<String> {
        val seen = if (hasAccess()) events(now) else emptyList()
        return rank(seen.ifEmpty { store.opens() }, now, TimeZone.getDefault().getOffset(now))
    }

    /** Milliseconds each app has been in front since midnight. */
    fun today(now: Long): Map<String, Long> = try {
        val here = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(now).atZone(here).toLocalDate().atStartOfDay(here).toInstant().toEpochMilli()
        val found = mutableListOf<Triple<Int, String, Long>>()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(start, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            found += Triple(e.eventType, e.packageName.orEmpty(), e.timeStamp)
        }
        spent(found, now) - context.packageName
    } catch (_: Exception) {
        emptyMap()
    }

    /** Which screens came to the front and left it again, and how many milliseconds after [start]. */
    fun screens(start: Long, end: Long): List<String> {
        if (!hasAccess()) return listOf("no usage access")
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(start, end) ?: return emptyList()
        val e = UsageEvents.Event()
        return buildList {
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                if (e.eventType == OPENED || e.eventType == LEFT) add("+${e.timeStamp - start} ${e.className} ${if (e.eventType == OPENED) "came" else "left"}")
            }
        }
    }

    private val found = ArrayList<Opened>()
    private var last = ""

    /** When the last event that was read happened. Ten days are read once; after that only what is new. */
    private var readTo = 0L

    @Synchronized private fun events(now: Long): List<Opened> = try {
        if (readTo > now) {
            // The clock was set back.
            found.clear()
            last = ""
            readTo = 0
        }
        found.removeAll { it.at < now - 10 * DAY }
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(maxOf(now - 10 * DAY, readTo + 1), now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            readTo = maxOf(readTo, e.timeStamp)
            if (e.eventType != OPENED) continue
            // Moving between screens of one app is still one visit.
            if (e.packageName != last) found += Opened(e.packageName, e.timeStamp)
            last = e.packageName
        }
        found.toList()
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

        // Android 8 has the first two under other names, and tells nothing of the screen.
        private const val OPENED = UsageEvents.Event.ACTIVITY_RESUMED
        private const val LEFT = UsageEvents.Event.ACTIVITY_PAUSED
        private const val SCREEN_OFF = UsageEvents.Event.SCREEN_NON_INTERACTIVE

        /** Adds up time in front from (event type, app, time). */
        fun spent(events: List<Triple<Int, String, Long>>, now: Long): Map<String, Long> {
            val total = HashMap<String, Long>()
            var front: String? = null
            var since = 0L
            fun close(at: Long) {
                front?.let { total[it] = (total[it] ?: 0) + (at - since).coerceAtLeast(0) }
                front = null
            }
            for ((type, app, at) in events) when (type) {
                OPENED -> { close(at); front = app; since = at }
                LEFT -> if (app == front) close(at)
                SCREEN_OFF -> close(at)
            }
            close(now)
            return total
        }

        fun rank(opens: List<Opened>, now: Long, zone: Int = 0): List<String> {
            fun hour(t: Long) = ((t + zone) % DAY) / HOUR.toDouble()
            val scores = HashMap<String, Double>()
            for (o in opens) {
                val days = (now - o.at).coerceAtLeast(0) / DAY.toDouble()
                val apart = abs(hour(o.at) - hour(now)).let { minOf(it, 24 - it) }
                val worth = 0.5.pow(days / 4) * (1 + 2 * exp(-(apart / 2).pow(2)))
                scores[o.app] = (scores[o.app] ?: 0.0) + worth
            }
            return scores.entries.sortedByDescending { it.value }.map { it.key }
        }
    }
}
