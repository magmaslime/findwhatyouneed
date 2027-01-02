package com.magmaslime.promptlauncher

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowContentResolver

/** All apps, searching them, and the keyboard that comes with that. */
class DrawerTest : HomeTest() {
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

    private fun down() = touch(window.width / 2f, window.height * 0.3f, window.width / 2f, window.height * 0.7f)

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
        shot("2-cursor")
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
        val settings = shadowOf(app).nextStartedActivity
        assertEquals("android.settings.DISPLAY_SETTINGS", settings.action)
        assertTrue("it would end with home and miss in the recent apps", settings.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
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

    @Test fun swipeDownSearches() {
        val x = window.width / 2f
        touch(x, window.height * 0.3f, x, window.height * 0.7f)
        assertTrue(find { it is EditText }!!.isFocused)
    }

    @Test fun pullingPastTheLastPageShowsAllApps() {
        touch(window.width * 0.9f, window.height / 2f, window.width * 0.2f, window.height / 2f)
        assertNotNull(find { it is EditText })
    }
}
