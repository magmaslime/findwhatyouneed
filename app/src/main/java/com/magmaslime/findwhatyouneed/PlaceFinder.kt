package com.magmaslime.findwhatyouneed

import android.location.Location
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class Place(val name: String, val kind: String, val lat: Double, val lon: Double) {
    fun location(): Location = Location("osm").also {
        it.latitude = lat
        it.longitude = lon
    }
}

sealed class FindResult {
    data class Found(val places: List<Place>) : FindResult()
    object NothingNearby : FindResult()
    data class Failed(val reason: String) : FindResult()
}

/** Looks up shops on OpenStreetMap through the free Overpass API (no key needed). */
object PlaceFinder {

    private val endpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://overpass.private.coffee/api/interpreter"
    )

    private val radiiMeters = listOf(1500, 5000, 15000)

    /** Blocking: call from a background thread. */
    fun find(lat: Double, lon: Double, desire: Desire): FindResult {
        val here = Location("me").also {
            it.latitude = lat
            it.longitude = lon
        }
        for (radius in radiiMeters) {
            val text = fetch(buildQuery(lat, lon, radius, desire))
                ?: return FindResult.Failed("no connection to the map servers")
            val places = try {
                parse(text)
            } catch (e: Exception) {
                return FindResult.Failed("the map server talked nonsense")
            }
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

    private fun fetch(query: String): String? {
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        for (endpoint in endpoints) {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(endpoint).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 10_000
                conn.readTimeout = 35_000
                conn.doOutput = true
                conn.setRequestProperty("User-Agent", "FindWhatYouNeed/1.0 (Android joke compass)")
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode == 200) {
                    return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            } catch (e: IOException) {
                // try the next server
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun parse(text: String): List<Place> {
        val elements = JSONObject(text).optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until elements.length()) {
            val o = elements.optJSONObject(i) ?: continue
            val center = o.optJSONObject("center")
            val lat: Double
            val lon: Double
            if (o.has("lat") && o.has("lon")) {
                lat = o.getDouble("lat")
                lon = o.getDouble("lon")
            } else if (center != null) {
                lat = center.getDouble("lat")
                lon = center.getDouble("lon")
            } else {
                continue
            }
            val tags = o.optJSONObject("tags") ?: continue
            val kind = kindOf(tags)
            val name = tags.optString("name").ifBlank { tags.optString("brand") }.ifBlank { kind }
            out.add(Place(name, kind, lat, lon))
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
