package com.magmaslime.promptlauncher

import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.UserHandle
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLauncherApps

/** Apps that offer something when held, with a picture of it. */
@Implements(LauncherApps::class)
class LauncherAppsWithShortcuts : ShadowLauncherApps() {
    @Implementation
    override fun hasShortcutHostPermission() = offered.isNotEmpty()

    @Implementation
    override fun getShortcuts(q: LauncherApps.ShortcutQuery, user: UserHandle): List<ShortcutInfo> =
        offered[LauncherApps.ShortcutQuery::class.java.getDeclaredField("mPackage").apply { isAccessible = true }.get(q)].orEmpty()

    @Implementation
    protected fun getShortcutIconDrawable(s: ShortcutInfo, density: Int): Drawable? = if (s.id == "Nobody") null else BitmapDrawable(null, face(s.id))

    @Implementation
    override fun startShortcut(s: ShortcutInfo, from: Rect?, options: Bundle?) { started += s.id }

    companion object {
        val offered = HashMap<String, List<ShortcutInfo>>()
        val started = mutableListOf<String>()
    }
}

/** Somebody who doesn't exist. */
private fun face(name: String): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
    val c = Canvas(it)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    c.drawColor(Color.HSVToColor(floatArrayOf((name.hashCode() and 0xffff) % 360f, 0.45f, 0.9f)))
    p.color = 0xFF3B2F2F.toInt()
    c.drawCircle(48f, 34f, 20f, p)
    c.drawCircle(48f, 104f, 42f, p)
    p.color = 0xFFF1C9A5.toInt()
    c.drawCircle(48f, 40f, 16f, p)
}

@Config(shadows = [LauncherAppsWithShortcuts::class])
class MenuTest : HomeTest() {
    private lateinit var listener: Badges
    private val minute = 60_000L

    private fun to(app: String) = PendingIntent.getActivity(this.app, app.hashCode(), Intent("open").setPackage(app), PendingIntent.FLAG_IMMUTABLE)

    private fun waits(pkg: String, number: Int, build: Notification.Builder.() -> Unit) = Notification.Builder(app, "some").setSmallIcon(R.drawable.ic_message).setContentIntent(to("$pkg$number")).setAutoCancel(true)
        .apply(build).build().also { shadowOf(listener).addActiveNotification(pkg, number, it) }

    private fun chat(pkg: String, number: Int, ago: Int, who: String, words: String, group: String? = null) = waits(pkg, number) {
        val person = Person.Builder().setName(who).setIcon(Icon.createWithBitmap(face(who))).build()
        val then = System.currentTimeMillis() - ago * minute
        style = Notification.MessagingStyle(Person.Builder().setName("Me").build()).setConversationTitle(group).setGroupConversation(group != null)
            .addMessage("Something older", then - minute, person).addMessage(words, then, person)
    }

    private fun listen() {
        listener = Robolectric.setupService(Badges::class.java)
    }

    private fun heard() {
        listener.onListenerConnected()
        settle()
    }

    @After fun hush() {
        LauncherAppsWithShortcuts.offered.clear()
        LauncherAppsWithShortcuts.started.clear()
        if (this::listener.isInitialized) listener.onListenerDisconnected()
        settle()
    }

    private fun hold(name: String) {
        val (x, y) = icon(name)
        touch(x, y, hold = 700)
        settle()
    }

    private fun offer(pkg: String, vararg names: String) {
        LauncherAppsWithShortcuts.offered[pkg] = names.mapIndexed { i, n -> ShortcutInfo.Builder(app, n).setShortLabel(n).setRank(i).setIntent(Intent("go")).build() }
    }

    private fun faces() = until("the pictures") { find { it is TextView && it.text.length == 1 && it.parent.javaClass.simpleName == "Portrait" } == null }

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
        for (words in listOf("Mia", "Are you coming tonight? We could get ramen first, the new place is open now.", "2 min", "Hiking club", "Tom: I’ll bring the map", "45 min", "Your story", "3 people liked it", "1 d", "1 more")) assertNotNull("missing: $words", text(words))
        for (words in listOf("An old one", "Another app", "Something older")) assertNull("there is $words", text(words))
        // What is wanted most is next to the finger, which here is below.
        fun top(v: View) = v.inWindow().top
        assertTrue(top(described("App Info")!!) < top(described("Grandma and grandpa")!!))
        assertTrue(top(described("Grandma and grandpa")!!) < top(text("Your story")!!))
        shot("23-menu-messages")

        press("Hiking club: Tom: I’ll bring the map")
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
        assertNotNull("the next one moves up", text("Number 4"))
        assertNull("nothing more is left out", find { it is TextView && it.text.endsWith(" more") })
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
        offer("app.browser", "New tab", "Nobody")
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
