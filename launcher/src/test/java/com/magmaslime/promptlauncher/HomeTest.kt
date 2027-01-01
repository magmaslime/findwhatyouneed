package com.magmaslime.promptlauncher

import android.Manifest
import android.app.Application
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Insets
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.location.Address
import android.location.Geocoder
import android.media.ImageReader
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.TimeZone
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowUsageStatsManager

/** Stand-in for an installed app. */
@Implements(LauncherActivityInfo::class)
class FakeInfo {
    lateinit var name: String

    @Implementation fun getComponentName() = ComponentName(if ('.' in name) name else "app.${name.lowercase()}", "app.Main")
    @Implementation fun getLabel(): CharSequence = name
    @Implementation fun getBadgedIcon(density: Int): Drawable {
        val hue = (name.hashCode() and 0xffff) % 360f
        val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        return AdaptiveIconDrawable(
            ColorDrawable(Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.8f))),
            InsetDrawable(dot, 0.36f),
        )
    }
}

/** Knows one place by name, wherever that is. */
@Implements(Geocoder::class)
class NamedPlaces {
    @Implementation
    protected fun getFromLocation(lat: Double, lon: Double, most: Int): List<Address> =
        name?.let { listOf(Address(Locale.ENGLISH).apply { locality = it; adminArea = "Kanagawa" }) }.orEmpty()

    companion object {
        var name: String? = null

        @JvmStatic
        @Implementation
        protected fun isPresent() = name != null
    }
}

