package com.magmaslime.findwhatyouneed

import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class Place(
    val name: String,
    val kind: String,
    val lat: Double,
    val lon: Double,
    /** Raw OpenStreetMap opening_hours value, "" if the map doesn't say. */
    val hours: String = ""
) {
    fun location(): Location = Location("osm").also {
        it.latitude = lat
        it.longitude = lon
    }

    fun openState(): OpeningHours.State = OpeningHours.state(hours)

    /** Short label for the screen, or "" when the hours are unknown. */
    fun hoursLabel(): String = when {
        hours.trim() == "24/7" -> "OPEN 24/7"
        openState() == OpeningHours.State.OPEN -> "OPEN NOW"
        else -> ""
    }

    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("kind", kind)
        .put("lat", lat)
        .put("lon", lon)
        .put("hours", hours)

    companion object {
        fun fromJson(o: JSONObject): Place? {
            val lat = o.optDouble("lat")
            val lon = o.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) return null
            return Place(o.optString("name"), o.optString("kind"), lat, lon, o.optString("hours"))
        }
    }
}

sealed class FindResult {
    data class Found(val places: List<Place>) : FindResult()
    object NothingNearby : FindResult()
    data class Failed(val reason: String) : FindResult()
}

/**
 * Finds shops: first in the map bundled with the app (instant, no internet),
 * and only where that map has nothing (outside Japan/Mongolia) through the free
 * OpenStreetMap Overpass API.
 */
object PlaceFinder {

    private const val OFFLINE_RADIUS_M = 30_000.0

    // Several public Overpass servers; if one is busy or answers garbage, the next one is tried.
    private val endpoints = listOf(
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass-api.de/api/interpreter",
        "https://overpass.osm.jp/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    private val radiiMeters = listOf(1500, 5000, 15000)

    /** Blocking: call from a background thread. */
    fun find(lat: Double, lon: Double, desire: Desire): FindResult {
        val offline = OfflineShops.nearest(lat, lon, desire.kinds, OFFLINE_RADIUS_M, 20)
        if (offline != null) {
            if (offline.isNotEmpty()) return FindResult.Found(offline)
            // the bundled map knows this area and there's simply nothing open nearby
            if (OfflineShops.covers(lat, lon, OFFLINE_RADIUS_M)) return FindResult.NothingNearby
        }
        return findOnline(lat, lon, desire)
    }

    private fun findOnline(lat: Double, lon: Double, desire: Desire): FindResult {
        val here = Location("me").also {
            it.latitude = lat
            it.longitude = lon
        }
        for (radius in radiiMeters) {
            val problems = ArrayList<String>()
            val elements = ask(buildQuery(lat, lon, radius, desire), problems)
                ?: return FindResult.Failed(problems.joinToString(" · "))
            // "open now only": drop shops the map says are closed right now
            val places = parse(elements).filter { it.openState() != OpeningHours.State.CLOSED }
            if (places.isNotEmpty()) {
                val sorted = places.sortedBy { here.distanceTo(it.location()) }
                return FindResult.Found(sorted.take(20))
            }
        }
        return FindResult.NothingNearby
    }

    private fun buildQuery(lat: Double, lon: Double, radius: Int, desire: Desire): String {
        val around = String.format(Locale.US, "(around:%d,%.6f,%.6f)", radius, lat, lon)
        val parts = desire.filters.joinToString("") { filter -> "nwr$around$filter;" }
        return "[out:json][timeout:25];($parts);out center;"
    }

    /**
     * Returns the "elements" array from the first server that gives a proper answer.
     * Otherwise returns null and lists what each server did wrong in [problems].
     */
    private fun ask(query: String, problems: MutableList<String>): JSONArray? {
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        for (endpoint in endpoints) {
            val host = URL(endpoint).host
            var conn: HttpURLConnection? = null
            try {
                conn = URL(endpoint).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 8_000
                conn.readTimeout = 25_000
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", "FindWhatYouNeed/1.1 (Android joke compass)")
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code != 200) {
                    problems.add("$host $code")
                    continue
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    val start = text.trim().take(24).replace('\n', ' ')
                    problems.add("$host sent \"$start\"")
                    continue
                }
                if (json.optString("remark").contains("error", ignoreCase = true)) {
                    problems.add("$host busy")
                    continue
                }
                val elements = json.optJSONArray("elements")
                if (elements == null) {
                    problems.add("$host empty")
                    continue
                }
                return elements
            } catch (e: IOException) {
                problems.add("$host ${e.javaClass.simpleName}")
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun parse(elements: JSONArray): List<Place> {
        val out = ArrayList<Place>()
        for (i in 0 until elements.length()) {
            val o = elements.optJSONObject(i) ?: continue
            val point = if (o.has("lat")) o else o.optJSONObject("center") ?: continue
            val lat = point.optDouble("lat")
            val lon = point.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) continue
            val tags = o.optJSONObject("tags") ?: continue
            val kind = kindOf(tags)
            val name = tags.optString("name").ifBlank { tags.optString("brand") }.ifBlank { kind }
            out.add(Place(name, kind, lat, lon, tags.optString("opening_hours")))
        }
        return out
    }

    private fun kindOf(tags: JSONObject): String = when (tags.optString("shop")) {
        "convenience" -> "Konbini"
        "alcohol" -> "Liquor shop"
        "beverages" -> "Drinks shop"
        "wine" -> "Wine shop"
        "supermarket" -> "Supermarket"
        "tobacco" -> "Tobacco shop"
        "kiosk" -> "Kiosk"
        else -> when (tags.optString("amenity")) {
            "pub" -> "Pub"
            "bar" -> "Bar"
            "biergarten" -> "Beer garden"
            else -> "Mystery shop"
        }
    }
}
