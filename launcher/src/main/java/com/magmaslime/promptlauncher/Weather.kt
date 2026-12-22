package com.magmaslime.promptlauncher

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.WeakHashMap
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** The weather for one city, from open-meteo.com, which needs no account. Only the city is sent, never the phone's position. */
object Weather {
    class Now(val city: String, val degrees: Int, val high: Int, val low: Int, val code: Int, val day: Boolean) {
        val words get() = when (code) {
            0 -> if (day) "Sunny" else "Clear"
            1, 2 -> "Partly cloudy"
            3 -> "Cloudy"
            45, 48 -> "Fog"
            in 51..57 -> "Drizzle"
            in 61..67, in 80..82 -> "Rain"
            in 71..77, 85, 86 -> "Snow"
            in 95..99 -> "Storm"
            else -> ""
        }
    }

    var now: Now? = null
        private set
    var places = "https://geocoding-api.open-meteo.com"
    var forecast = "https://api.open-meteo.com"
    /** When [now] was measured. */
    var at = 0L
        private set
    private val views: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())
    private var busy = false

    fun attach(v: View) { views += v }

    /** Until one is chosen, the city the phone's time zone is named after: Asia/Tokyo gives Tokyo. */
    fun city(c: Context) = prefs(c).getString("city", null)
        ?: TimeZone.getDefault().id.substringAfterLast('/', "").replace('_', ' ')

    fun choose(c: Context, city: String) {
        prefs(c).edit().putString("city", city).remove("weather").apply()
        now = null
        refresh(c)
    }

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** Shows what was last known at once and asks again if that is over half an hour old. */
    fun refresh(c: Context, then: (Boolean) -> Unit = {}) {
        val p = prefs(c.applicationContext)
        val saved = p.getString("weather", null)
        if (saved != null) now = read(saved)
        at = p.getLong("weatherAt", 0)
        views.forEach { it.invalidate() }
        val city = city(c)
        val age = System.currentTimeMillis() - p.getLong("weatherAt", 0)
        if (busy || city.isEmpty() || (saved != null && age in 0..1_800_000)) return
        busy = true
        thread {
            val got = runCatching { fetch(city, Locale.getDefault().country == "US") }.getOrNull()
            Handler(Looper.getMainLooper()).post {
                busy = false
                // The city may have been changed meanwhile.
                if (city != city(c)) return@post refresh(c, then)
                if (got != null) {
                    p.edit().putString("weather", got).putLong("weatherAt", System.currentTimeMillis()).apply()
                    now = read(got)
                    at = System.currentTimeMillis()
                    views.forEach { it.invalidate() }
                }
                then(got != null)
            }
        }
    }

    fun fetch(city: String, fahrenheit: Boolean): String {
        val found = get("$places/v1/search?count=1&name=" + URLEncoder.encode(city, "UTF-8")).getJSONArray("results").getJSONObject(0)
        val w = get(
            "$forecast/v1/forecast?latitude=${found.getDouble("latitude")}&longitude=${found.getDouble("longitude")}" +
                "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto" +
                if (fahrenheit) "&temperature_unit=fahrenheit" else "",
        )
        return w.put("city", found.getString("name")).toString()
    }

    fun read(s: String): Now? = try {
        val o = JSONObject(s)
        val c = o.getJSONObject("current")
        val d = o.getJSONObject("daily")
        Now(
            o.getString("city"), c.getDouble("temperature_2m").roundToInt(), d.getJSONArray("temperature_2m_max").getDouble(0).roundToInt(),
            d.getJSONArray("temperature_2m_min").getDouble(0).roundToInt(), c.getInt("weather_code"), c.getInt("is_day") == 1,
        )
    } catch (_: Exception) {
        null
    }

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try {
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }
}
