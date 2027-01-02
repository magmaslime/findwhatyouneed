package com.magmaslime.promptlauncher

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Rect
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.EditText
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast

/** The weather: where it is for, when it is asked for, and what it says. */
class WeatherTest : HomeTest() {
    @Test fun readsWeather() {
        val server = service { answer(day(14), 71, offset = 32400, degrees = -0.6) }
        val spot = Weather.find("Osaka")!!
        assertEquals("Osaka 34.69374 135.50218 Japan", "${spot.name} ${spot.lat} ${spot.lon} ${spot.region}")
        assertNull(Weather.find("Nowhere at all"))
        val n = Weather.read(Weather.ask(spot, false).put("city", spot.name).toString())!!.at(ms(day(14, 20)), ms(day(14, 10)))
        assertEquals("Osaka -1 11 3 Snow true", "${n.city} ${n.degrees} ${n.high} ${n.low} ${n.words} ${n.day}")
        assertEquals("-4 62 14 km/h", "${n.feels} ${n.humidity} ${n.wind}")
        assertEquals(6, n.days.size)
        assertEquals("/v1/search?count=1&name=Osaka", server.takeRequest().path)
        server.takeRequest()
        val asked = server.takeRequest().requestUrl!!
        assertEquals("34.69 135.50 auto 48 7", listOf("latitude", "longitude", "timezone", "forecast_hours", "forecast_days").joinToString(" ") { asked.queryParameter(it)!! })
        server.shutdown()
        assertNull(Weather.read("nonsense"))
    }

