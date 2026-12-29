package com.magmaslime.promptlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import java.util.Locale
import java.util.Optional
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Roughly where the phone is. The exact spot is never asked for, and nothing at all until the user has allowed it. */
@SuppressLint("MissingPermission") // every call is guarded, and a refusal simply gives no place
object Where {
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun manager(c: Context) = c.getSystemService(LocationManager::class.java)

    /** Whether the phone's own switch for location is on. */
    fun on(c: Context): Boolean {
        val m = manager(c) ?: return false
        return if (Build.VERSION.SDK_INT >= 28) m.isLocationEnabled else m.getProviders(true).any { it != LocationManager.PASSIVE_PROVIDER }
    }

    private fun age(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000

    /** Where the phone was last seen by any app, if not longer than [most] milliseconds ago. Costs nothing. */
    fun last(c: Context, most: Long): Location? {
        val m = manager(c)?.takeIf { on(c) } ?: return null
        return m.allProviders.mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.filter { age(it) in 0..most }.minByOrNull { age(it) }
    }

    /** Finds out where the phone is now, by the networks around it rather than by satellite. Takes a while, so not for the main thread. */
    fun now(c: Context): Location? {
        val m = manager(c)?.takeIf { on(c) } ?: return null
        val ways = listOf(LocationManager.NETWORK_PROVIDER, "fused", LocationManager.GPS_PROVIDER).filter { it in m.allProviders && runCatching { m.isProviderEnabled(it) }.getOrDefault(false) }
        val answers = LinkedBlockingQueue<Optional<Location>>()
        // Satellites are only for phones that know no other way.
        val stops = (ways - LocationManager.GPS_PROVIDER).ifEmpty { ways }.mapNotNull { way -> runCatching { ask(m, way) { answers += Optional.ofNullable(it) } }.getOrNull() }
        try {
            // The first that knows wins.
            repeat(stops.size) {
                val answer = answers.poll(20, TimeUnit.SECONDS) ?: return null
                if (answer.isPresent) return answer.get()
            }
            return null
        } finally {
            stops.forEach { it() }
        }
    }

    /** Asks one of them. [then] hears a place, or null if there will be none. Gives what stops it. */
    private fun ask(m: LocationManager, way: String, then: (Location?) -> Unit): () -> Unit {
        if (Build.VERSION.SDK_INT >= 30) {
            val stop = CancellationSignal()
            m.getCurrentLocation(way, stop, { it.run() }) { then(it) }
            return { stop.cancel() }
        }
        // Older Androids call all of these, so none may be left out.
        val hear = object : LocationListener {
            override fun onLocationChanged(l: Location) = then(l)
            override fun onProviderEnabled(p: String) = Unit
            override fun onProviderDisabled(p: String) = then(null)
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(p: String?, status: Int, extras: Bundle?) = Unit
        }
        @Suppress("DEPRECATION")
        m.requestSingleUpdate(way, hear, Looper.getMainLooper())
        return { m.removeUpdates(hear) }
    }

    /** What people call that place, from the phone's own map service. Not for the main thread either. */
    fun name(c: Context, lat: Double, lon: Double): String? = try {
        @Suppress("DEPRECATION")
        val a = if (Geocoder.isPresent()) Geocoder(c, Locale.getDefault()).getFromLocation(lat, lon, 1)?.firstOrNull() else null
        a?.let { listOf(it.locality, it.subAdminArea, it.adminArea, it.subLocality, it.countryName).firstOrNull { s -> !s.isNullOrBlank() } }
    } catch (_: Exception) {
        null
    }
}
