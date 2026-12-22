package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.io.File

/** Stand-in for an installed app. */
@Implements(LauncherActivityInfo::class)
class FakeInfo {
    lateinit var name: String

    @Implementation fun getComponentName() = ComponentName(if ('.' in name) name else "app.${name.lowercase()}", "app.Main")
    @Implementation fun getLabel(): CharSequence = name
    @Implementation fun getBadgedIcon(density: Int): android.graphics.drawable.Drawable {
        val hue = (name.hashCode() and 0xffff) % 360f
        val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
        return AdaptiveIconDrawable(
            ColorDrawable(Color.HSVToColor(floatArrayOf(hue, 0.7f, 0.8f))),
            android.graphics.drawable.InsetDrawable(dot, 0.36f),
        )
    }
}

/** Runs the real activity. Set SCREENSHOTS=<folder> to keep pictures of each screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h870dp-xxhdpi", shadows = [FakeInfo::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeActivityTest {
    private val names = listOf("Phone", "Chat", "Browser", "Camera", "Maps", "Music", "Mail", "Notes", "Chess", "Racer", "Clock", "Photos")
    private lateinit var controller: ActivityController<HomeActivity>
    private lateinit var home: HomeActivity
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Before fun start() {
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
        launch()
    }

    private fun launch() {
        controller = Robolectric.buildActivity(HomeActivity::class.java).setup()
        home = controller.get()
        settle()
    }

    @After fun stop() {
        controller.destroy()
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))

    private val window: View get() = home.window.decorView

    private fun shot(name: String) {
        val folder = System.getenv("SCREENSHOTS") ?: return
        val b = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF3D5A66.toInt()) // stands in for the wallpaper
        window.draw(c)
        File(folder, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun touch(x1: Float, y1: Float, x2: Float = x1, y2: Float = y1, hold: Long = 0) {
        val t = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0)
            window.dispatchTouchEvent(e)
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, x1, y1)
        if (hold > 0) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(hold))
        if (x1 != x2 || y1 != y2) for (i in 1..8) {
            send(MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * i / 8, y1 + (y2 - y1) * i / 8)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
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
        menu(3)
    }

    /** Long-presses the home screen and picks an entry: 0 ask, 1 edit, 2 undo, 3 paste, 5 settings. */
    private fun menu(i: Int) {
        ShadowAlertDialog.reset()
        touch(window.width / 2f, window.height * 0.55f, hold = 1000)
        val d = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("long press opened no menu", d)
        shadowOf(d).clickOnItem(i)
        settle()
    }

    private val night = """```json
{"theme":{"background":"#FF0B1020","background2":"#FF2A1240","text":"#E8E6FF","accent":"#FF8A65","font":"light","iconShape":"circle","iconSize":1.0,"labels":true},
"pages":[{"cols":4,"rows":8,"items":[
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
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        assertNull(find { it is EditText })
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

        menu(2)
        assertEquals(before, saved())
    }

    @Test fun moveByHand() {
        val at = saved().pages[0].items.first { it.type == "app" }
        menu(1)
        shot("5-edit")
        val view = find { it is PageView } as PageView
        val p = IntArray(2).also { view.getLocationInWindow(it) }
        val cw = view.width / 4f
        val ch = view.height / 6f
        touch(p[0] + cw * (at.x + .5f), p[1] + ch * (at.y + .5f), p[0] + cw * 3.5f, p[1] + ch * 4.5f)
        val now = saved().pages[0].items.first { it.app == at.app }
        assertEquals(3 to 4, now.x to now.y)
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
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(30))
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
        val found = app.packageManager.queryIntentActivities(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(found.any { it.activityInfo.name == HomeActivity::class.java.name })
    }

    @Test fun offersToBecomeDefaultAndFallsBackToSettings() {
        assertNull(text("Set as home screen")) // the only launcher here, so already the default
        val pm = shadowOf(app.packageManager)
        app.packageManager.setComponentEnabledSetting(
            ComponentName(app, HomeActivity::class.java), android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0,
        )
        val other = ComponentName("other.launcher", "other.Home")
        pm.addActivityIfNotPresent(other)
        pm.addIntentFilterForActivity(other, android.content.IntentFilter(Intent.ACTION_MAIN).apply {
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
            shadowOf(home).receiveResult(asked.intent, android.app.Activity.RESULT_CANCELED, null)
        }
        assertEquals(android.provider.Settings.ACTION_HOME_SETTINGS, shadowOf(home).nextStartedActivity.action)
    }

    /** Renders the preset for a given set of apps: LAYOUT=<folder with apps.txt, one app id per word>. */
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
        Store(app).preset = 0 // as after an update
        launch()
        shot("9-custom")
        val (x, y) = centre(described("Japan")!!)
        touch(x, y)
        settle()
        shot("9-custom-folder")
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
        menu(0)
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