    /** If the service refused what is new in the question, the old question must still work. */
    @Test fun weatherSurvivesARefusedQuestion() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":true,"reason":"Cannot initialize"}"""))
        server.enqueue(MockResponse().setBody("""{"utc_offset_seconds":32400,"current":{"temperature_2m":8.4,"weather_code":3,"is_day":1},"daily":{"time":["2026-12-29"],"weather_code":[3],"temperature_2m_max":[11.2],"temperature_2m_min":[2.6]}}"""))
        server.start()
        Weather.forecast = server.url("").toString().trimEnd('/')
        val n = Weather.read(Weather.ask(Weather.Spot("Tokyo", 35.69, 139.69), false).put("city", "Tokyo").toString())!!.at(ms(day(14)), ms(day(14)))
        assertEquals("8° Cloudy High 11°, low 3°", "${n.degrees}° ${n.words} ${n.line(app)}")
        server.shutdown()
    }

    @Test fun plainAnswersAreEnoughAndBadOnesAreNotAskedForAgain() {
        var body = """{"utc_offset_seconds":32400,"current":{"temperature_2m":8.4,"weather_code":3,"is_day":1},"daily":{"time":["${LocalDate.now()}"],"weather_code":[3],"temperature_2m_max":[11.2],"temperature_2m_min":[2.6]}}"""
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest) = MockResponse().apply { if ("hourly" in r.path!!) setResponseCode(400) else setBody(body) }
        }
        server.start()
        base = server.url("").toString().trimEnd('/')
        weather("Tokyo", 1)
        prefs().edit().putString("citySpot", """{"for":"Tokyo","name":"Tokyo","lat":35.69,"lon":139.69}""").putBoolean("weatherDue", true).commit()
        relaunchCalm()
        until("the plain weather") { Weather.now?.code == 3 && !Weather.busy }
        assertEquals("8° Cloudy, Tokyo. High 11°, low 3°", said())
        fun visit() { Weather.refresh(app); Thread.sleep(150); settle() }
        repeat(3) { visit() }
        assertEquals("refused once, answered once, and that's it", 2, server.requestCount)
        tapWeather()
        assertNull(find { it.javaClass.simpleName == "Hours" && it.isShown })
        assertNotNull(find { it.javaClass.simpleName == "Week" && it.isShown })

        body = """{"something":"else"}"""
        prefs().edit().putBoolean("weatherDue", true).commit()
        visit()
        until("the bad news") { Weather.note != null && !Weather.busy }
        assertEquals("what was known stays", 3, Weather.now!!.code)
        assertNotNull(text("Couldn’t reach the weather service"))
        val asked = server.requestCount
        assertEquals(4, asked)
        repeat(3) { visit() }
        assertEquals("a pause after a failure", asked, server.requestCount)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        visit()
        until("another try") { !Weather.busy }
        assertEquals(asked + 2, server.requestCount)
        press("Couldn’t reach the weather service")
        until("a try for whoever looks") { !Weather.busy }
        assertEquals(asked + 4, server.requestCount)
        server.shutdown()
    }

    @Test fun weatherSaysWhatComesNext() {
        fun line(now: LocalDateTime, answer: String, asked: LocalDateTime = now) = Weather.Report(JSONObject(answer).put("city", "Tokyo")).at(ms(now), ms(asked)).line(app)
        val two = day(14, 20)
        assertEquals("High 11°, low 3°", line(two, answer(two, offset = 32400)))
        assertEquals("Rain from 5 PM", line(two, answer(two, wet = 3..5, offset = 32400)))
        assertEquals("a storm is not called rain", "Storm from 5 PM", line(two, answer(two, wet = 3..5, kind = 95, offset = 32400)))
        assertEquals("Snow soon", line(two, answer(two, wet = 0..2, kind = 73, offset = 32400)))
        assertEquals("rain that is unlikely isn't announced", "High 11°, low 3°", line(two, answer(two, wet = 3..5, chance = 20, offset = 32400)))
        assertEquals("nor is tomorrow's", "High 11°, low 3°", line(two, answer(two, wet = 20..25, offset = 32400)))
        assertEquals("Dry from 5 PM", line(two, answer(two, 61, wet = 0..2, offset = 32400)))
        assertEquals("unlikely rain is not called dry", "Dry from 5 PM", line(two, answer(two, 61, wet = 0..2, chance = 30, offset = 32400)))
        assertEquals("Rain for the next 12 hours", line(two, answer(two, 61, wet = 0..30, offset = 32400)))
        assertEquals("Tomorrow 12°, sunny", line(day(19), answer(day(19), offset = 32400)))
        assertEquals("Rain from 1 AM", line(day(22), answer(day(22), wet = 3..5, offset = 32400)))
        assertEquals("nothing new for a day", "Updated 14 h ago", line(day(23), answer(day(9), offset = 32400), day(9)))
        shadowOf(app).let { Settings.System.putString(app.contentResolver, "time_12_24", "24") }
        assertEquals("Rain from 17:00", line(two, answer(two, wet = 3..5, offset = 32400)))
    }

    @Test fun weatherMovesOnWhileHomeStaysInFront() {
        val server = service { answer(LocalDateTime.now()) }
        prefs().edit().putString("citySpot", """{"for":"Tokyo","name":"Tokyo","lat":35.69,"lon":139.69}""").commit()
        weather("Tokyo", 1)
        relaunchCalm()
        fun asked() = server.requestCount
        assertEquals("new enough", 0, asked())
        prefs().edit().putLong("weatherAt", System.currentTimeMillis() - 1_900_000).commit()
        val later = shadowOf(Looper.getMainLooper())
        later.idleFor(Duration.ofMinutes(11))
        until("an answer") { !Weather.busy }
        assertEquals("nobody touched it, but half an hour is over", 1, asked())
        prefs().edit().putLong("weatherAt", System.currentTimeMillis() - 1_900_000).commit()
        controller.pause().stop()
        later.idleFor(Duration.ofMinutes(25))
        assertEquals("out of sight it doesn't ask", 1, asked())
        controller.restart().resume()
        until("an answer when home is back") { asked() == 2 && !Weather.busy }
        server.shutdown()
    }

    @Test fun oldWeatherGivesWayToTheForecast() {
        val r = Weather.Report(JSONObject(answer(day(9), 1, wet = 5..6, offset = 32400, degrees = 3.0)).put("city", "Tokyo"))
        val soon = r.at(ms(day(9, 40)), ms(day(9)))
        assertEquals("3 1", "${soon.degrees} ${soon.code}")
        val later = r.at(ms(day(14, 30)), ms(day(9)))
        assertEquals("10 61 5", "${later.degrees} ${later.code} ${later.hours[0].time.hour - 9}")
        assertNull("what was measured in the morning is no longer shown", later.feels)
        val next = r.at(ms(day(9).plusDays(1)), ms(day(9)))
        assertEquals("the day moves on with the clock", "12 3", "${next.high} ${next.low}")
        // Nine in the morning in Tokyo is the evening before in New York.
        val york = Weather.Report(JSONObject(answer(day(19).minusDays(1), offset = -18000)).put("city", "New York")).at(ms(day(9)), ms(day(9)))
        assertEquals("28 19", "${york.time.dayOfMonth} ${york.time.hour}")
    }

    private fun setPlace(lat: Double, lon: Double, way: String = "network") {
        val m = shadowOf(app.getSystemService(LocationManager::class.java))
        m.setProviderEnabled(way, true)
        m.simulateLocation(Location(way).apply { latitude = lat; longitude = lon; accuracy = 2000f; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    }

    @Test fun weatherFollowsThePhoneOnceAllowed() {
        prefs().edit().remove("city").remove("weather").commit()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        val server = service { answer(LocalDateTime.now(), 61, wet = 0..2, offset = 32400) }
        fun asked(): String {
            while (true) server.takeRequest(3, TimeUnit.SECONDS)!!.requestUrl!!.let { u -> if (u.encodedPath == "/v1/forecast") return "${u.queryParameter("latitude")} ${u.queryParameter("longitude")}" }
        }
        relaunchCalm()
        until("the first weather") { Weather.now != null && !Weather.busy }
        assertEquals("34.69 135.50", asked())
        assertTrue(said(), said().endsWith("Tokyo. Tap to use your location"))
        shot("30-hint")

        tapWeather()
        assertNotNull("the forecast didn't open", find { it is Forecast })
        assertNotNull(text("Tokyo"))
        shot("30-forecast-first")
        press("Use my location")
        val request = shadowOf(home).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.ACCESS_COARSE_LOCATION), request.requestedPermissions.toList())
        assertFalse("not before Android has said yes", Weather.following(app))

        setPlace(35.44371, 139.63803)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        home.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
        until("the weather of here") { Weather.now?.here == true && !Weather.busy }
        assertEquals("about a kilometre is all that is told", "35.44 139.64", asked())
        assertFalse("a place can't be both", said().contains("Tokyo"))
        shot("30-forecast-here")

        // Within the half hour nothing is asked again, unless the phone went somewhere else.
        val before = server.requestCount
        Weather.refresh(app)
        settle()
        assertEquals(before, server.requestCount)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(6))
        setPlace(35.4501, 139.6402)
        Weather.refresh(app)
        until("a look around") { !Weather.busy }
        assertEquals("just around the corner", before, server.requestCount)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(6))
        setPlace(35.0116, 135.7681)
        Weather.refresh(app)
        until("the weather of Kyoto") { !Weather.busy && server.requestCount > before }
        assertEquals("35.01 135.77", asked())

        press("Use my location")
        until("back to the city") { Weather.now?.here == false && !Weather.busy }
        assertEquals("34.69 135.50", asked())
        assertFalse("the place is not forgotten", prefs().contains("hereSpot"))
        server.shutdown()
    }

    /** A city from an older version, while the phone is somewhere else by now. */
    private fun inTokyoWithHachinohe(): MockWebServer {
        val server = service { answer(LocalDateTime.now(), offset = 32400) }
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        weather("Hachinohe", 1)
        prefs().edit().remove("placeAsked").remove("here").putBoolean("weatherOpened", true).commit()
        setPlace(35.68124, 139.76712)
        NamedPlaces.name = "Chiyoda City"
        relaunchCalm()
        controller.windowFocusChanged(true)
        return server
    }

    @Test fun anOldCityGivesWayToWhereThePhoneIs() {
        val server = inTokyoWithHachinohe()
        assertTrue(said(), said().endsWith("Hachinohe. Tap to use your location"))
        until("Android's question, without anyone having to look for it") { shadowOf(home).lastRequestedPermission != null }
        val request = shadowOf(home).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.ACCESS_COARSE_LOCATION), request.requestedPermissions.toList())
        // Something else came in between, such as a call.
        controller.windowFocusChanged(false)
        home.onRequestPermissionsResult(request.requestCode, emptyArray(), intArrayOf())
        repeat(4) { settle() }
        assertTrue("not while something else is in front", shadowOf(home).lastRequestedPermission === request)
        controller.windowFocusChanged(true)
        until("the question again") { shadowOf(home).lastRequestedPermission !== request }
        answerAndroid(true)
        until("the weather of here") { Weather.now?.city == "Chiyoda City" && !Weather.busy }
        assertTrue(Weather.now!!.here)
        assertFalse(said(), said().contains("Hachinohe"))
        server.shutdown()
    }

    private fun answerAndroid(yes: Boolean) {
        val request = shadowOf(home).lastRequestedPermission
        if (yes) shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        home.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(if (yes) 0 else -1))
        settle()
    }

    @Test fun locationIsOfferedFirstToWhoeverHasAnOldCity() {
        val server = inTokyoWithHachinohe()
        until("Android's question") { shadowOf(home).lastRequestedPermission != null }
        answerAndroid(false)
        assertNull("nobody asked for a lecture", ShadowAlertDialog.getLatestAlertDialog())
        relaunchCalm()
        controller.windowFocusChanged(true)
        repeat(6) { settle() }
        assertNull("it asks by itself only once", shadowOf(home).lastRequestedPermission)
        assertTrue(said(), said().endsWith("Hachinohe. Tap to use your location"))
        shot("30-hint-old")

        tapWeather()
        shot("30-forecast-old")
        val row = described("Use my location")!!
        val seen = Rect()
        assertTrue("it has to be scrolled to", row.getGlobalVisibleRect(seen) && seen.height() == row.height)
        assertNotNull(text("Now it stays on Hachinohe wherever you go."))
        assertFalse("seen once is enough", said().contains("Tap to use"))

        // Refused twice, Android doesn't show its question any more. What helps then is one tap away.
        press("Use my location")
        answerAndroid(false)
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(home).nextStartedActivity.action)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        Weather.refresh(app)
        until("the weather of here, once it was allowed there") { Weather.now?.city == "Chiyoda City" && !Weather.busy }
        assertTrue(Weather.now!!.here)
        server.shutdown()
    }

    @Test fun whoeverAllowedItJustForOnceIsAskedAgain() {
        val server = inTokyoWithHachinohe()
        // Switched on in Hachinohe with an earlier version, and "Only this time" has been over since.
        prefs().edit().putBoolean("here", true).putString("hereSpot", """{"name":"Hachinohe","lat":40.51,"lon":141.49}""").commit()
        relaunchCalm()
        controller.windowFocusChanged(true)
        assertTrue(said(), said().endsWith("Hachinohe. Location isn’t allowed"))
        until("Android's question") { shadowOf(home).lastRequestedPermission != null }
        answerAndroid(true)
        until("the weather of here") { Weather.now?.city == "Chiyoda City" && !Weather.busy }
        assertTrue(Weather.now!!.here)
        // The next time it is only said, because nobody likes to be asked every day.
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        prefs().edit().putLong("hereAt", System.currentTimeMillis() - 4 * 3_600_000).commit()
        relaunchCalm()
        controller.windowFocusChanged(true)
        repeat(6) { settle() }
        assertNull(shadowOf(home).lastRequestedPermission)
        assertTrue(said(), said().endsWith("Chiyoda City. Location isn’t allowed"))
        server.shutdown()
    }

    @Test fun locationThatIsOffIsSwitchedOnRightAway() {
        val server = inTokyoWithHachinohe()
        val phone = shadowOf(app.getSystemService(LocationManager::class.java))
        phone.setLocationEnabled(false)
        // There is no connection either, at first.
        Weather.forecast = "http://127.0.0.1:1"
        until("Android's question") { shadowOf(home).lastRequestedPermission != null }
        answerAndroid(true)
        ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(home).nextStartedActivity.action)
        until("the reason") { said().endsWith("Hachinohe. Location is off") && !Weather.busy }
        assertNotNull(Weather.note)
        Weather.forecast = base
        phone.setLocationEnabled(true)
        setPlace(35.68124, 139.76712)
        controller.pause().resume()
        until("the weather of here") { Weather.now?.city == "Chiyoda City" && !Weather.busy }
        assertFalse(said(), said().contains("Location"))
        server.shutdown()
    }

    @Test fun aPlaceFromLongAgoIsNotCalledHere() {
        val server = inTokyoWithHachinohe()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        Weather.follow(app, true)
        until("the weather of here") { Weather.now?.here == true && Weather.now?.city == "Chiyoda City" && !Weather.busy }
        // For ten hours nobody has known where the phone is, and nobody does now.
        val clock = shadowOf(Looper.getMainLooper())
        clock.idleFor(Duration.ofHours(10))
        prefs().edit().putLong("hereAt", System.currentTimeMillis() - 36_000_000).putLong("weatherAt", System.currentTimeMillis() - 1_900_000).commit()
        Weather.refresh(app)
        for (i in 0 until 60) if (Weather.busy) { Thread.sleep(20); clock.idleFor(Duration.ofSeconds(2)) }
        until("the weather of the last place") { !Weather.busy }
        assertEquals("Chiyoda City", Weather.now!!.city)
        assertFalse(Weather.now!!.here)
        assertEquals(Weather.Block.LOST, Weather.block)
        assertTrue(said(), said().endsWith("Can’t find where you are"))
        shot("30-lost")
        // Five minutes later the phone is found again, long before new weather is due.
        clock.idleFor(Duration.ofMinutes(6))
        setPlace(35.0116, 135.7681)
        NamedPlaces.name = "Kyoto"
        Weather.refresh(app)
        until("the weather of Kyoto") { Weather.now?.city == "Kyoto" && !Weather.busy }
        assertTrue(Weather.now!!.here)
        assertNull(Weather.block)

        // Somewhere else, but without a connection: what is shown is no longer where the phone is.
        clock.idleFor(Duration.ofMinutes(6))
        server.shutdown()
        setPlace(34.69374, 135.50218)
        Weather.refresh(app)
        until("no answer") { !Weather.busy }
        assertEquals("Kyoto", Weather.now!!.city)
        assertFalse(Weather.now!!.here)
    }

    @Test fun onlyAChosenCityStopsTheWeatherFromFollowing() {
        val server = inTokyoWithHachinohe()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertTrue("allowed means wanted", Weather.following(app))
        Weather.choose(app, "Osaka") // as a restored backup does
        until("the weather of here") { Weather.now?.here == true && !Weather.busy }
        assertTrue(Weather.following(app))
        Weather.choose(app, "Osaka", Weather.Spot("Osaka", 34.69374, 135.50218, "Japan"))
        until("the weather of Osaka") { Weather.now?.city == "Osaka" && !Weather.busy }
        assertFalse(Weather.now!!.here)
        assertFalse(Weather.following(app) || Weather.hint(app) || Weather.unasked(app))
        server.shutdown()
    }

    @Test fun phoneIsAskedWhereItIs() {
        val service = shadowOf(app.getSystemService(LocationManager::class.java))
        for (p in listOf("network", "fused", "gps")) service.setProviderEnabled(p, false)
        assertNull("there is nothing to ask", Where.now(app, false))
        for (p in listOf("network", "fused", "gps")) service.setProviderEnabled(p, true)
        var got: Location? = null
        fun asked(p: String) = service.getLocationRequests(p).size
        var asking = thread { got = Where.now(app, true) }
        // Its own timers have to run too before the clock is put forward.
        fun asks(vararg ways: String) = until("a question") { ways.all { asked(it) == 1 } && asking.state == Thread.State.TIMED_WAITING }
        asks("network", "fused")
        assertEquals("satellites cost too much for this", 0, asked("gps"))
        service.simulateLocation(Location("fused").apply { latitude = 35.0116; longitude = 135.7681; accuracy = 2000f; elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
        settle()
        asking.join(3000)
        assertEquals("35.0116 135.7681", "${got?.latitude} ${got?.longitude}")
        assertEquals("nobody is asked any longer", 0, asked("network") + asked("fused"))

        // Once that is no longer new, neither of them knows. Satellites can still help whoever is waiting, but otherwise it is left at that.
        val gps = Location("gps").apply { latitude = 35.68; longitude = 139.76; accuracy = 20f }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        for (waiting in listOf(false, true)) {
            asking = thread { got = Where.now(app, waiting) }
            asks("network", "fused")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
            if (waiting) {
                asks("gps")
                service.simulateLocation(gps.apply { elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
                settle()
            }
            asking.join(3000)
            assertFalse(asking.isAlive)
            assertEquals(if (waiting) 35.68 else null, got?.latitude)
        }
    }

    @Test fun placesGetTheirNames() {
        val server = service { answer(LocalDateTime.now(), offset = 32400) }
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        setPlace(35.44371, 139.63803)
        NamedPlaces.name = "Yokohama"
        prefs().edit().putBoolean("here", true).commit()
        relaunchCalm()
        until("a name") { Weather.now?.city == "Yokohama" }
        assertEquals("Your area", Weather.Report(JSONObject(answer(day(9), offset = 32400)).put("city", "").put("here", true)).at(ms(day(9)), ms(day(9))).city)
        assertEquals("Last known area", Weather.Report(JSONObject(answer(day(9), offset = 32400)).put("city", "").put("here", false)).at(ms(day(9)), ms(day(9))).city)
        assertTrue(said().startsWith("8° Partly cloudy, Yokohama."))
        shot("30-here")
        // Taken back in Android's settings: the last place stays, but no longer as where the phone is.
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        Weather.refresh(app)
        until("the weather without permission") { Weather.now?.here == false }
        assertEquals("Yokohama", Weather.now!!.city)
        assertEquals(Weather.Block.DENIED, Weather.block)
        assertNull("the place is still fresh in mind, so its weather is worth more than the reason", Weather.astray)
        prefs().edit().putLong("hereAt", System.currentTimeMillis() - 4 * 3_600_000).commit()
        Weather.refresh(app)
        assertTrue(said(), said().endsWith("Yokohama. Location isn’t allowed"))
        tapWeather()
        assertNotNull(text("Android no longer lets the launcher see where you are."))
        server.shutdown()
    }

    @Test fun locationSwitchedOffIsSaid() {
        val server = service { answer(LocalDateTime.now()) }
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        weather("Osaka", 1)
        prefs().edit().putBoolean("here", true).putBoolean("weatherDue", true).commit()
        relaunchCalm()
        until("the weather of the city instead") { Weather.now?.code == 2 && !Weather.busy }
        assertTrue(said(), said().endsWith("Osaka. Location is off"))
        shot("30-off")
        tapWeather()
        shot("30-forecast-off")
        press("The phone’s location is off")
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, shadowOf(home).nextStartedActivity.action)
        val before = server.requestCount
        repeat(2) { Weather.refresh(app); Thread.sleep(100); settle() }
        assertEquals("nothing has changed yet", before, server.requestCount)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        setPlace(35.44371, 139.63803)
        NamedPlaces.name = "Yokohama"
        Weather.refresh(app)
        until("the weather of here") { Weather.now?.city == "Yokohama" && !Weather.busy }
        assertNull(Weather.note ?: Weather.block)
        assertNull(text("The phone’s location is off"))
        assertNotNull(text("Yokohama"))
        assertTrue(Weather.now!!.here)
        // Off again: the last place stays, but from this moment on it isn't shown as where the phone is.
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        Weather.refresh(app)
        assertFalse(Weather.now!!.here)
        assertEquals("Yokohama", Weather.now!!.city)
        assertNotNull(text("The phone’s location is off"))
        server.shutdown()
    }

    @Test fun citiesAreLookedUpBeforeTheyAreChosen() {
        val server = service { answer(LocalDateTime.now()) }
        weather("Osaka", 1)
        relaunchCalm()
        assertTrue(said().contains("Osaka. "))
        tapWeather()
        fun type(city: String) {
            press("City")
            val d = ShadowAlertDialog.getLatestAlertDialog()
            (find(d.window!!.decorView) { it is EditText } as EditText).setText(city)
            d.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            settle()
        }
        type("Nowhere at all")
        until("the bad news") { ShadowToast.getTextOfLatestToast() == "There’s no place called “Nowhere at all”" }
        assertEquals("Osaka", Weather.city(app))
        type("Paris, Texas")
        until("the weather of Paris") { Weather.now?.city == "Paris" && !Weather.busy }
        assertNotNull(text("Texas, United States"))
        assertEquals("Paris, Texas", Weather.city(app))
        shot("30-forecast-city")
        // It is known now where that is, so only the weather is asked for from here on.
        val before = server.requestCount
        val was = Weather.fahrenheit(app)
        press("Degrees")
        until("the weather in other degrees") { !Weather.busy }
        assertEquals(!was, Weather.fahrenheit(app))
        assertEquals(before + 1, server.requestCount)
        server.shutdown()
    }
}
