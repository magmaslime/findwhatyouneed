package com.magmaslime.promptlauncher

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.os.health.SystemHealthManager
import android.os.health.UidHealthStats
import java.util.Locale

/** What this launcher itself has used, from Android's own battery records. Other apps' numbers are not visible to it. */
class Power(private val cpu: Long, private val over: Long, private val bytes: Long, private val awake: Long, private val sinceCharge: Boolean) {
    /** Processor time as a share of the time it covers. */
    private val share get() = if (over <= 0) 0.0 else cpu * 100.0 / over

    fun lines(): List<Pair<String, String>> = listOfNotNull(
        "Processor time" to length(cpu),
        "Measured over" to length(over) + if (sinceCharge) " on battery" else " since it started",
        "Busy" to String.format(Locale.US, if (share < 1) "%.2f%%" else "%.1f%%", share) + " of the time",
        if (sinceCharge) "Keeping the phone awake" to length(awake) else null,
        if (sinceCharge) "Internet" to "${bytes / 1024} KB" else null,
    )

    companion object {
        fun read(c: Context): Power = try {
            val s = c.getSystemService(SystemHealthManager::class.java).takeMyUidSnapshot()
            fun get(key: Int) = if (s.hasMeasurement(key)) s.getMeasurement(key) else 0L
            val over = get(UidHealthStats.MEASUREMENT_REALTIME_BATTERY_MS)
            val cpu = get(UidHealthStats.MEASUREMENT_USER_CPU_TIME_MS) + get(UidHealthStats.MEASUREMENT_SYSTEM_CPU_TIME_MS)
            require(over > 0 && cpu > 0)
            val awake = if (s.hasTimers(UidHealthStats.TIMERS_WAKELOCKS_PARTIAL)) s.getTimers(UidHealthStats.TIMERS_WAKELOCKS_PARTIAL).values.sumOf { it.time } else 0L
            val bytes = get(UidHealthStats.MEASUREMENT_WIFI_RX_BYTES) + get(UidHealthStats.MEASUREMENT_WIFI_TX_BYTES) +
                get(UidHealthStats.MEASUREMENT_MOBILE_RX_BYTES) + get(UidHealthStats.MEASUREMENT_MOBILE_TX_BYTES)
            Power(cpu, over, bytes, awake, true)
        } catch (_: Exception) {
            Power(Process.getElapsedCpuTime(), SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime(), 0, 0, false)
        }

        private fun length(ms: Long): String = when {
            ms < 60_000 -> String.format(Locale.US, "%.1f s", ms / 1000.0)
            ms < 3_600_000 -> "${ms / 60_000} min ${ms / 1000 % 60} s"
            else -> "${ms / 3_600_000} h ${ms / 60_000 % 60} min"
        }
    }
}
