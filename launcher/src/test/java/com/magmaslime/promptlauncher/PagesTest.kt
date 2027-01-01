package com.magmaslime.promptlauncher

import android.app.Activity
import android.app.AlertDialog
import android.app.usage.UsageEvents
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.BatteryManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAlertDialog

/** The pages themselves: what is on them, how they move, and what comes from outside. */
class PagesTest : HomeTest() {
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

    @Test fun fastScreenOnlyAroundTouches() {
        relaunchCalm()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertEquals("the fast screen was not let go", 0f, home.window.attributes.preferredRefreshRate, 0f)
        touch(window.width * 0.5f, window.height * 0.5f, window.width * 0.45f, window.height * 0.5f)
        assertTrue("a touch did not ask for the fast screen", home.window.attributes.preferredRefreshRate > 0f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertEquals(0f, home.window.attributes.preferredRefreshRate, 0f)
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
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val each = (System.currentTimeMillis() - midnight) / 10
        listOf("com.brave.browser" to 5, "com.google.android.youtube" to 3, "com.facebook.orca" to 1).fold(midnight) { t, (id, n) ->
            used(id, UsageEvents.Event.ACTIVITY_RESUMED, t)
            used(id, UsageEvents.Event.ACTIVITY_PAUSED, t + each * n)
            t + each * n
        }
        launch()
        assertEquals(listOf("com.samsung.android.dialer", "com.facebook.orca", "com.brave.browser"), saved().dock)
        Badges.show(mapOf("com.facebook.orca" to listOf("a"), "com.brave.browser" to listOf("b", "c")))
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
