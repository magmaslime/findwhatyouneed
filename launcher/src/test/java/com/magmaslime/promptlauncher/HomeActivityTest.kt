package com.magmaslime.promptlauncher

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.Application
import android.app.WallpaperManager
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Insets
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.ImageReader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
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
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowToast
import org.xmlpull.v1.XmlPullParserFactory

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

/** Runs the real activity. Set SCREENSHOTS=<folder> to keep pictures of each screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h870dp-xxhdpi", shadows = [FakeInfo::class, NamedPlaces::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeActivityTest {
    private val names = listOf("Phone", "Chat", "Browser", "Camera", "Maps", "Music", "Mail", "Notes", "Chess", "Racer", "Clock", "Photos")
    private lateinit var controller: ActivityController<HomeActivity>
    private lateinit var home: HomeActivity
    private val app: Application get() = RuntimeEnvironment.getApplication()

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

    private val ids = names.map { "app.${it.lowercase()}" }.sorted()

    private fun crowded() = Layout(
        Theme(background = "#00000000", accent = "#FF3B30", iconShape = "rounded"),
        listOf(Page(4, 6, listOf(Item("calendar", 0, 0, 2, 2), Item("analog", 2, 0, 2, 2)) +
            ids.take(8).mapIndexed { i, id -> Item("app", i % 4, 2 + i / 4, 1, 1, app = id) } + Item("suggestions", 0, 5, 4, 1))),
        emptyList(), mapOf("swipeUp" to "drawer", "swipeDown" to "search", "doubleTap" to "ask"),
    )

    /** Where the weather is asked for; nobody answers there unless a test puts a [service] in its place. */
    private var base = "http://127.0.0.1:1"

    private fun launch() {
        // Never the real service from a test.
        Weather.places = base
        Weather.forecast = base
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        settle()
    }

    private val zone = TimeZone.getDefault()

    @After fun stop() {
        for (i in 0 until 100) if (Weather.busy) { Thread.sleep(10); settle() }
        TimeZone.setDefault(zone)
        NamedPlaces.name = null
        controller.destroy()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))

    private val window: View get() = home.window.decorView

    private var backdrop: Int? = null

    private fun shot(name: String) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        val b = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(backdrop ?: if (System.getenv("PALE") == null) 0xFF3D5A66.toInt() else 0xFFC0C0C0.toInt()) // stands in for the wallpaper
        window.draw(c)
        (withShadows() ?: b).let { p -> File(folder, "$name.png").outputStream().use { p.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /** Draws the way a phone does, on the graphics chip's path, which is the only one that has shadows. Null if this computer can't. */
    private fun withShadows(): Bitmap? = try {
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

    private fun touch(x1: Float, y1: Float, x2: Float = x1, y2: Float = y1, hold: Long = 0) {
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0)
            window.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, x1, y1)
        if (hold > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(hold))
        if (x1 != x2 || y1 != y2) for (i in 1..8) {
            send(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / 8, y1 + (y2 - y1) * i / 8)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
        }
        send(MotionEvent.ACTION_UP, x2, y2)
        settle()
    }

    private fun find(v: View = window, test: (View) -> Boolean): View? {
        if (v.visibility != View.VISIBLE) return null
        if (test(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), test)?.let { return it }
        return null
    }

    private fun described(s: String) = find { it.contentDescription == s }
    private fun text(s: String) = find { it is TextView && it.text.toString() == s }
    private fun centre(v: View): Pair<Float, Float> {
        val p = IntArray(2)
        v.getLocationInWindow(p)
        return p[0] + v.width / 2f to p[1] + v.height / 2f
    }

    private fun saved() = Store(app).layout()!!

    private fun use(json: String) {
        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", json))
        more("Paste a Layout")
        press("Done")
        // Colours fade into each other only while they are drawn, which nothing does here.
        window.draw(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)))
        settle()
    }

    private fun press(name: String) {
        val v = described(name) ?: text(name)
        assertNotNull("nothing called $name", v)
        v!!.requestRectangleOnScreen(Rect(0, 0, v.width, v.height), true)
        val (x, y) = centre(v)
        touch(x, y)
        settle()
    }

    /** Holds an empty spot, which starts editing. */
    private fun edit() {
        val v = find { it is PageView } as PageView
        val gap = (0 until v.page.rows).flatMap { y -> (0 until v.page.cols).map { x -> x to y } }.last { (x, y) -> v.page.fits(Item("app", x, y, 1, 1)) }
        val (x, y) = cell(gap.first, gap.second)
        touch(x, y, hold = 700)
        assertNotNull("holding empty space did not start editing", text("Done"))
    }

    private fun more(entry: String) {
        edit()
        press("More")
        press(entry)
    }

    /** Puts a finger on one thing, optionally waits, then goes through [stops] and lets go. */
    private fun drag(from: Pair<Float, Float>, vararg stops: Pair<Float, Float>, hold: Long = 0, rest: Long = 40, before: () -> Unit = {}) {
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

    private fun icon(name: String) = centre((described(name)!!.tag as View))

    private val night = """```json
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

    @Test fun firstScreen() {
        shot("1-first")
        assertNotNull(described("Chess"))
        for (shape in Layout.SHAPES) {
            val apps = Apps(app).apply { reload() }
            val icon = apps.icon(apps["app.chess"]!!, shape)
            assertTrue("$shape icon is blank", Color.alpha(icon.getPixel(icon.width / 2, icon.height / 4)) == 255)
        }
        val (x, y) = centre(described("Chess")!!)
        touch(x, y) // opening an app must not crash or change anything
        assertNull(ShadowAlertDialog.getLatestAlertDialog())
    }

    @Test fun drawerSearch() {
        val x = window.width / 2f
        touch(x, window.height * 0.7f, x, window.height * 0.3f)
        val field = find { it is EditText } as EditText?
        assertNotNull("swipe up opened no drawer", field)
        shot("2-drawer")
        field!!.setText("ch")
        settle()
        assertEquals("ch", field.text.toString())
        shot("2-search")
        // Back leaves the search first, then the drawer.
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        assertEquals("", (find { it is EditText } as EditText).text.toString())
        assertNotNull(find { it is Leaves })
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        assertNull(find { it is EditText })
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun up() = touch(window.width / 2f, window.height * 0.7f, window.width / 2f, window.height * 0.3f)
    private fun down() = touch(window.width / 2f, window.height * 0.3f, window.width / 2f, window.height * 0.7f)
    private fun back() {
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
    }
    /** To another app and back home. */
    private fun away() {
        controller.pause().stop()
        settle()
        controller.restart().resume()
        settle()
    }
    private fun homeButton() {
        controller.newIntent(Intent(Intent.ACTION_MAIN))
        settle()
    }

    private val keys get() = home.getSystemService(InputMethodManager::class.java)
    private val typing get() = window.findFocus() is EditText

    /** Tells the launcher that a keyboard this high came up; 0 for gone. */
    private fun keyboard(high: Int) {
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
    private val root get() = window.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup

    private fun allApps(whenever: String, search: Boolean = false): Drawer {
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
    private fun onlyHome(whenever: String) {
        assertNull("$whenever: the drawer is there", find { it is Drawer })
        assertFalse("$whenever: the hidden search box has the cursor", typing)
        assertFalse("$whenever: a keyboard without the drawer", shadowOf(keys).isSoftInputVisible)
        val field = everything(window).filterIsInstance<Drawer>().firstOrNull()?.field ?: return
        assertFalse("$whenever: the hidden search box can be given the cursor", field.requestFocus() || field.isFocused)
    }
    private fun everything(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { everything(v.getChildAt(it)) } else emptyList()

    /** So that there is something to suggest. */
    private fun useSomeApps() {
        for (n in listOf("mail", "maps", "music", "racer", "clock")) store().opened("app.$n")
        away()
        Thread.sleep(300) // ranking happens on its own thread
        settle()
    }

    @Test fun theDrawerAlwaysComesWithAllApps() {
        useSomeApps()
        up()
        allApps("first time")
        back()
        onlyHome("back")
        homeButton()
        onlyHome("home button")
        up()
        allApps("after the home button")
        homeButton()
        onlyHome("home button in the drawer")
        away()
        onlyHome("back from another app")
        up()
        allApps("after another app")
        homeButton()

        down()
        val d = allApps("to search", search = true)
        assertNotNull(text("Suggestions"))
        d.field.setText("ch")
        settle()
        assertNull("results and pages at once", find { it is Leaves })
        homeButton()
        onlyHome("home button while searching")
        up()
        allApps("after a search")
        homeButton()

        // An app opened from the search, then home again.
        down()
        d.field.setText("ch")
        settle()
        press("Chess")
        assertFalse("home was left with the keyboard up", shadowOf(keys).isSoftInputVisible)
        away()
        onlyHome("after an app was found")
        down()
        allApps("next search", search = true)
    }

    @Test fun theKeyboardNeverComesAlone() {
        // Shut again before the keyboard was even asked for.
        home.drawer(search = true)
        homeButton()
        onlyHome("shut at once")
        // Up on its own, whatever the reason.
        controller.windowFocusChanged(true)
        keys.showSoftInput(window, 0)
        keyboard(300)
        onlyHome("keyboard out of nowhere")
        keyboard(0)
        // In a dialog there is a box to type in, even if it isn't here.
        controller.windowFocusChanged(false)
        keys.showSoftInput(window, 0)
        keyboard(300)
        assertTrue("took a dialog's keyboard away", shadowOf(keys).isSoftInputVisible)
        val softInput = home.packageManager.getActivityInfo(home.componentName, 0).softInputMode
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN, softInput and WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE)
    }

    @Test fun theKeyboardSlidesOverTheApps() {
        useSomeApps()
        fun top(name: String) = IntArray(2).also { v -> find((find { it is Leaves })!!) { it.contentDescription == name }!!.getLocationInWindow(v) }[1]
        keyboard(0)
        up()
        val before = listOf("Browser", "Racer").map { top(it) }
        assertNotNull(find { it is Scrubber })
        homeButton()
        down()
        // A floating keyboard covers nothing, and yet the cursor is in the box.
        assertEquals("icons moved when the cursor came", before, listOf("Browser", "Racer").map { top(it) })
        keyboard(300)
        shot("2-suggestions")
        val d = allApps("keyboard up", search = true)
        val edge = window.height - (300 * home.resources.displayMetrics.density).toInt()
        assertTrue("the box is behind the keyboard", centre(d.field).second + d.field.height / 2 <= edge)
        assertEquals("icons moved when the keyboard came", before, listOf("Browser", "Racer").map { top(it) })
        assertNotNull(text("Suggestions"))
        // Put away with its own button: back to all apps, letters and kinds.
        shadowOf(keys).let { keys.hideSoftInputFromWindow(window.windowToken, 0) }
        keyboard(0)
        allApps("keyboard put away")
        assertNull(text("Suggestions"))
        assertNotNull(find { it is Scrubber })
        assertNotNull(text("All"))
    }

    /** Between the finger going down and the first thing the launcher hears, a busy phone can lose most of a swipe. */
    @Test fun aSwipeCountsFromWhereItBegan() {
        fun late(y1: Float, y2: Float) {
            val t = SystemClock.uptimeMillis()
            fun send(a: Int, y: Float) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, window.width / 2f, window.height * y, 0))
            send(MotionEvent.ACTION_DOWN, y1)
            pass(300)
            for (y in listOf(y2 - 0.02f, y2 - 0.01f, y2)) {
                send(MotionEvent.ACTION_MOVE, y)
                pass(60)
            }
            send(MotionEvent.ACTION_UP, y2)
            settle()
        }
        late(0.7f, 0.45f)
        allApps("late swipe")
        back()
        // A finger that turns back means no.
        val t = SystemClock.uptimeMillis()
        fun send(a: Int, y: Float) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, window.width / 2f, window.height * y, 0))
        send(MotionEvent.ACTION_DOWN, 0.7f)
        for (y in listOf(0.65f, 0.6f, 0.55f, 0.5f, 0.55f, 0.6f, 0.65f, 0.7f)) {
            send(MotionEvent.ACTION_MOVE, y)
            pass(16)
        }
        send(MotionEvent.ACTION_UP, 0.7f)
        settle()
        onlyHome("turned back")
    }

    /**
     * Of a quick flick, a busy phone may pass on two or three points. With more than 40 ms between them Android says that the
     * finger stood still. The stand-in for its speed meter says so when it is all over within 10 ms, which does as well.
     */
    @Test fun aShortFlickIsEnough() {
        for (between in listOf(true, false)) {
            fun flick(dx: Float, dy: Float) {
                val t = SystemClock.uptimeMillis()
                fun send(a: Int, way: Float) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, window.width * (0.5f + dx * way), window.height * (0.5f + dy * way), 0))
                send(MotionEvent.ACTION_DOWN, 0f)
                pass(3)
                if (between) send(MotionEvent.ACTION_MOVE, 0.6f)
                pass(3)
                send(MotionEvent.ACTION_UP, 1f)
                settle()
                pass(800)
            }
            val how = if (between) "with a point between" else "with only start and end"
            flick(0f, -0.08f)
            val d = allApps("flicked up $how")
            flick(-0.2f, 0f)
            assertEquals("next page $how", 1, d.leaves.current)
            flick(0.2f, 0f)
            assertEquals("page back $how", 0, d.leaves.current)
            flick(0f, 0.13f)
            onlyHome("flicked down $how")
        }
    }

    /** Going back from the edge, or to another app along the bottom, is a swipe like any other until Android takes the finger for itself. */
    @Test fun aSwipeThatAndroidTakesTurnsNoPage() {
        fun taken() {
            val t = SystemClock.uptimeMillis()
            fun send(a: Int, x: Float) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, window.width * x, window.height / 2f, 0))
            send(MotionEvent.ACTION_DOWN, 0.9f)
            for (x in listOf(0.75f, 0.6f, 0.45f, 0.3f)) {
                pass(8)
                send(MotionEvent.ACTION_MOVE, x)
            }
            send(MotionEvent.ACTION_CANCEL, 0.3f)
            settle()
        }
        use(night)
        taken()
        assertNotNull(described("Games"))
        assertNull("the home screen turned a page", described("Photos"))
        up()
        val d = allApps("opened")
        taken()
        assertEquals("the drawer turned a page", 0, d.leaves.current)
    }

    @Test fun swipesInTheDrawerNeverSearch() {
        up()
        // Impatience, not a wish to go on.
        up()
        allApps("swiped twice")
        pass(200)
        up()
        val d = find { it is Drawer } as Drawer
        assertEquals("up goes on to the next page", 1, d.leaves.current)
        assertFalse(typing || shadowOf(keys).isSoftInputVisible)
        down()
        allApps("and down back again")
        down()
        onlyHome("then down shuts it")

        down()
        down()
        allApps("swiped down twice", search = true)
        pass(200)
        down()
        allApps("the keyboard goes first")
        down()
        onlyHome("then the drawer")

        down()
        pass(200)
        up()
        allApps("up takes the keyboard away too")
        centre(d.field).let { (x, y) -> touch(x, y) }
        assertTrue(typing)
        back()
        allApps("so does back")
        d.field.requestFocus()
        d.field.setText("ch")
        settle()
        back()
        assertEquals("ch" to false, d.query to typing)
        back()
        allApps("then what was typed goes")
        back()
        onlyHome("then the drawer goes")
    }

    @Test fun anAppUpdateDoesNotShutTheDrawer() {
        val service = shadowOf(app.getSystemService(LauncherApps::class.java))
        fun install(n: String) {
            service.addActivity(Process.myUserHandle(), Shadow.newInstanceOf(LauncherActivityInfo::class.java).also { Shadow.extract<FakeInfo>(it).name = n })
            service.notifyPackageAdded("app.${n.lowercase()}")
            pass(1200)
        }
        up()
        val y = window.height * 0.4f
        touch(window.width * 0.9f, y, window.width * 0.2f, y)
        install("Abacus")
        val d = find { it is Drawer } as Drawer?
        assertNotNull("an update shut the drawer", d)
        assertEquals("an update turned the page", 1, d!!.leaves.current)
        touch(window.width * 0.1f, y, window.width * 0.8f, y)
        assertNotNull(find(d.leaves) { it.contentDescription == "Abacus" })
        d.field.requestFocus()
        d.field.setText("che")
        settle()
        install("Cheese")
        assertEquals("che", d.query)
        assertNotNull(find(d) { it.contentDescription == "Cheese" })
        assertTrue(typing)
        homeButton()
        install("Dice")
        up()
        assertNotNull(find((find { it is Drawer } as Drawer).leaves) { it.contentDescription == "Dice" })
    }

    @Test fun theDrawerIsReadyBeforeTheFirstSwipe() {
        repeat(100) { if (root.getChildAt(1) !is Drawer) { Thread.sleep(20); pass(200) } }
        val d = root.getChildAt(1)
        assertTrue("not built while idle", d is Drawer)
        up()
        assertTrue(allApps("ready") === d)
    }

    @Test fun pasteSwipeUndoAndRestart() {
        val before = saved()
        use(night)
        shot("3-night")
        assertNotNull(text("80%"))
        assertEquals(2, saved().pages.size)
        assertNotNull(described("Games"))

        touch(window.width * 0.8f, window.height / 2f, window.width * 0.2f, window.height / 2f)
        assertNotNull("swipe did not turn the page", described("Photos"))
        shot("4-page2")

        controller.destroy()
        launch()
        assertNotNull("layout lost after restart", described("Games"))

        edit()
        press("Undo")
        assertEquals(before, saved())
    }

    private fun cell(x: Int, y: Int): Pair<Float, Float> {
        val v = find { it is PageView } as PageView
        val p = IntArray(2).also { v.getLocationInWindow(it) }
        return p[0] + v.width * (x + .5f) / v.page.cols to p[1] + v.height * (y + .5f) / v.page.rows
    }

    private fun items(page: Int = 0) = saved().pages[page].items

    @Test fun moveWhileEditing() {
        edit()
        shot("5-edit")
        drag(icon("Chess"), cell(3, 5)) { shot("5-edit-drag") }
        val now = items().first { it.app == "app.chess" }
        assertEquals(3 to 5, now.x to now.y)
        press("Undo")
        assertEquals(3 to 2, items().first { it.app == "app.chess" }.let { it.x to it.y })
        press("Done")
        assertNull(text("Done"))
    }

    @Test fun holdShowsMenuAndMovingOnPicksUp() {
        val (x, y) = icon("Chess")
        touch(x, y, hold = 700)
        shot("5-menu")
        assertNotNull(described("Remove from Home Screen"))
        assertNull("menu should not start editing", text("Done"))
        touch(window.width * 0.1f, window.height * 0.9f) // outside closes it
        assertNull(described("Remove from Home Screen"))

        drag(icon("Chess"), cell(0, 5), hold = 700)
        assertEquals(0 to 5, items().first { it.app == "app.chess" }.let { it.x to it.y })
        assertNull(described("Remove from Home Screen"))
        assertNotNull(text("Done"))
    }

    @Test fun droppingOnAnAppMakesAFolder() {
        edit()
        val chess = icon("Chess")
        drag(chess, icon("Camera")) { shot("5-onto") }
        val folder = items().single { it.type == "folder" }
        assertEquals(listOf("app.camera", "app.chess"), folder.apps)

        // Another one in, then rename it.
        drag(icon("Mail"), icon(folder.text!!))
        assertEquals(3, items().single { it.type == "folder" }.apps.size)
        press(folder.text!!)
        val name = find { it is EditText } as EditText
        name.setText("Stuff")
        shot("5-folder")

        // Out again.
        val inside = find { it is FolderGrid }!!
        val mail = find(inside) { it.contentDescription == "Mail" }!!
        drag(centre(mail.tag as View), window.width / 2f to window.height * 0.12f, cell(0, 5), hold = 700, rest = 700)
        val after = items().single { it.type == "folder" }
        assertEquals("Stuff", after.text)
        assertEquals(listOf("app.camera", "app.chess"), after.apps)
        assertEquals(0 to 5, items().first { it.app == "app.mail" }.let { it.x to it.y })
    }

    @Test fun foldersCanBeEditedFromInside() {
        val all = names.map { "app.${it.lowercase()}" }
        store().save(Layout(Theme(iconShape = "rounded"), listOf(Page(4, 6, listOf(Item("folder", 0, 0, 1, 1, text = "Big", apps = all.drop(1)), Item("app", 1, 0, 1, 1, app = all[0])))), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        fun inside() = items().single { it.type == "folder" }.apps
        fun grid() = find { it is FolderGrid } as FolderGrid
        fun app(name: String) = centre(find(grid()) { it.contentDescription == name }!!.tag as View)
        press("Big")

        // Held between apps, the folder starts to wiggle and stays open.
        val o = IntArray(2).also { grid().getLocationInWindow(it) }
        touch(o[0] + grid().width * 0.9f, o[1] + grid().height * 0.9f, hold = 700)
        settle()
        shot("13-folder-edit")
        assertNotNull(described("Finish folder"))

        // Dragging reorders.
        val (x, y) = app("Chat")
        drag(x to y, app("Maps"), hold = 700, rest = 300) { shot("13-folder-drag") }
        assertEquals(listOf("app.browser", "app.camera", "app.maps", "app.chat"), inside().take(4))
        assertEquals(11, inside().size)

        // The minus takes an app out; the plus puts one in.
        val f = find(grid()) { it.contentDescription == "Camera" }!!.parent as FrameLayout
        val (bx, by) = f.badgeCentre()!!
        touch(bx, by)
        assertTrue("app.camera" !in inside())
        press("Undo in folder")
        assertTrue("app.camera" in inside())
        press("Add to folder")
        val list = find { it is TickList } as TickList
        list.setSelection(list.count - 1)
        settle()
        press("Phone, off")
        press("Save")
        assertEquals("app.phone", inside().last())
        assertTrue(items().none { it.app == "app.phone" })
        press("Finish folder")
        assertNull(described("Finish folder"))
        assertNotNull("the folder should stay open", find { it is FolderGrid })
        assertEquals(setOf("app.phone") + all, inside().toSet())

        // From an app's menu too.
        val (cx, cy) = app("Chess")
        touch(cx, cy, hold = 700)
        press("Edit Folder")
        assertNotNull(described("Finish folder"))
    }

    @Test fun anEmptiedFolderClosesAndLeavesTheNextOneAlone() {
        val folders = listOf(Item("folder", 0, 0, 1, 1, text = "One", apps = listOf("app.chess")), Item("folder", 1, 0, 1, 1, text = "Two", apps = listOf("app.mail", "app.maps")))
        store().save(Layout(Theme(iconShape = "rounded"), listOf(Page(4, 6, folders)), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        keyboard(0)
        press("One")
        assertEquals("an open folder reaches under the bar at the bottom", (24 * root.unit).toInt(), find { it is OpenFolder }!!.paddingBottom)
        val grid = find { it is FolderGrid } as FolderGrid
        val o = grid.inWindow()
        touch(o.left + o.width() * 0.9f, o.top + o.height() * 0.9f, hold = 700)
        settle()
        val (x, y) = (find(grid) { it.contentDescription == "Chess" }!!.parent as FrameLayout).badgeCentre()!!
        touch(x, y)
        settle()
        assertNull("nothing is left to show", find { it is FolderGrid })
        assertEquals(folders.drop(1), items())
        press("Undo")
        assertEquals(folders, items())
    }

    @Test fun newWidgetsStacksAndBigFolders() {
        val all = names.map { "app.${it.lowercase()}" }
        val start = Layout(
            Theme(iconShape = "rounded", labels = false),
            listOf(Page(4, 6, listOf(Item("stack", 0, 0, 2, 2, cards = listOf("weather", "calendar")), Item("rings", 2, 0, 2, 2), Item("folder", 0, 2, 1, 1, text = "Big", apps = all), Item("countdown", 2, 2, 2, 2), Item("breathe", 2, 4, 2, 2))), Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2)))),
            emptyList(), mapOf("swipeUp" to "drawer"),
        )
        store().save(start, null)
        controller.destroy()
        launch()
        val stack = find { it is StackView } as StackView
        val (x, y) = centre(stack)
        touch(x, y + 60, x, y - 160)
        assertEquals(1, stack.current)
        assertNull("the drawer stays shut", described("Suggestions")?.takeIf { it.isShown && find { v -> v is EditText } != null })
        touch(x, y - 60, x, y + 160)
        assertEquals(0, stack.current)

        val (fx, fy) = icon("Big")
        touch(fx, fy, hold = 700)
        press("Big Folder")
        assertEquals(2, items().single { it.type == "folder" }.w)
        shot("14-stack")
        press("Camera")
        assertEquals("app.camera", store().opens().last().app)

        touch(window.width * 0.9f, fy, window.width * 0.1f, fy)
        shot("14-today")
        press("Calendar")
        assertNotNull(shadowOf(home).lastRequestedPermission)
    }

    @Test fun wallpaperFitsTheGap() {
        relaunchCalm()
        store().save(saved().let { l -> l.copy(theme = l.theme.copy(text = "#1C1C1E"), pages = l.pages.map { p -> p.copy(items = p.items.filter { it.type != "suggestions" }) }) }, null)
        controller.destroy()
        launch()
        // Whatever the picture's size and wherever the cats are in it.
        val b = Bitmap.createBitmap(900, 2400, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFFBFBFBF.toInt())
        val black = Paint().apply { color = Color.BLACK }
        for ((x, y) in listOf(180f to 1250f, 700f to 1200f, 440f to 1600f, 150f to 1950f, 740f to 2050f)) {
            c.drawCircle(x, y, 90f, black)
            c.drawRect(x - 70, y, x + 70, y + 220, black)
        }
        val real = System.getenv("LAYOUT")?.let { File(it, "wall.png") }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        for ((name, picture) in listOfNotNull("made" to b, real?.let { "real" to it })) {
            ShadowToast.reset()
            val dialog = home.paper.fit(picture)
            settle()
            val gap = home.paper.gap()
            val decor = dialog.window!!.decorView
            System.getenv("SCREENSHOTS")?.let { f ->
                val s = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
                decor.draw(Canvas(s))
                File(f, "16-fit-$name.png").outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val out = dialog.view.result()
            val box = Fit.find(out).box!!
            assertEquals(0xFFBFBFBF.toInt(), out.getPixel(3, 3))
            assertTrue("$box in $gap", box.top >= gap.top - 12 && box.bottom <= gap.bottom + 12 && box.left >= gap.left - 12 && box.right <= gap.right + 12)
            assertTrue("fills it one way", box.width() > gap.width() * 0.93 || box.height() > gap.height() * 0.93)
            val button = find(decor) { it is TextView && it.text == "Set Wallpaper" }!!
            button.performClick()
            repeat(100) { if (ShadowToast.getTextOfLatestToast() == null) { Thread.sleep(50); settle() } }
            assertEquals("Wallpaper set", ShadowToast.getTextOfLatestToast())
            val file = WallpaperManager.getInstance(app).getWallpaperFile(WallpaperManager.FLAG_SYSTEM)!!
            val set = BitmapFactory.decodeFileDescriptor(file.fileDescriptor)
            assertEquals(window.width to window.height, set.width to set.height)
        }
        // No plain background: covers the screen instead.
        val busy = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        for (x in 0 until 300) for (y in 0 until 300) busy.setPixel(x, y, Color.rgb(x * 255 / 300, y * 255 / 300, (x * y) % 255))
        assertNull(Fit.find(busy).box)
        home.paper.fit(busy).dismiss()
    }

    @Test fun focusHasItsOwnScreen() {
        relaunchCalm()
        val everyday = saved()
        more("Focus")
        press("Night")
        settle()
        assertEquals("night", store().mode)
        assertTrue(saved().theme.grayscale)
        assertNotNull(described("Focus: Night"))
        shot("17-night")
        // Changes stay with the screen they were made on, and so does undo.
        val changed = saved().let { it.copy(gestures = it.gestures + ("doubleTap" to "lock")) }
        store().save(changed, saved())
        press("Focus: Night")
        shot("17-focus")
        press("Everyday")
        settle()
        assertEquals(everyday, saved())
        assertEquals(changed, store().layoutOf("night"))
        controller.destroy()

        // All day, every day: the clock brings it on, a choice by hand holds, and turning it off ends it.
        store().plans = store().plans + ("night" to Focus.Plan(true, 0, 0, (1..7).toSet()))
        launch()
        assertEquals("night", store().mode)
        assertEquals(changed, saved())
        press("Focus: Night")
        press("Everyday")
        controller.destroy()
        launch()
        assertEquals("", store().mode)
        store().plans = store().plans + ("night" to Focus.Plan(false, 0, 0, (1..7).toSet()))
        store().switchTo("night") { error("already there") }
        controller.destroy()
        launch()
        assertEquals("", store().mode)
        assertEquals(everyday, saved())
    }

    @Test fun backupComesBack() {
        val widget = Item("widget", 0, 0, 1, 1, widget = 7)
        val mine = saved().let { l -> l.copy(pages = l.pages + Page(4, 6, listOf(widget, Item("text", 0, 1, 4, 1, text = "日本 “hi”")))) }
        store().save(mine, null)
        store().hidden = setOf("app.chess")
        store().apiKeyForTest("sk-secret")
        controller.destroy()
        launch()
        val file = File.createTempFile("backup", ".json")
        val uri = Uri.fromFile(file)
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { file.outputStream() }
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
        fun answer(row: String) {
            more("Settings")
            tap(row)
            val asked = shadowOf(home).nextStartedActivityForResult
            shadowOf(home).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri))
            repeat(20) { Thread.sleep(20); settle() }
        }
        answer("Back up")
        assertTrue(file.length() > 100)
        assertTrue("secret" !in file.readText())

        controller.destroy()
        app.getSharedPreferences("launcher", 0).edit().clear().commit()
        store().save(crowded().copy(dock = listOf("app.maps")), null)
        launch()
        answer("Restore a backup")
        val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        // A widget number from before can't be trusted.
        assertTrue(shadowOf(dialog).message.toString().contains("1 apps or widgets"))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(mine.copy(pages = mine.pages.map { p -> p.copy(items = p.items - widget) }), saved())
        assertEquals(setOf("app.chess"), store().hidden)
        // Undo goes back to before.
        assertEquals(listOf("app.maps"), store().undo()!!.dock)

        file.writeText("{\"hello\":1}")
        assertNull(Backup.read(file.readText(), emptySet()) { null })
    }

    private fun Store.apiKeyForTest(k: String) = app.getSharedPreferences("launcher", 0).edit().putString("key", k).commit()

    /** Presses a row that may be scrolled out of sight. */
    private fun tap(row: String) {
        described(row)!!.performClick()
        settle()
    }

    @Test fun smoothnessCheckMeasures() {
        relaunchCalm()
        more("Settings")
        // The meter asks for every frame, so frames must take time here as they do on a phone.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        tap("Smoothness check")
        val meter = find { it is Meter } as Meter
        fun run(ms: Int, step: Long) = repeat(ms / step.toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step)) }
        run(8000, 16)
        // Frames came every 16 ms, and it has to say so.
        assertTrue("${meter.report?.fps}", meter.report!!.fps in 58..64)
        assertEquals("Smooth", meter.report!!.verdict)
        assertNotNull(text(meter.report!!.verdict))
        shot("18-smooth")
        press("Close")
        assertNull(find { it is Meter })
    }

    /** Answers like the phone's calendar storage. */
    class FakeCalendar : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, what: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
            val c = MatrixCursor(what)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now()
            fun add(title: String, place: String?, day: Long, from: Int, to: Int, colour: Int) {
                fun ms(h: Int) = today.plusDays(day).atTime(h, 30).atZone(zone).toInstant().toEpochMilli()
                c.addRow(arrayOf(title, place, ms(from), ms(to), 0, colour))
            }
            val utc = today.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            add("Design review with everybody", "Shibuya", 0, 22, 23, 0x0A84FF)
            add("Dentist", null, 1, 10, 11, 0x30D158)
            add("Gym", "Ebisu", 1, 18, 19, 0xFF9F0A)
            c.addRow(arrayOf("Christmas", null, utc, utc + 86_400_000, 1, 0xFF453A))
            return c
        }
        override fun getType(u: Uri) = null
        override fun insert(u: Uri, v: ContentValues?) = null
        override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    private fun calendarScreens(name: String) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        ShadowContentResolver.registerProviderInternal("com.android.calendar", FakeCalendar())
        weather("Tokyo", 1)
        val first = Layout(Theme(iconShape = "rounded", labels = false, text = "#FFFFFF"), listOf(Page(4, 6, listOf(Item("weather", 0, 0, 2, 2), Item("calendar", 2, 0, 2, 2), Item("calendar", 0, 2, 4, 4))), Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2), Item("screentime", 0, 2, 2, 2), Item("countdown", 2, 2, 2, 2), Item("controls", 0, 4, 4, 1)))), listOf("app.phone"), emptyMap())
        store().save(first, null)
        controller.destroy()
        launch()
        fun draw() = window.draw(Canvas(Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)))
        // Cards ask for events when they are drawn.
        repeat(50) { if (Agenda.events.isEmpty()) { draw(); Thread.sleep(20); settle() } }
        draw()
        assertEquals(4, Agenda.events.size)
        assertTrue(described("Calendar")!!.let { v -> find(v) { it is CalendarTile }!!.contentDescription.contains("Design review") })
        shot("$name-sizes")
        goRight()
        settle()
        shot("$name-today")
    }

    @Test fun calendarShowsEvents() = calendarScreens("15-day")

    @Test @Config(qualifiers = "+night") fun calendarAtNight() = calendarScreens("15-night")

    private fun goLeft() = touch(window.width * 0.1f, window.height * 0.5f, window.width * 0.9f, window.height * 0.5f)

    @Test fun drawerHasKindsAndSums() {
        touch(window.width / 2f, window.height * 0.7f, window.width / 2f, window.height * 0.2f)
        press("Games")
        shot("14-games")
        val field = find { it is EditText } as EditText
        field.setText("12*12")
        settle()
        shot("14-sum")
        val (x, y) = centre(text("144")!!)
        touch(x, y)
        assertEquals("144", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
    }

    @Test fun drawerSwipesSidewaysAndTheBoxIsLow() {
        val y = window.height * 0.4f
        val w = window.width.toFloat()
        touch(w / 2, window.height * 0.7f, w / 2, window.height * 0.3f)
        val d = find { it is Drawer } as Drawer
        assertTrue(centre(d.field).second > window.height * 0.85f)
        assertEquals("home is still drawn behind the drawer", View.INVISIBLE, (d.parent as ViewGroup).getChildAt(0).visibility)
        assertEquals(0, d.leaves.current)
        touch(w * 0.9f, y, w * 0.2f, y)
        assertEquals(1, d.leaves.current)
        shot("14-second")
        touch(w * 0.9f, y, w * 0.2f, y)
        assertEquals(2, d.leaves.current)
        touch(w * 0.1f, y, w * 0.8f, y)
        assertEquals(1, d.leaves.current)
        touch(w * 0.1f, y, w * 0.8f, y)
        assertNotNull(find { it is Drawer })
        // Past the first page is home.
        touch(w * 0.1f, y, w * 0.9f, y)
        assertNull(find { it is Drawer })
        assertNotNull(described("Chess"))
    }

    /** One person, found by any part of the name. */
    class FakeContacts : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, what: Array<String>?, s: String?, a: Array<String>?, o: String?) = MatrixCursor(what).also {
            if ("mum tanaka".contains(u.lastPathSegment!!.lowercase())) it.addRow(arrayOf(7L, "Mum Tanaka", "+81 90 0000 0000", null))
        }
        override fun getType(u: Uri): String? = null
        override fun insert(u: Uri, v: ContentValues?): Uri? = null
        override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    @Test fun searchFindsPeopleSettingsAndLearns() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        ShadowContentResolver.registerProviderInternal("com.android.contacts", FakeContacts())
        touch(window.width / 2f, window.height * 0.3f, window.width / 2f, window.height * 0.7f)
        shot("2-suggestions")
        val field = find { it is EditText } as EditText
        fun type(s: String) {
            field.setText(s)
            settle()
        }
        type("text mum")
        repeat(50) { if (text("Mum Tanaka") == null) { Thread.sleep(20); settle() } }
        shot("2-people")
        press("Mum Tanaka")
        assertEquals("smsto:%2B81%2090%200000%200000", shadowOf(app).nextStartedActivity.dataString)
        type("bright")
        shot("2-settings")
        press("Display")
        assertEquals("android.settings.DISPLAY_SETTINGS", shadowOf(app).nextStartedActivity.action)
        type("5 km")
        assertNotNull(text("3.107 mi"))
        shot("2-units")
        type("c")
        shot("2-many")
        val row = find { it.contentDescription == "Clock" && it.parent.parent is LinearLayout }!!
        val (x, y) = centre(row)
        touch(x, y)
        assertEquals("app.clock", store().picks["c"])
        assertEquals("app.clock", Search.rank("c", names.map { Search.Entry("app.${it.lowercase()}", it) }, emptyMap(), store().picks).first())
    }

    @Test fun powerUseIsShown() {
        more("Settings")
        tap("Power use")
        assertNotNull(text("Processor time"))
        shot("18-power")
    }

    @Test fun fastScreenOnlyAroundTouches() {
        relaunchCalm()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertEquals("the fast screen was not let go", 0f, home.window.attributes.preferredRefreshRate, 0f)
        touch(window.width * 0.5f, window.height * 0.5f, window.width * 0.45f, window.height * 0.5f)
        assertTrue("a touch did not ask for the fast screen", home.window.attributes.preferredRefreshRate > 0f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertEquals(0f, home.window.attributes.preferredRefreshRate, 0f)
    }

    @Test fun pictureComesToLife() {
        relaunchCalm()
        more("Live Wallpaper")
        assertEquals("android.provider.action.PICK_IMAGES", shadowOf(home).nextStartedActivityForResult.intent.action)
        Live.file(app).delete()
        while (shadowOf(app).nextStartedActivity != null) Unit // the picker was looked at above
        val dialog = home.paper.fit(Cats.drawing(1080, 1920), live = true)
        settle()
        val button = find(dialog.window!!.decorView) { it is TextView && it.text.toString() == "Bring to Life" }!!
        button.performClick()
        var sent: Intent? = null
        repeat(300) { if (sent == null) { Thread.sleep(20); settle(); sent = shadowOf(app).nextStartedActivity } }
        assertEquals("android.service.wallpaper.CHANGE_LIVE_WALLPAPER", sent!!.action)
        @Suppress("DEPRECATION")
        assertEquals(ComponentName(app, Live::class.java), sent!!.getParcelableExtra("android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT"))
        val kept = BitmapFactory.decodeFile(Live.file(app).path)
        assertEquals(window.width, kept.width)
        assertEquals(3, Cats(kept, Fit.find(kept).color).cats.size)
    }

    @Test @Config(qualifiers = "+night") fun textTurnsDarkOnAWhiteLiveWallpaper() {
        val white = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawRect(300f, 900f, 700f, 1500f, Paint()) } }
        Live.use(app, white)
        assertEquals(Color.WHITE, Live.back(app))
        val name = ComponentName(app, Live::class.java)
        shadowOf(app).grantPermissions("android.permission.SET_WALLPAPER_COMPONENT")
        val manager = app.getSystemService(WallpaperManager::class.java)
        manager.javaClass.getMethod("setWallpaperComponent", ComponentName::class.java).invoke(manager, name)
        assertTrue("not seen as on", Live.on(app))
        for (ink in listOf("auto", "#FFFFFF")) {
            store().save(Layout(Theme(background = "#00000000", text = ink, iconShape = "rounded"), listOf(Page(4, 6, listOf(Item("hero", 0, 0, 4, 2), Item("folder", 0, 3, 2, 2, text = "Games", apps = listOf("app.chess", "app.racer")), Item("app", 0, 5, 1, 1, app = "app.chess")))), listOf("app.phone", "app.chat"), emptyMap()), null)
            controller.destroy()
            launch()
            val label = find { it is TextView && it.text.toString() == "Search" } as TextView
            assertTrue("$ink gives light text on white", Color.luminance(label.currentTextColor) < 0.2f)
            backdrop = Color.WHITE
            shot("22-white-${ink.trim('#')}")
            backdrop = null
        }
    }

    /** PayPay wouldn't run while this app had an accessibility service. */
    @Test fun noAccessibilityService() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        assertTrue(info.services!!.none { it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" })
        assertFalse("android.permission.SYSTEM_ALERT_WINDOW" in info.requestedPermissions!!)
    }

    private fun doubleTap() {
        val x = window.width / 2f
        val y = window.height * 0.6f
        fun send(a: Int) = window.dispatchTouchEvent(MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), a, x, y, 0))
        repeat(2) {
            send(MotionEvent.ACTION_DOWN)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
            send(MotionEvent.ACTION_UP)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(70))
        }
        settle()
    }

    private fun lockScreen() {
        store().save(Layout(Theme(), listOf(Page(4, 6, listOf(Item("app", 0, 0, 1, 1, app = "app.chess")))), emptyList(), mapOf("doubleTap" to "lock")), null)
        controller.destroy()
        launch()
        while (shadowOf(app).nextStartedActivity != null) Unit
        doubleTap()
    }

    private fun pressInDialog(which: Int) {
        ShadowAlertDialog.getLatestAlertDialog().getButton(which).performClick()
        settle()
    }

    @Test fun doubleTapLocksAtOnce() {
        val manager = app.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(app, LockAdmin::class.java)
        lockScreen()
        pressInDialog(AlertDialog.BUTTON_NEUTRAL)
        assertEquals("android.app.action.ADD_DEVICE_ADMIN", shadowOf(app).nextStartedActivity.action)
        assertFalse(Lock.ready(app))
        shadowOf(manager).setActiveAdmin(admin)
        assertTrue(Lock.ready(app))
        ShadowAlertDialog.reset()
        doubleTap()
        assertNull("asked again", ShadowAlertDialog.getLatestAlertDialog())
        assertNull("went black instead", shadowOf(app).nextStartedActivity)
        Lock.choose(app, "")
        assertFalse(manager.isAdminActive(admin))
    }

    @Test fun doubleTapGoesBlackAndPutsTheTimeoutBack() {
        val key = Settings.System.SCREEN_OFF_TIMEOUT
        fun timeout() = Settings.System.getInt(app.contentResolver, key)
        fun allowed(yes: Boolean) = shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode("android:write_settings", Process.myUid(), app.packageName, if (yes) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED)
        Settings.System.putInt(app.contentResolver, key, 120_000)
        allowed(false)
        lockScreen()
        pressInDialog(AlertDialog.BUTTON_POSITIVE)
        assertEquals("android.settings.action.MANAGE_WRITE_SETTINGS", shadowOf(app).nextStartedActivity.action)
        allowed(true)
        doubleTap()
        assertEquals(DarkActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        val dark = Robolectric.buildActivity(DarkActivity::class.java).setup()
        assertEquals(10_000, timeout())
        dark.pause().stop()
        assertEquals(120_000, timeout())
        assertTrue(dark.get().isFinishing)
        // Killed while black: coming home puts it back.
        Robolectric.buildActivity(DarkActivity::class.java).setup()
        assertEquals(10_000, timeout())
        controller.pause().stop().start().resume()
        assertEquals(120_000, timeout())
    }

    @Test fun photosComeFromThePhotoPicker() {
        Weather.places = "http://127.0.0.1:1"
        store().save(Layout(Theme(), listOf(Page(4, 6, listOf(Item("photo", 0, 0, 2, 2)))), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        press("Photo")
        assertEquals("android.provider.action.PICK_IMAGES", shadowOf(home).nextStartedActivityForResult.intent.action)
    }

    @Test fun drawerWithAFullPhone() {
        val service = shadowOf(app.getSystemService(LauncherApps::class.java))
        val starts = listOf("Al", "Bo", "Ca", "Do", "Ex", "Fi", "Go", "Ho", "In", "Jo", "Ki", "Li", "Mo", "No", "Op", "Pa", "Qu", "Re", "Sa", "To", "Um", "Vi", "Wa", "Xi", "Yo", "Zu")
        for (i in 0 until 130) service.addActivity(Process.myUserHandle(), Shadow.newInstanceOf(LauncherActivityInfo::class.java).also { Shadow.extract<FakeInfo>(it).name = starts[i % 26] + "app" + "abcdefg"[i / 26] })
        controller.destroy()
        launch()
        val w = window.width.toFloat()
        touch(w / 2, window.height * 0.7f, w / 2, window.height * 0.3f)
        val d = find { it is Drawer } as Drawer
        fun views(v: View): Int = 1 + if (v is ViewGroup) (0 until v.childCount).sumOf { views(v.getChildAt(it)) } else 0
        // Only pages next to the one in view exist, so opening stays quick with many apps.
        assertEquals(2, d.leaves.childCount)
        shot("10-full")
        val s = find { it is Scrubber } as Scrubber
        assertEquals(26, s.letters.size)
        val p = IntArray(2)
        s.getLocationInWindow(p)
        val step = minOf(26 * home.resources.displayMetrics.density, (s.width - 24 * home.resources.displayMetrics.density) / 26)
        val x = p[0] + (s.width - step * 26) / 2 + step * (s.letters.indexOf("T") + 0.5f)
        val t = SystemClock.uptimeMillis()
        window.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, p[1] + s.height / 2f, 0))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertTrue(d.leaves.pages[d.leaves.current].any { it.label.startsWith("T") })
        shot("10-letters")
        window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, p[1] + s.height / 2f, 0))
        settle()
        assertTrue(views(d) < 900)
    }

    @Test fun dragToDockAndToANewPage() {
        edit()
        val y = window.height - 60f * home.resources.displayMetrics.density
        drag(icon("Chess"), window.width / 2f to y)
        assertEquals(listOf("app.chess"), saved().dock)
        drag(icon("Mail"), window.width - 5f to window.height / 2f, window.width / 2f to window.height / 2f, rest = 800)
        assertEquals(2, saved().pages.size)
        assertEquals("app.mail", items(1).single().app)
        assertTrue(items(0).none { it.app == "app.mail" || it.app == "app.chess" })
        press("Done")
        shot("5-dock")
    }

    @Test fun badgesRemoveAndGalleryAdds() {
        edit()
        val frame = described("Chess")!!.parent as FrameLayout
        val (x, y) = frame.badgeCentre()!!
        touch(x, y)
        assertTrue(items().none { it.app == "app.chess" })
        press("Add")
        shot("5-gallery")
        press("Add Now playing")
        assertEquals(1, items().count { it.type == "music" })
        press("Add")
        press("Add Apps")
        shot("5-picker")
        val list = find { it is TickList } as TickList
        list.setSelection(list.count - 1)
        settle()
        press("Racer, off")
        list.setSelection(0)
        settle()
        press("Mail, on")
        press("Save")
        assertTrue(items().none { it.app == "app.mail" })
        assertEquals(1, items().count { it.app == "app.racer" })
    }

    private fun store() = Store(app)

    @Test fun suggestsWhatIsOpened() {
        repeat(3) { store().opened("app.racer") }
        store().opened("app.photos")
        controller.pause().stop().start().resume()
        Thread.sleep(300) // ranking happens on its own thread
        settle()
        val row = find { it is Blocks.AppRow } as Blocks.AppRow
        assertEquals(listOf("app.racer", "app.photos"), row.shown.map { it.first.id }.take(2))
        Badges.show(mapOf("app.racer" to 3, "app.chess" to 12))
        settle()
        shot("10-home")

        // Held, a suggestion has its own menu; dragged, it joins the screen.
        val (x, y) = centre(row.shown[0].second.anchor)
        touch(x, y, hold = 700)
        assertNotNull(described("Don't Suggest"))
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        drag(x to y, cell(0, 4), hold = 700)
        assertEquals(0, items().first { it.app == "app.racer" }.x)
    }

    @Test fun settingsChangeTheScreen() {
        more("Settings")
        shot("10-settings")
        press("More Columns")
        assertEquals(5, saved().pages[0].cols)
        press("Names under icons")
        assertEquals(false, saved().theme.labels)
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        shot("10-five-columns")
    }

    @Test fun lettersJumpAndHiddenAppsStayAway() {
        store().hidden = setOf("app.chess")
        val x = window.width / 2f
        touch(x, window.height * 0.7f, x, window.height * 0.3f)
        val s = find { it is Scrubber } as Scrubber
        assertEquals(listOf("B", "C", "M", "N", "P", "R"), s.letters)
        val grid = find { it is Leaves }!!
        assertNotNull(find(grid) { it.contentDescription == "Racer" })
        assertNull(find(grid) { it.contentDescription == "Chess" })
        shot("10-drawer")
        val field = find { it is EditText } as EditText
        field.setText("zzz")
        settle()
        assertNotNull(text("Nothing here for “zzz”. Look elsewhere:"))
        press("Web")
        assertEquals("zzz", shadowOf(app).nextStartedActivity.getStringExtra("query"))
    }

    @Test fun widgetsAndShortcutsSurviveAMissingApp() {
        use("""{"theme":{},"pages":[{"cols":4,"rows":6,"items":[{"type":"widget","widget":7,"x":0,"y":0,"w":4,"h":2},
            {"type":"shortcut","app":"app.mail","shortcut":"new","text":"New mail","x":0,"y":2,"w":1,"h":1}]}],"dock":[],"gestures":{}}""")
        assertEquals(7, items()[0].widget)
        assertEquals("new", items()[1].shortcut)
        assertEquals(setOf(7), store().widgets())
        edit()
        press("Add")
        press("Add Widgets")
        assertNotNull(text("No installed app offers a widget."))
    }

    @Test fun readsIconPacks() {
        val xml = XmlPullParserFactory.newInstance().newPullParser()
        xml.setInput("""<resources><iconback img1="b"/><item component="ComponentInfo{a.b/a.b.Main}" drawable="one"/>
            <item component="ComponentInfo{c.d/.Main}" drawable="two"/><item component=":BROWSER" drawable="x"/></resources>""".reader())
        assertEquals(mapOf("a.b/a.b.Main" to "one", "c.d/c.d.Main" to "two"), IconPack.read(xml))
    }

    @Test fun appHistoryIsReadOnceAndThenOnlyWhatIsNew() {
        val now = System.currentTimeMillis()
        val stats = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        fun opened(id: String, ago: Long) = stats.addEvent(id, now - ago, UsageEvents.Event.MOVE_TO_FOREGROUND)
        opened("app.chess", 90_000)
        opened("app.maps", 80_000)
        opened("app.chess", 70_000)
        val u = Usage(app, store())
        assertEquals(listOf("app.chess", "app.maps"), u.rank(now - 60_000))
        opened("app.maps", 50_000)
        opened("app.mail", 40_000)
        opened("app.maps", 30_000)
        val again = u.rank(now)
        assertEquals(Usage(app, store()).rank(now), again)
        assertEquals("app.maps", again.first())
    }

    @Test fun dragFromAllApps() {
        val to = cell(2, 4)
        val x = window.width / 2f
        touch(x, window.height * 0.7f, x, window.height * 0.3f)
        settle()
        val grid = find { it is Leaves }!!
        drag(centre(find(grid) { it.contentDescription == "Racer" }!!.tag as View), to, hold = 700, rest = 600)
        assertEquals(2, items().first { it.app == "app.racer" }.x)
        assertNull("the drawer stayed open", find { it is EditText })
    }

    @Test fun folderZoomsAndCloses() {
        use(night)
        val (x, y) = centre(described("Games")!!)
        touch(x, y)
        settle()
        shot("6-folder")
        assertNotNull("folder did not open", text("Racer"))
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        assertNull(text("Racer"))
    }

    @Test fun pageFollowsFingerAndCanBeLetGo() {
        use(night)
        val t = SystemClock.uptimeMillis()
        val w = window.width.toFloat()
        val y = window.height / 2f
        fun send(a: Int, x: Float) = window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, x, y, 0))
        send(MotionEvent.ACTION_DOWN, w * 0.8f)
        send(MotionEvent.ACTION_MOVE, w * 0.7f)
        send(MotionEvent.ACTION_MOVE, w * 0.4f)
        shot("7-mid-swipe")
        val first = find { it is PageView } as PageView
        assertEquals(-0.3f * w, first.translationX, w * 0.02f)
        // Dragged back and dropped slowly: stays on the first page.
        for (i in 1..10) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
            send(MotionEvent.ACTION_MOVE, w * (0.4f + 0.02f * i))
        }
        send(MotionEvent.ACTION_UP, w * 0.6f)
        settle()
        assertEquals(0f, first.translationX, 1f)
    }

    @Test fun springSettlesAndKeepsItsPromise() {
        val seen = mutableListOf<Float>()
        val s = Spring(0f) { seen += it }
        var ended = false
        s.animateTo(1f) { ended = true }
        settle()
        settle()
        assertTrue(ended)
        assertEquals(1f, s.value, 0f)
        assertTrue("only ${seen.size} frames", seen.size > 15)
        assertTrue(seen.all { it in -0.01f..1.02f })
    }

    @Test fun androidSeesALauncher() {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val found = app.packageManager.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(found.any { it.activityInfo.name == HomeActivity::class.java.name })
    }

    @Test fun offersToBecomeDefaultAndFallsBackToSettings() {
        assertNull(text("Set as home screen")) // the only launcher here, so already the default
        val pm = shadowOf(app.packageManager)
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, HomeActivity::class.java), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0,
        )
        val other = ComponentName("other.launcher", "other.Home")
        pm.addActivityIfNotPresent(other)
        pm.addIntentFilterForActivity(other, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        })
        controller.pause().resume()
        settle()
        shot("8-banner")
        text("Set as home screen")!!.performClick()
        settle()
        val asked = shadowOf(home).nextStartedActivityForResult
        if (asked != null) {
            // Android says no without showing anything.
            shadowOf(home).receiveResult(asked.intent, Activity.RESULT_CANCELED, null)
        }
        assertEquals(Settings.ACTION_HOME_SETTINGS, shadowOf(home).nextStartedActivity.action)
    }

    /** Renders the first screen for a given set of apps: LAYOUT=<folder with apps.txt, one app id per word>. */
    @Test fun customLayout() {
        val folder = File(System.getenv("LAYOUT") ?: return)
        val service = shadowOf(app.getSystemService(LauncherApps::class.java))
        val ids = File(folder, "apps.txt").readText().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for (n in ids) {
            val info = Shadow.newInstanceOf(LauncherActivityInfo::class.java)
            Shadow.extract<FakeInfo>(info).name = n
            service.addActivity(Process.myUserHandle(), info)
        }
        controller.destroy()
        // Nothing saved, as on a new phone.
        prefs().edit().remove("layout").commit()
        shadowOf(app.getSystemService(BatteryManager::class.java)).setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 89)
        weather("Tokyo", 61)
        val used = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val each = (System.currentTimeMillis() - midnight) / 10
        listOf("com.brave.browser" to 5, "com.google.android.youtube" to 3, "com.facebook.orca" to 1).fold(midnight) { t, (id, n) ->
            used.addEvent(id, t, UsageEvents.Event.MOVE_TO_FOREGROUND)
            used.addEvent(id, t + each * n, UsageEvents.Event.MOVE_TO_BACKGROUND)
            t + each * n
        }
        launch()
        assertEquals(listOf("com.samsung.android.dialer", "com.facebook.orca", "com.brave.browser"), saved().dock)
        Badges.show(mapOf("com.facebook.orca" to 1, "com.brave.browser" to 2))
        settle()
        shot("9-custom")
        store().save(saved().let { it.copy(theme = it.theme.copy(text = "#1C1C1E")) }, null)
        controller.destroy()
        launch()
        shot("9-custom-dark")
        goRight()
        settle()
        settle()
        shot("9-custom-2")
        goRight()
        shot("9-custom-3") // drawing is what makes it look up the screen time
        repeat(5) { Thread.sleep(60); settle() }
        shot("9-custom-3")
        val everyday = saved()
        for (m in Focus.MODES) {
            val names = ids.associateWith { it }
            store().switchTo(m.id) { Focus.first(m.id, everyday, names, emptyList()) }
            controller.destroy()
            launch()
            shot("9-${m.id}")
        }
        store().switchTo("") { everyday }
        controller.destroy()
        launch()
        goRight()
        settle()
        val (x, y) = centre(described("Japan")!!)
        touch(x, y)
        settle()
        shot("9-custom-folder")
    }

    private fun goRight() = touch(window.width * 0.8f, window.height * 0.55f, window.width * 0.2f, window.height * 0.55f)

    /** What was last known of a chosen city, or of [here], which takes Android's permission. */
    private fun weather(city: String, code: Int, answer: String = answer(LocalDateTime.now(), code), here: Boolean = false) = app.getSharedPreferences("launcher", 0).edit().putString("city", city)
        .putBoolean("here", here).also { if (here) shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION) }
        .putString("weather", JSONObject(answer).put("city", city).put("here", here).toString()).putLong("weatherAt", System.currentTimeMillis()).commit()

    /** An answer written the way the real service writes it, from [now] on. It is wet in the [wet] hours after the one that is going on. */
    private fun answer(now: LocalDateTime, code: Int = 2, wet: IntRange = IntRange.EMPTY, kind: Int = 61, chance: Int = 70, offset: Int = ZoneId.systemDefault().rules.getOffset(now).totalSeconds, degrees: Double = 8.4): String {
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

    private fun relaunchCalm() {
        store().save(Preset.build(ids.associateWith { it }, "app.phone", emptyList(), emptyList()), null)
        controller.destroy()
        launch()
    }

    @Test fun musicShowsUpWhilePlaying() {
        relaunchCalm()
        assertNull("nothing playing, so nothing to show", find { it is MusicCard })

        val player = MediaController(app, MediaSession(app, "t").sessionToken)
        val cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 300f, 300f, 0xFFFF2D88.toInt(), 0xFF5A2DFF.toInt(), Shader.TileMode.CLAMP)
            })
        }
        shadowOf(player).apply {
            setPackageName("app.music")
            setMetadata(
                MediaMetadata.Builder().putString("android.media.metadata.TITLE", "Midnight Walk Through Town").putString("android.media.metadata.ARTIST", "The Black Cats")
                    .putLong("android.media.metadata.DURATION", 200_000).putBitmap("android.media.metadata.ALBUM_ART", cover).build(),
            )
            setPlaybackState(PlaybackState.Builder().setState(3, 80_000, 1f).build())
        }
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
        weather("Tokyo", 2)
        controller.destroy()
        launch()
        val card = find { it is MusicCard }
        assertNotNull("music did not show up", card)
        shot("12-music")
        said(card!!) // draws it, which is how it knows where its buttons are
        val (x, y) = centre(card)
        touch(window.width * 0.9f, y) // next track: must not crash
        touch(x * 0.6f, y) // opens the player
        assertEquals("app.music", store().opens().last().app)
    }

    @Test fun searchButtonTurnsIntoDots() {
        relaunchCalm()
        val dots = find { it is Dots }!!
        assertEquals(0f, dots.alpha, 0f)
        val t = SystemClock.uptimeMillis()
        val y = window.height / 2f
        for ((a, x) in listOf(0 to 0.8f, 2 to 0.7f, 2 to 0.4f)) window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), a, window.width * x, y, 0))
        assertEquals(1f, dots.alpha, 0f)
        window.dispatchTouchEvent(MotionEvent.obtain(t, SystemClock.uptimeMillis(), 1, window.width * 0.4f, y, 0))
        repeat(5) { settle() }
        assertEquals(0f, dots.alpha, 0.01f)
    }

    /** Answers like the weather service, and like the one that knows where cities are. */
    private fun service(answer: () -> String): MockWebServer {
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
    private fun until(what: String, done: () -> Boolean) {
        for (i in 0 until 200) {
            if (done()) return
            Thread.sleep(20)
            settle()
        }
        Assert.fail("never happened: $what")
    }

    private fun day(hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 29, hour, minute)
    private fun ms(t: LocalDateTime, offset: Int = 32400) = t.toEpochSecond(ZoneOffset.ofTotalSeconds(offset)) * 1000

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

    private fun line() = find { it is WeatherLine } as WeatherLine

    /** What it says, which needs drawing. */
    private fun said(v: View = line()): String {
        v.draw(Canvas(Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)))
        return v.contentDescription.toString()
    }

    private fun tapWeather() {
        said() // which is also how it knows how far its words reach
        val p = IntArray(2)
        line().getLocationInWindow(p)
        touch(p[0] + 200f, p[1] + line().height * 0.4f)
    }

    private fun setPlace(lat: Double, lon: Double, way: String = "network") {
        val m = shadowOf(app.getSystemService(LocationManager::class.java))
        m.setProviderEnabled(way, true)
        m.setLastKnownLocation(way, Location(way).apply { latitude = lat; longitude = lon; accuracy = 2000f; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    }

    private fun prefs() = app.getSharedPreferences("launcher", 0)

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

    @Test fun sheetsArePulledDown() {
        weather("Tokyo", 1, answer(LocalDateTime.now(), 1, wet = 2..4), here = true)
        relaunchCalm()
        tapWeather()
        fun sheet() = find { it is Sheet } as Sheet?
        fun on(name: String) = text(name)!!.let { v -> IntArray(2).also(v::getLocationInWindow).let { 200f to it[1] + v.height / 2f } }
        val panel = (sheet()!!.getChildAt(0) as ViewGroup)
        val (x, y) = on("Next 24 hours")
        // A little is not enough, and it comes back up.
        drag(x to y, x to y + 120f, before = { assertTrue("it doesn't follow the finger", panel.translationY > 40) })
        assertNotNull(sheet())
        assertEquals(0f, panel.translationY)
        // Sideways it's the hours that move.
        val strip = find { it is HorizontalScrollView && it.isShown }!!
        drag(900f to y + 200, 200f to y + 220)
        assertTrue(strip.scrollX > 0)
        assertEquals(0f, panel.translationY)
        // Scrolled down, pulling scrolls back up instead.
        val body = panel.getChildAt(2)
        drag(x to y + 700, x to y - 100)
        val low = body.scrollY
        assertTrue(low > 0)
        drag(x to 1300f, x to 1400f)
        assertTrue(body.scrollY < low)
        assertNotNull(sheet())
        // By its top it can always be pulled.
        body.scrollTo(0, 400)
        val top = on("Tokyo")
        drag(top, top.first to top.second + 1200)
        assertNull("still there", sheet())
        tapWeather()
        assertNotNull(sheet())
        drag(on("Next 24 hours"), x to window.height - 50f)
        assertNull(sheet())
        // Tapping beside it still closes it.
        tapWeather()
        touch(window.width / 2f, 60f)
        assertNull(sheet())
    }

    @Test fun clockAndWeatherAreTappedApart() {
        weather("Tokyo", 1)
        relaunchCalm()
        val clock = find { it is HeroClock }!!
        var taps = 0
        clock.setOnClickListener { taps++ }
        val (x, y) = centre(clock)
        touch(x, y)
        assertNull(find { it is Forecast })
        assertEquals(1, taps)
        val p = IntArray(2)
        line().getLocationInWindow(p)
        // Beside the words it is still the clock.
        touch(window.width * 0.95f, p[1] + line().height * 0.4f)
        assertNull(find { it is Forecast })
        assertEquals(2, taps)
        tapWeather()
        assertNotNull(find { it is Forecast })
    }

    @Test fun swipeDownSearches() {
        val x = window.width / 2f
        touch(x, window.height * 0.3f, x, window.height * 0.7f)
        assertTrue(find { it is EditText }!!.isFocused)
    }

    @Test fun pullingPastTheLastPageShowsAllApps() {
        touch(window.width * 0.9f, window.height / 2f, window.width * 0.2f, window.height / 2f)
        assertNotNull(find { it is EditText })
    }

    @Test fun askWithoutKeyExplains() {
        more("Ask Claude")
        val d = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("no prompt", d)
        assertEquals("Add key", d.getButton(AlertDialog.BUTTON_POSITIVE).text.toString())
    }

    @Test fun badPasteKeepsScreen() {
        val before = saved()
        use("hello there")
        assertEquals(before, saved())
        assertTrue(described("Calendar") != null)
    }
}
