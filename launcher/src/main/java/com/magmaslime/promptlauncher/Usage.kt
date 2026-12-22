package com.magmaslime.promptlauncher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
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

    private fun events(now: Long): List<Opened> = try {
        val found = mutableListOf<Opened>()
        val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(now - 10 * DAY, now)
        val e = UsageEvents.Event()
        var last = ""
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND) continue
            // Moving between screens of one app is still one visit.
            if (e.packageName != last) found += Opened(e.packageName, e.timeStamp)
            last = e.packageName
        }
        found
    } catch (_: Exception) {
        emptyList()
    }

    companion object {
        private const val HOUR = 3_600_000L
        private const val DAY = 24 * HOUR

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
