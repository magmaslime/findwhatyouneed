package com.magmaslime.promptlauncher

import android.graphics.Color
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

class MenuTest : MessengerTest() {
    @Test fun messagesComeFirstWhenAnAppIsHeld() {
        tidy()
        offer("app.chat", "Mia", "Tom", "Hiking club", "Grandma and grandpa")
        listen()
        chat("app.chat", 1, 2, "Mia", "Are you coming tonight? We could get ramen first, the new place is open now.")
        chat("app.chat", 2, 45, "Tom", "I’ll bring the map", group = "Hiking club")
        waits("app.chat", 3) { setContentTitle("Your story").setContentText("3 people liked it").setWhen(System.currentTimeMillis() - 26 * 60 * minute) }
        waits("app.chat", 4) { setContentTitle("An old one").setContentText("It waits").setWhen(System.currentTimeMillis() - 99 * 60 * minute) }
        waits("app.mail", 1) { setContentTitle("Another app").setContentText("Not here") }
        heard()
        hold("Chat")
        faces()
        for (words in listOf("Mia", "Are you coming tonight? We could get ramen first, the new place is open now.", "2 min", "Hiking club", "Tom: I’ll bring the map", "45 min", "Your story", "3 people liked it", "1 d")) assertNotNull("missing: $words", text(words))
        for (words in listOf("Another app", "Something older")) assertNull("there is $words", text(words))
        // What is wanted most is next to the finger, which here is below.
        fun top(v: View) = v.inWindow().top
        assertTrue(top(described("App Info")!!) < top(described("Grandma and grandpa")!!))
        assertTrue(top(described("Grandma and grandpa")!!) < top(text("Your story")!!))
        shot("23-menu-messages")
        // There is room for three, and the next is a small scroll away.
        fun low() = described("An old one: It waits")!!.inWindow().bottom - find { it is Inbox }!!.inWindow().bottom
        assertTrue("all of it is there", low() > 20)
        val (x, y) = centre(find { it is Inbox }!!)
        touch(x, y, x, y - 300)
        assertEquals("the end of the list", 0f, low(), 1f)
        assertNull("a scroll is not a tap", shadowOf(app).nextStartedActivity)
        assertEquals("nor a swipe", 4, listener.activeNotifications.count { it.packageName == "app.chat" })

        press("Hiking club: Tom: I’ll bring the map")
        press("Open")
        assertEquals("app.chat2", shadowOf(app).nextStartedActivity.`package`)
        assertNull("still open", home.showing)
        assertEquals("opening it is no longer a reason to keep it", 3, listener.activeNotifications.count { it.packageName == "app.chat" })
        assertEquals("counts as opening the app", "app.chat", store().opens().last().app)
    }

    @Test fun aSwipeClearsAMessage() {
        tidy()
        listen()
        for (i in 1..4) waits("app.chat", i) { setContentTitle("Number $i").setContentText("Words").setWhen(System.currentTimeMillis() - i * minute) }
        heard()
        hold("Chat")
        fun swipe(what: String, by: Float, steps: Int = 8) = centre(described(what)!!).let { (x, y) -> touch(x, y, x + by, y, steps = steps) }
        swipe("Number 2: Words", 2.5f * ViewConfiguration.get(home).scaledTouchSlop)
        assertNotNull("a small move is none", text("Number 2"))
        assertNull(shadowOf(app).nextStartedActivity)
        swipe("Number 2: Words", window.width * 0.5f)
        assertNull(text("Number 2"))
        assertFalse("there is room for the rest", find { it is Inbox }!!.canScrollVertically(1))
        assertEquals(3, listener.activeNotifications.size)
        // Of a very quick swipe, Android may only tell where it ended.
        for (i in listOf(1, 3, 4)) swipe("Number $i: Words", -window.width * 0.5f, steps = (i - 1) * 2)
        assertNull("took it for a tap", shadowOf(app).nextStartedActivity)
        assertEquals(0, listener.activeNotifications.size)
        assertNotNull("the rest of the menu stays", described("App Info"))
        press("App Info")
        assertNull(home.showing)
    }

    @Test fun aFolderTellsWhatWaitsInside() {
        tidy()
        listen()
        chat("app.chat", 1, 2, "Mia", "Look at this!")
        waits("app.mail", 1) { setContentTitle("Your parcel").setContentText("It arrives between 14:00 and 16:00").setWhen(System.currentTimeMillis() - 9 * minute) }
        waits("app.maps", 1) { setContentTitle("Not in there").setContentText("No") }
        heard()
        hold("Talk")
        faces()
        for (words in listOf("Mia", "Look at this!", "Your parcel", "9 min")) assertNotNull("missing: $words", text(words))
        assertNull(text("Not in there"))
        for (what in listOf("Rename Folder", "Big Folder", "Edit Home Screen", "Remove from Home Screen")) assertNotNull("missing: $what", described(what))
        shot("23-menu-folder")
        back()
        assertNull(home.showing)

        // Without the permission there is nothing to tell, and everything else still works.
        listener.onListenerDisconnected()
        settle()
        hold("Talk")
        assertNull(text("Mia"))
        press("Big Folder")
        assertEquals(2, items().single { it.type == "folder" }.w)
    }

    @Test fun whatAnAppOffersStartsFromTheMenu() {
        tidy()
        offer("app.browser", "New tab", "Nobody", people = false)
        hold("Browser")
        shot("23-menu-two")
        press("New tab")
        assertEquals(listOf("New tab"), LauncherAppsWithShortcuts.started)
        assertNull(home.showing)
    }

    /** It is made of what suits the screen behind it. */
    @Test fun theMenuIsLightOnALightScreen() {
        tidy(ink = "#1C1C1E")
        offer("app.chat", "Mia", "Tom", "Hiking club", "Grandma")
        listen()
        chat("app.chat", 1, 2, "Mia", "Are you coming tonight?")
        heard()
        fun words() = Color.luminance((text("Are you coming tonight?") as TextView).currentTextColor)
        backdrop = Color.WHITE
        hold("Chat")
        faces()
        shot("23-menu-light")
        back()
        home.switchMode("night")
        settle()
        hold("Chat")
        faces()
        fade()
        assertTrue("dark words on dark glass: ${words()}", words() > 0.7f)
        shot("23-menu-night")
    }

    @Test fun widgetsAndTheDrawer() {
        tidy()
        backdrop = Color.WHITE
        val photo = centre(described("Photo")!!)
        touch(photo.first, photo.second, hold = 700)
        for (what in listOf("Choose Photos", "Resize", "Edit Home Screen", "Remove from Home Screen")) assertNotNull("missing: $what", described(what))
        shot("23-menu-widget")
        back()
        up()
        val app = centre(described("Racer")!!)
        touch(app.first, app.second, hold = 700)
        settle()
        shot("23-menu-drawer")
        for (what in listOf("Add to Home Screen", "Hide App", "App Info", "Uninstall")) assertNotNull("missing: $what", described(what))
        back()
        back()
        edit()
        press("More")
        shot("23-menu-more")
    }
}