/** Runs the real activity on a pretend phone with a few apps, with fingers to use it. Set SCREENSHOTS=<folder> to keep pictures of each screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h870dp-xxhdpi", shadows = [FakeInfo::class, NamedPlaces::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class HomeTest {
    protected val names = listOf("Phone", "Chat", "Browser", "Camera", "Maps", "Music", "Mail", "Notes", "Chess", "Racer", "Clock", "Photos")
    protected lateinit var controller: ActivityController<HomeActivity>
    protected lateinit var home: HomeActivity
    protected val app: Application get() = RuntimeEnvironment.getApplication()

    @Before fun start() {
        // Each test starts like a new process, with its clock at zero. What a thread of the last one still finds out is dropped.
        fun kept(name: String) = Weather::class.java.getDeclaredField(name).apply { isAccessible = true }
        for (name in listOf("saved", "report", "now", "note", "block", "astray")) kept(name).set(null, null)
        for ((name, value) in listOf("looked" to -300_001L, "failed" to -60_001L)) kept(name).setLong(null, value)
        for ((name, value) in listOf("turn" to kept("turn").getInt(null) + 1, "asking" to -1)) kept(name).setInt(null, value)
        kept("waiting").setBoolean(null, false)
        val service = shadowOf(app.getSystemService(LauncherApps::class.java))
        for (n in names) {
            val info = Shadow.newInstanceOf(LauncherActivityInfo::class.java)
            Shadow.extract<FakeInfo>(info).name = n
            service.addActivity(Process.myUserHandle(), info)
        }
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_LEVEL, 80).putExtra(BatteryManager.EXTRA_SCALE, 100),
        )
        // Most tests move things about on a page full of apps.
        store().save(crowded(), null)
        // Android's question about the place would come in between.
        Weather.asked(app)
        launch()
    }

    protected val ids = names.map { "app.${it.lowercase()}" }.sorted()

    protected fun crowded() = Layout(
        Theme(background = "#00000000", accent = "#FF3B30", iconShape = "rounded"),
        listOf(Page(4, 6, listOf(Item("calendar", 0, 0, 2, 2), Item("analog", 2, 0, 2, 2)) +
            ids.take(8).mapIndexed { i, id -> Item("app", i % 4, 2 + i / 4, 1, 1, app = id) } + Item("suggestions", 0, 5, 4, 1))),
        emptyList(), mapOf("swipeUp" to "drawer", "swipeDown" to "search", "doubleTap" to "ask"),
    )

    /** Where the weather is asked for; nobody answers there unless a test puts a [service] in its place. */
    protected var base = "http://127.0.0.1:1"

    protected fun launch() {
        // Never the real service from a test.
        Weather.places = base
        Weather.forecast = base
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        settle()
    }

    protected val zone = TimeZone.getDefault()

    @After fun stop() {
        for (i in 0 until 100) if (Weather.busy) { Thread.sleep(10); settle() }
        TimeZone.setDefault(zone)
        NamedPlaces.name = null
        controller.destroy()
    }

    protected fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))

    protected val window: View get() = home.window.decorView

    protected var backdrop: Int? = null

    /** Saves a picture to look at, if that is wanted. */
    protected fun keep(name: String, b: Bitmap) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        File(folder, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun shot(name: String) {
        if (System.getenv("SCREENSHOTS") == null) return
        val b = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(backdrop ?: if (System.getenv("PALE") == null) 0xFF3D5A66.toInt() else 0xFFC0C0C0.toInt()) // stands in for the wallpaper
        window.draw(c)
        keep(name, withShadows() ?: b)
    }

    /** Draws the way a phone does, on the graphics chip's path, which is the only one that has shadows. Null if this computer can't. */
    protected fun withShadows(): Bitmap? = try {
        val w = window.width
        val h = window.height
        val node = RenderNode("shot").apply { setPosition(0, 0, w, h) }
        val c = node.beginRecording()
        c.drawColor(backdrop ?: if (System.getenv("PALE") == null) 0xFF3D5A66.toInt() else 0xFFBFBFBF.toInt())
        c.enableZ()
        window.draw(c)
        c.disableZ()
        node.endRecording()
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 1)
        val r = HardwareRenderer()
        r.setSurface(reader.surface)
        r.setLightSourceGeometry(w / 2f, 0f, 1800f, 2400f)
        r.setLightSourceAlpha(0.039f, 0.19f)
        r.setContentRoot(node)
        r.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val image = reader.acquireNextImage()
        val plane = image.planes[0]
        val b = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, h, Bitmap.Config.ARGB_8888)
        b.copyPixelsFromBuffer(plane.buffer)
        r.destroy()
        Bitmap.createBitmap(b, 0, 0, w, h)
    } catch (e: Throwable) {
        System.getenv("SCREENSHOTS")?.let { File(it, "no-shadows.txt").writeText(e.stackTraceToString()) }
        null
    }

    protected fun touch(x1: Float, y1: Float, x2: Float = x1, y2: Float = y1, hold: Long = 0, steps: Int = 8) {
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0)
            window.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, x1, y1)
        if (hold > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold))
        if (x1 != x2 || y1 != y2) for (i in 1..steps) {
            send(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / steps, y1 + (y2 - y1) * i / steps)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        }
        send(MotionEvent.ACTION_UP, x2, y2)
        settle()
    }

    protected fun find(v: View = window, test: (View) -> Boolean): View? {
        if (v.visibility != View.VISIBLE) return null
        if (test(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), test)?.let { return it }
        return null
    }

    protected fun described(s: String) = find { it.contentDescription == s }
    protected fun text(s: String) = find { it is TextView && it.text.toString() == s }

    protected fun centre(v: View): Pair<Float, Float> {
        val p = IntArray(2)
        v.getLocationInWindow(p)
        return p[0] + v.width / 2f to p[1] + v.height / 2f
    }

    protected fun saved() = Store(app).layout()!!

    protected fun use(json: String) {
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", json))
        more("Paste a Layout")
        press("Done")
        fade()
    }

    /** Colours fade into each other only while they are drawn, which nothing does here. */
    protected fun fade() {
        window.draw(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)))
        settle()
    }

    protected fun press(name: String) {
        val v = described(name) ?: text(name)
        assertNotNull("nothing called $name", v)
        v!!.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true)
        val (x, y) = centre(v)
        touch(x, y)
        settle()
    }

    /** Holds an empty spot, which starts editing. */
    protected fun edit() {
        val v = find { it is PageView } as PageView
        val gap = (0 until v.page.rows).flatMap { y -> (0 until v.page.cols).map { x -> x to y } }.last { (x, y) -> v.page.fits(Item("app", x, y, 1, 1)) }
        val (x, y) = cell(gap.first, gap.second)
        touch(x, y, hold = 700)
        assertNotNull("holding empty space did not start editing", text("Done"))
    }

    protected fun more(entry: String) {
        edit()
        press("More")
        press(entry)
    }

    /** Puts a finger on one thing, optionally waits, then goes through [stops] and lets go. */
    protected fun drag(from: Pair<Float, Float>, vararg stops: Pair<Float, Float>, hold: Long = 0, rest: Long = 40, before: () -> Unit = {}) {
        val t = SystemClock.uptimeMillis()
        fun wait(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        fun send(a: Int, p: Pair<Float, Float>) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, p.first, p.second, 0))
        send(MotionEvent.ACTION_DOWN, from)
        wait(maxOf(hold, 150))
        var at = from
        for (s in stops) {
            for (i in 1..6) {
                send(MotionEvent.ACTION_MOVE, at.first + (s.first - at.first) * i / 6 to at.second + (s.second - at.second) * i / 6)
                wait(12)
            }
            at = s
            wait(rest)
        }
        before()
        send(MotionEvent.ACTION_UP, at)
        settle()
    }

    protected fun icon(name: String) = centre((described(name)!!.tag as View))

    protected val night = """```json
{"theme":{"background":"#FF0B1020","background2":"#FF2A1240","text":"#E8E6FF","accent":"#FF8A65","font":"light","iconShape":"circle","iconSize":1.0,"labels":true},
"pages":[{"cols":4,"rows":9,"items":[
{"type":"text","text":"Good evening","x":0,"y":0,"w":4,"h":1,"align":"left","color":"#FF8A65"},
{"type":"folder","text":"Games","apps":["app.chess","app.racer"],"x":0,"y":1,"w":1,"h":1},
{"type":"app","app":"app.music","x":1,"y":1,"w":1,"h":1},
{"type":"list","apps":["app.mail","app.notes","app.maps"],"show":"both","align":"left","x":0,"y":2,"w":2,"h":3,"bg":"#22FFFFFF"},
{"type":"app","app":"app.camera","x":2,"y":1,"w":2,"h":2},
{"type":"battery","x":2,"y":3,"w":2,"h":1},
{"type":"search","x":0,"y":5,"w":4,"h":1,"bg":"#33FFFFFF","radius":30},
{"type":"clock","format":"HH:mm","x":0,"y":6,"w":4,"h":2}]},
{"cols":2,"rows":4,"items":[{"type":"app","app":"app.photos","x":0,"y":0,"w":2,"h":2}]}],
"dock":["app.phone","app.chat","app.browser"],"gestures":{"swipeUp":"drawer","swipeDown":"ask","doubleTap":"app:app.notes"}}
```"""

    protected fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    protected fun up() = touch(window.width / 2f, window.height * 0.7f, window.width / 2f, window.height * 0.3f)

    protected fun back() {
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
    }

    protected val keys get() = home.getSystemService(InputMethodManager::class.java)
    protected val typing get() = window.findFocus() is EditText

    /** Tells the launcher that a keyboard this high came up; 0 for gone. */
    protected fun keyboard(high: Int) {
        val unit = home.resources.displayMetrics.density
        val bar = Insets.of(0, 0, 0, (24 * unit).toInt())
        root.dispatchApplyWindowInsets(
            WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), bar).setInsetsIgnoringVisibility(WindowInsets.Type.navigationBars(), bar)
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, (high * unit).toInt())).setVisible(WindowInsets.Type.ime(), high > 0)
                .build(),
        )
        settle()
    }

    protected val root get() = window.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup

    protected fun allApps(whenever: String, search: Boolean = false): Drawer {
        val d = find { it is Drawer } as Drawer?
        assertNotNull("$whenever: the drawer didn't come", d)
        assertNotNull("$whenever: the apps are missing", find(d!!) { it is Leaves })
        assertNotNull("$whenever: an app is missing", find(d.leaves) { it.contentDescription == "Racer" })
        assertEquals("$whenever: not the first page", 0, d.leaves.current)
        assertEquals("$whenever: something is still typed", "", d.query)
        assertEquals("$whenever: cursor in the search box", search, typing)
        assertEquals("$whenever: keyboard", search, shadowOf(keys).isSoftInputVisible)
        return d
    }

    /** Home, with no drawer, and no keyboard either now or when Android thinks someone was typing. */
    protected fun onlyHome(whenever: String) {
        assertNull("$whenever: the drawer is there", find { it is Drawer })
        assertFalse("$whenever: the hidden search box has the cursor", typing)
        assertFalse("$whenever: a keyboard without the drawer", shadowOf(keys).isSoftInputVisible)
        val field = everything(window).filterIsInstance<Drawer>().firstOrNull()?.field ?: return
        assertFalse("$whenever: the hidden search box can be given the cursor", field.requestFocus() || field.isFocused)
    }

    protected fun everything(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { everything(v.getChildAt(it)) } else emptyList()

    protected fun cell(x: Int, y: Int): Pair<Float, Float> {
        val v = find { it is PageView } as PageView
        val p = IntArray(2).also { v.getLocationInWindow(it) }
        return p[0] + v.width * (x + .5f) / v.page.cols to p[1] + v.height * (y + .5f) / v.page.rows
    }

    protected fun items(page: Int = 0) = saved().pages[page].items

    protected fun store() = Store(app)

    /** What Android notes down when an app comes to the front or leaves it. */
    protected fun used(id: String, what: Int, at: Long) = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        .addEvent(ShadowUsageStatsManager.EventBuilder.buildEvent().setPackage(id).setEventType(what).setTimeStamp(at).build())

    protected fun goRight() = touch(window.width * 0.8f, window.height * 0.55f, window.width * 0.2f, window.height * 0.55f)

    /** What was last known of a chosen city, or of [here], which takes Android's permission. */
    protected fun weather(city: String, code: Int, answer: String = answer(LocalDateTime.now(), code), here: Boolean = false) = app.getSharedPreferences("launcher", 0).edit().putString("city", city)
        .putBoolean("here", here).also { if (here) shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION) }
        .putString("weather", JSONObject(answer).put("city", city).put("here", here).toString()).putLong("weatherAt", System.currentTimeMillis()).commit()

    /** An answer written the way the real service writes it, from [now] on. It is wet in the [wet] hours after the one that is going on. */
    protected fun answer(now: LocalDateTime, code: Int = 2, wet: IntRange = IntRange.EMPTY, kind: Int = 61, chance: Int = 70, offset: Int = ZoneId.systemDefault().rules.getOffset(now).totalSeconds, degrees: Double = 8.4): String {
        val from = now.truncatedTo(ChronoUnit.HOURS)
        val times = (0L until 48).map { from.plusHours(it) }
        val days = (0L until 7).map { now.toLocalDate().plusDays(it) }
        fun <T> row(of: Iterable<T>) = of.joinToString(",", "[", "]")
        // Rain is told for the hour before.
        fun falls(i: Int) = i - 1 in wet
        return """{"latitude":35.7,"longitude":139.6875,"generationtime_ms":0.21,"utc_offset_seconds":$offset,"timezone":"Asia/Tokyo","timezone_abbreviation":"GMT+9","elevation":40.0,""" +
            """"current_units":{"time":"iso8601","interval":"seconds","temperature_2m":"°C","apparent_temperature":"°C","relative_humidity_2m":"%","weather_code":"wmo code","is_day":"","wind_speed_10m":"km/h"},""" +
            """"current":{"time":"$from","interval":900,"temperature_2m":$degrees,"apparent_temperature":${degrees - 3.1},"relative_humidity_2m":62,"weather_code":$code,"is_day":1,"wind_speed_10m":13.7},""" +
            """"hourly_units":{"time":"iso8601","temperature_2m":"°C","weather_code":"wmo code","is_day":"","precipitation_probability":"%"},""" +
            """"hourly":{"time":${row(times.map { "\"$it\"" })},"temperature_2m":${row(times.map { "%.1f".format(Locale.US, 6 - 4 * Math.cos((it.hour - 3) * Math.PI / 12)) })},"weather_code":${row(times.indices.map { if (falls(it)) kind else if (it % 9 < 4) 1 else 3 })},""" +
            """"is_day":${row(times.map { if (it.hour in 7..16) 1 else 0 })},"precipitation_probability":${row(times.indices.map { if (falls(it)) chance else 5 })}},""" +
            """"daily_units":{"time":"iso8601","weather_code":"wmo code","temperature_2m_max":"°C","temperature_2m_min":"°C","precipitation_probability_max":"%"},""" +
            """"daily":{"time":${row(days.map { "\"$it\"" })},"weather_code":[$code,0,2,3,61,71,95],"temperature_2m_max":[11.2,12.0,10.4,9.1,8.0,5.2,7.0],"temperature_2m_min":[2.6,3.0,2.2,1.4,-1.0,-3.6,0.4],"precipitation_probability_max":[${if (wet.isEmpty()) 5 else chance},0,10,20,80,60,null]}}"""
    }

    /** A calm first page, and the apps people write with in the dock. */
    protected fun tidy(ink: String = "auto") {
        store().save(Layout(
            Theme(background = "#00000000", iconShape = "rounded", text = ink),
            listOf(Page(4, 7, listOf(
                Item("hero", 0, 0, 4, 2), Item("music", 0, 2, 4, 1), Item("folder", 0, 4, 1, 1, text = "Talk", apps = listOf("app.mail", "app.chat", "app.notes")),
                Item("app", 1, 4, 1, 1, app = "app.maps"), Item("photo", 2, 3, 2, 2),
            ))),
            listOf("app.phone", "app.chat", "app.browser", "app.camera"), mapOf("swipeUp" to "drawer"),
        ), null)
        controller.destroy()
        launch()
    }

    protected fun relaunchCalm() {
        store().save(Preset.build(ids.associateWith { it }, "app.phone", emptyList(), emptyList()), null)
        controller.destroy()
        launch()
    }

    /** Answers like the weather service, and like the one that knows where cities are. */
    protected fun service(answer: () -> String): MockWebServer {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val name = r.requestUrl!!.queryParameter("name")
                val body = when {
                    r.path!!.startsWith("/v1/forecast") -> answer()
                    name == "Paris, Texas" -> """{"results":[{"id":4717560,"name":"Paris","latitude":33.66094,"longitude":-95.55551,"country_code":"US","country":"United States","admin1":"Texas"}],"generationtime_ms":0.6}"""
                    name in listOf("Tokyo", "Osaka") -> """{"results":[{"id":1,"name":"$name","latitude":34.69374,"longitude":135.50218,"country_code":"JP","country":"Japan","admin1":"$name"}],"generationtime_ms":0.6}"""
                    name == "Hachinohe" -> """{"results":[{"id":2130658,"name":"Hachinohe","latitude":40.5,"longitude":141.5,"country_code":"JP","country":"Japan","admin1":"Aomori"}],"generationtime_ms":0.6}"""
                    // Without a match there is no list at all.
                    else -> """{"generationtime_ms":0.3}"""
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
        base = server.url("").toString().trimEnd('/')
        Weather.places = base
        Weather.forecast = base
        return server
    }

    /** Lets threads that ask something finish. */
    protected fun until(what: String, done: () -> Boolean) {
        for (i in 0 until 200) {
            if (done()) return
            Thread.sleep(20)
            settle()
        }
        Assert.fail("never happened: $what")
    }

    protected fun day(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 29, hour, minute)
    protected fun ms(t: LocalDateTime, offset: Int = 32400) = t.toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) * 1000

    protected fun line() = find { it is WeatherLine } as WeatherLine

    /** What it says, which needs drawing. */
    protected fun said(v: View = line()): String {
        v.draw(Canvas(Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)))
        return v.contentDescription.toString()
    }

    protected fun tapWeather() {
        said() // which is also how it knows how far its words reach
        val p = IntArray(2)
        line().getLocationInWindow(p)
        touch(p[0] + 200f, p[1] + line().height * 0.4f)
    }

    protected fun prefs() = app.getSharedPreferences("launcher", 0)
}
