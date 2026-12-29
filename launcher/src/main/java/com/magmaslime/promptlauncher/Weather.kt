package com.magmaslime.promptlauncher

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.Locale
import java.util.TimeZone
import java.util.WeakHashMap
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The weather from open-meteo.com, which needs no account. It is for one city, or for where the phone is once the user
 * turns that on. Then the rough area is all that is asked of Android and all that is sent, and only while home is in front.
 */
object Weather {
    /** A place on the map. The [name] is empty if nothing could name it; the [region] is such as "Texas, United States". */
    class Spot(val name: String, val lat: Double, val lon: Double, val region: String = "") {
        /** Close enough to have the same weather and the same name. */
        fun near(lat: Double, lon: Double) = hypot((this.lat - lat) * 111, (this.lon - lon) * 111 * cos(Math.toRadians(lat))) < 3

        fun toJson(): JSONObject = JSONObject().put("name", name).put("lat", lat).put("lon", lon).put("region", region)

        companion object {
            fun read(s: String?): Spot? = try {
                s?.let(::JSONObject)?.let { Spot(it.optString("name"), it.getDouble("lat"), it.getDouble("lon"), it.optString("region")) }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** What the hour from [time] on brings. The [chance] of rain or snow is in percent, if it was given. */
    class Hour(val time: LocalDateTime, val degrees: Int, val code: Int, val day: Boolean, val chance: Int?) {
        // Only told if the forecast and its chance agree.
        val wet get() = code >= 51 && (chance ?: 100) >= 40
        val dry get() = code < 51 && (chance ?: 0) < 40
    }

    class Day(val date: LocalDate, val code: Int, val high: Int, val low: Int, val chance: Int? = null) {
        /** Such as Wed. */
        val name: String get() = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }

    /** The weather as it is at one moment. The first of [hours] is the one that is going on, the first of [days] is tomorrow. */
    class Now(
        val city: String, val here: Boolean, val time: LocalDateTime, val degrees: Int, val code: Int, val day: Boolean,
        val today: Day, val days: List<Day>, val hours: List<Hour>, val feels: Int?, val humidity: Int?, val wind: String?, private val age: Int,
    ) {
        val high get() = today.high
        val low get() = today.low
        val words get() = words(code, day)

        /** Says so when it could not be asked again for long; until then the forecast fills in. */
        val stale get() = if (age < 12) null else "Updated ${if (age < 48) "$age h" else "${age / 24} days"} ago"

        /** Rain or snow in the next twelve hours, or when it stops. Null if it stays dry. */
        fun rain(c: Context): String? {
            if (code >= 51) {
                val next = hours.drop(1).take(12)
                val dry = next.firstOrNull { it.dry }
                return if (dry != null) "Dry from ${clock(c, dry.time)}" else if (next.size == 12 && next.all { it.code >= 51 }) "$words for the next 12 hours" else null
            }
            val next = hours.take(13)
            val first = next.indexOfFirst { it.wet }
            if (first < 0) return null
            // A shower that turns into a storm is called a storm.
            val what = words(next.drop(first).takeWhile { it.wet }.maxBy { h -> STEPS.indexOfFirst { h.code in it } }.code)
            return if (first == 0) "$what soon" else "$what from ${clock(c, next[first].time)}"
        }

        /** The one thing worth knowing next. */
        fun line(c: Context): String = stale ?: rain(c) ?: if (time.hour >= 18 && days.isNotEmpty()) {
            "Tomorrow ${days[0].high}°, ${words(days[0].code).lowercase()}"
        } else "High $high°, low $low°"
    }

    fun words(code: Int, day: Boolean = true) = when (code) {
        0 -> if (day) "Sunny" else "Clear"
        1 -> if (day) "Mostly sunny" else "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 61..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Storm"
        else -> ""
    }

    /** From the mildest to what matters most. */
    private val STEPS = listOf(51..57, 61..67, 80..82, 71..77, 85..86, 95..99)

    /** Such as 3 PM or 15:00. */
    fun clock(c: Context, t: LocalDateTime): String =
        if (DateFormat.is24HourFormat(c)) "%d:%02d".format(Locale.US, t.hour, t.minute) else "${(t.hour + 11) % 12 + 1} ${if (t.hour < 12) "AM" else "PM"}"

    /** Everything one answer said, of which [at] picks what holds at a given time. */
    class Report(o: JSONObject) {
        private val city = o.optString("city")
        val here = o.optBoolean("here")

        /** Kept by a version of the launcher that didn't ask for the hours yet. */
        val old = !o.has("here")
        private val zone: ZoneId = if (o.has("utc_offset_seconds")) ZoneOffset.ofTotalSeconds(o.getInt("utc_offset_seconds")) else ZoneId.systemDefault()
        private val current: JSONObject = o.getJSONObject("current")
        private val degrees = current.getDouble("temperature_2m").roundToInt()
        private val feels = current.number("apparent_temperature")
        private val humidity = current.number("relative_humidity_2m")
        private val wind = current.number("wind_speed_10m")?.let { "$it ${o.optJSONObject("current_units")?.optString("wind_speed_10m").orEmpty()}".trim().replace("mp/h", "mph") }

        val hours: List<Hour> = o.optJSONObject("hourly")?.let { h ->
            val time = h.getJSONArray("time")
            val warm = h.getJSONArray("temperature_2m")
            val codes = h.getJSONArray("weather_code")
            val light = h.getJSONArray("is_day")
            val chance = h.optJSONArray("precipitation_probability")
            // The temperature is that of the moment itself, but rain is what fell in the hour before.
            (0 until time.length() - 1).filter { !warm.isNull(it) && !codes.isNull(it + 1) }.map {
                Hour(LocalDateTime.parse(time.getString(it)), warm.getDouble(it).roundToInt(), codes.getInt(it + 1), light.optInt(it, 1) == 1, chance?.number(it + 1))
            }
        }.orEmpty()

        private val days: List<Day> = o.getJSONObject("daily").let { d ->
            val dates = d.getJSONArray("time")
            val codes = d.getJSONArray("weather_code")
            val high = d.getJSONArray("temperature_2m_max")
            val low = d.getJSONArray("temperature_2m_min")
            val chance = d.optJSONArray("precipitation_probability_max")
            (0 until dates.length()).filter { !codes.isNull(it) && !high.isNull(it) && !low.isNull(it) }.map {
                Day(LocalDate.parse(dates.getString(it)), codes.getInt(it), high.getDouble(it).roundToInt(), low.getDouble(it).roundToInt(), chance?.number(it))
            }
        }.also { require(it.isNotEmpty()) }

        fun at(time: Long, asked: Long): Now {
            val local = LocalDateTime.ofInstant(Instant.ofEpochMilli(time), zone)
            val from = local.truncatedTo(ChronoUnit.HOURS)
            val ahead = hours.filter { it.time >= from }
            // What was measured more than an hour ago gives way to what was forecast for now.
            val hour = ahead.firstOrNull()?.takeIf { it.time == from && time - asked > 3_600_000 }
            val today = days.lastOrNull { it.date <= local.toLocalDate() } ?: days[0]
            return Now(
                city.ifEmpty { if (here) "Your area" else "Last known area" }, here, local, hour?.degrees ?: degrees, hour?.code ?: current.getInt("weather_code"), hour?.day ?: (current.optInt("is_day", 1) == 1),
                today, days.filter { it.date > today.date }, ahead, if (hour == null) feels else null, if (hour == null) humidity else null, if (hour == null) wind else null,
                ((time - asked) / 3_600_000).toInt(),
            )
        }

        private fun JSONObject.number(key: String) = if (isNull(key)) null else getDouble(key).roundToInt()
        private fun JSONArray.number(i: Int) = if (isNull(i)) null else getDouble(i).roundToInt()
    }

    var now: Now? = null
        private set

    /** What went wrong the last time, in words for the user. */
    var note: String? = null
        private set

    /** Whether trying again could help. */
    val again get() = note == OFFLINE || note == LOST
    val busy get() = asking == turn

    /** Another place or unit was chosen, and what is shown isn't for that yet. */
    fun waited(c: Context) = prefs(c).getBoolean("weatherDue", false)

    var places = "https://geocoding-api.open-meteo.com"
    var forecast = "https://api.open-meteo.com"

    private val views: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())
    private val main = Handler(Looper.getMainLooper())
    private var saved: String? = null
    private var report: Report? = null

    /** When the phone was last asked where it is, on the clock that nobody can set. */
    private var looked = -300_001L
    private var failed = -60_001L

    /** The phone's location was switched off when it was last asked. */
    private var off = false

    /** Goes up with every choice of place or unit, so that answers to an earlier choice are dropped. */
    private var turn = 0
    private var asking = -1

    /** Hears of every change, for as long as the forecast is open. */
    var onChange: (() -> Unit)? = null

    fun attach(v: View) { views += v }

    private fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    // ---- which place

    /** Until one is chosen, the city the phone's time zone is named after: Asia/Tokyo gives Tokyo. */
    fun city(c: Context) = prefs(c).getString("city", null)
        ?: TimeZone.getDefault().id.substringAfterLast('/', "").replace('_', ' ')

    /** Where that is, once it was looked up. */
    fun spot(c: Context) = known(prefs(c), city(c))

    /** Whether the weather should go where the phone goes. */
    fun following(c: Context) = prefs(c).getBoolean("here", false)

    /** Nobody has said where they are, so the time zone's city is only a guess. */
    fun guessed(c: Context) = !following(c) && prefs(c).getString("city", null) == null

    /** Tells that it is a guess, until the forecast has been opened once. */
    fun hint(c: Context) = guessed(c) && !prefs(c).getBoolean("weatherOpened", false)

    /** Someone is looking, so whatever went wrong last time is tried again. */
    fun opened(c: Context) {
        prefs(c).edit().putBoolean("weatherOpened", true).apply { if (note != null) putBoolean("weatherDue", true) }.apply()
        failed = -60_001
        refresh(c)
    }

    fun fahrenheit(c: Context): Boolean = prefs(c).getString("degrees", null)?.let { it == "F" }
        // Android 14 has a setting for it.
        ?: Locale.getDefault(Locale.Category.FORMAT).getUnicodeLocaleType("mu")?.startsWith("fahrenhe") ?: (Locale.getDefault().country == "US")

    private fun choice(c: Context, change: SharedPreferences.Editor.() -> Unit) {
        prefs(c).edit().putBoolean("weatherDue", true).apply { change() }.apply()
        turn++
        failed = -60_001
        refresh(c)
    }

    fun choose(c: Context, city: String, spot: Spot? = null) = choice(c) {
        putString("city", city)
        if (spot != null) putString("citySpot", spot.toJson().put("for", city).toString())
    }

    fun follow(c: Context, on: Boolean) = choice(c) {
        putBoolean("here", on)
        if (!on) remove("hereSpot")
    }

    fun use(c: Context, fahrenheit: Boolean) = choice(c) { putString("degrees", if (fahrenheit) "F" else "C") }

    private fun known(p: SharedPreferences, city: String): Spot? {
        val s = p.getString("citySpot", null) ?: return null
        return if (runCatching { JSONObject(s).getString("for") }.getOrNull() == city) Spot.read(s) else null
    }

    /** Looks a city up without choosing it. [then] gets it, or why there is none. */
    fun look(city: String, then: (Spot?, String) -> Unit) = thread {
        val found = runCatching { find(city) }
        main.post { then(found.getOrNull(), if (found.isSuccess) "There’s no place called “$city”" else OFFLINE) }
    }

    // ---- asking

    /**
     * Shows what was last known at once. Asks again if that is over half an hour old, or if the phone has gone
     * somewhere else meanwhile.
     */
    fun refresh(c: Context) {
        val app = c.applicationContext
        val p = prefs(app)
        val text = p.getString("weather", null)
        if (text !== saved) {
            saved = text
            report = text?.let(::read)
        }
        val asked = p.getLong("weatherAt", 0)
        val time = System.currentTimeMillis()
        now = report?.at(time, asked)
        val follow = following(app) && Where.allowed(app)
        val up = SystemClock.elapsedRealtime()
        val due = report?.let { it.old || (it.here && !follow) } ?: true || waited(app) || time - asked !in 0..1_800_000 || (off && follow && Where.on(app))
        // Without a connection there is no point in trying every time home is shown.
        if (busy || (if (due) up - failed in 0..60_000 else !follow || up - looked in 0..300_000)) return changed()
        looked = up
        asking = turn
        changed()
        val mine = turn
        val was = off
        thread {
            val got = try { answer(app, p, follow, due) } catch (_: Exception) { Answer(note = OFFLINE, off = was) }
            main.post {
                if (mine != turn) return@post
                asking = -1
                off = got.off
                if (due && got.text == null) failed = SystemClock.elapsedRealtime()
                if (got.text != null) {
                    p.edit().putString("weather", got.text).putLong("weatherAt", System.currentTimeMillis()).remove("weatherDue").apply()
                    refresh(app)
                }
                // Nothing has changed if the phone was only asked whether it had moved.
                if (due || got.text != null) note = got.note
                changed()
            }
            // Finding a name can take its time, which the weather doesn't wait for.
            val spot = got.unnamed ?: return@thread
            val name = Where.name(app, spot.lat, spot.lon) ?: return@thread
            main.post {
                if (mine != turn) return@post
                val o = p.getString("weather", null)?.let(::JSONObject)?.put("city", name) ?: return@post
                p.edit().putString("hereSpot", Spot(name, spot.lat, spot.lon).toJson().toString()).putString("weather", o.toString()).apply()
                refresh(app)
            }
        }
    }

    /** The [text] is null if there is nothing new; [unnamed] is a place that still needs a name. */
    private class Answer(val text: String? = null, val note: String? = null, val unnamed: Spot? = null, val off: Boolean = false)

    private fun answer(c: Context, p: SharedPreferences, follow: Boolean, due: Boolean): Answer {
        var note: String? = null
        var spot: Spot? = null
        var here = false
        val on = Where.on(c)
        if (following(c)) {
            val before = Spot.read(p.getString("hereSpot", null))
            // The last known place is better than none, but then it isn't shown as where the phone is.
            spot = before
            if (!follow) note = "Android no longer lets the launcher see where you are"
            else {
                // Android renews what it tells about the rough area only every ten minutes. Whoever just switched this on gets a fresh look.
                val l = Where.last(c, if (due && before == null) 60_000 else 1_200_000) ?: if (due) Where.now(c) ?: Where.last(c, 86_400_000) else null
                here = l != null
                if (l == null) note = if (on) LOST else "The phone’s location is switched off"
                else if (before == null || !before.near(l.latitude, l.longitude)) spot = Spot("", l.latitude, l.longitude)
                // Still in the same place, and the weather is new enough.
                if (!due && spot === before) return Answer(off = !on)
            }
        }
        if (spot == null) {
            val city = city(c)
            if (city.isEmpty()) return Answer(note = "No place chosen yet")
            spot = known(p, city) ?: find(city)?.also { p.edit().putString("citySpot", it.toJson().put("for", city).toString()).apply() }
                ?: return Answer(note = "There’s no place called “$city”")
        }
        val o = ask(spot, fahrenheit(c)).put("city", spot.name).put("here", here)
        // Something that can't be read is not worth keeping.
        val text = o.toString().takeIf { read(it) != null } ?: return Answer(note = OFFLINE)
        if (here) p.edit().putString("hereSpot", spot.toJson().toString()).apply()
        return Answer(text, note, spot.takeIf { it.name.isEmpty() }, !on)
    }

    private const val OFFLINE = "Couldn’t reach the weather service"
    private const val LOST = "Couldn’t find out where you are"

    /** The place by that name, or null if there is none. */
    fun find(city: String): Spot? = get("$places/v1/search?count=1&name=" + URLEncoder.encode(city, "UTF-8")).optJSONArray("results")?.optJSONObject(0)?.let {
        val name = it.getString("name")
        // Zeros are left out.
        Spot(name, it.optDouble("latitude", 0.0), it.optDouble("longitude", 0.0), listOf(it.optString("admin1"), it.optString("country")).filter { s -> s.isNotEmpty() && s != name }.joinToString())
    }

    fun ask(s: Spot, fahrenheit: Boolean): JSONObject {
        val wind = when (Locale.getDefault().country) {
            "US", "GB" -> "&wind_speed_unit=mph"
            "JP", "KR", "CN", "TW", "RU", "MN", "NO", "SE", "FI", "DK", "IS" -> "&wind_speed_unit=ms"
            else -> ""
        }
        // Two decimals are about a kilometre.
        val from = String.format(Locale.US, "%s/v1/forecast?latitude=%.2f&longitude=%.2f&timezone=auto&forecast_days=7", forecast, s.lat, s.lon) + wind + if (fahrenheit) "&temperature_unit=fahrenheit" else ""
        return try {
            get(
                "$from&forecast_hours=48&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m" +
                    "&hourly=temperature_2m,weather_code,is_day,precipitation_probability&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max",
            )
        } catch (_: Refused) {
            // Should the service ever stop knowing one of the extras, the main things still come.
            get("$from&current=temperature_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min")
        }
    }

    fun read(s: String): Report? = try { Report(JSONObject(s)) } catch (_: Exception) { null }

    private fun changed() {
        views.forEach { it.invalidate() }
        onChange?.invoke()
    }

    /** The service didn't understand the question. */
    private class Refused : Exception()

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        try {
            if (c.responseCode == 400) throw Refused()
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }
}
