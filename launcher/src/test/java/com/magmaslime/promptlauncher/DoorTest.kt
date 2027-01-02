package com.magmaslime.promptlauncher

import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.media.AudioManager
import android.os.Process
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowToast

/** Getting into a chat, also if its messenger doesn't do its part. */
class DoorTest : MessengerTest() {
    /** Goes there from the menu of the messenger. What counts as a moment later has not come yet after this. */
    private fun tap(name: String): List<String> {
        hold("Chat")
        centre(described(name)!!).let { (x, y) -> touch(x, y) }
        assertNull(home.showing)
        return asked()
    }

    /** The messenger came to the front, and someone went home again. */
    private fun visit() {
        controller.pause().stop()
        controller.restart().resume()
        settle()
    }

    private fun messenger(vararg people: String, id: (String) -> String = { it }) {
        tidy()
        offer("app.chat", *people, id = id)
        listen()
        heard()
    }

    /** They wrote, and it was read. */
    private fun wrote(number: Int, who: String, way: String = "app.chat$number") {
        post("app.chat", number) { setContentIntent(way(way)).lists(Triple(who, "Hi", 9 - number)) }
        drop("app.chat", number)
    }

    @Test fun aChatOpensTheWayItsLastNotificationDid() {
        messenger("Mia", "Tom", "Anna")
        wrote(1, "Mia")
        wrote(2, "Tom")
        assertEquals(listOf("app.chat1"), tap("Mia"))
        assertEquals("counts as opening the app", "app.chat", store().opens().last().app)
        assertEquals(listOf("app.chat2"), tap("Tom"))
        assertEquals("nobody wrote", listOf("Anna"), tap("Anna"))
        wrote(3, "Mia")
        assertEquals(listOf("app.chat3"), tap("Mia"))
        // Messengers can take a way back.
        pass(30_000)
        way("app.chat3").cancel()
        assertEquals(listOf("Mia"), tap("Mia"))
    }

    @Test fun aWayThatLeadsElsewhereIsNotTaken() {
        messenger("Mia", "Tom")
        // Some apps lead all their notifications to what came last.
        wrote(1, "Mia", "app.chat.last")
        wrote(2, "Tom", "app.chat.last")
        assertEquals(listOf("Mia"), tap("Mia"))
        assertEquals(listOf("app.chat.last"), tap("Tom"))
        // And a missed call leads to the calls.
        post("app.chat", 3) { setShortcutId("Mia").setCategory("missed_call").setContentTitle("Mia").setContentText("Missed call") }
        drop("app.chat", 3)
        assertEquals(listOf("Mia"), tap("Mia"))
    }

    @Test fun ifNothingComesTheNextWayIsTaken() {
        messenger("Mia", "Tom")
        wrote(1, "Mia")
        controller.windowFocusChanged(true)
        assertEquals(listOf("app.chat1"), tap("Mia"))
        pass(1000)
        assertEquals(listOf("Mia"), asked())
        assertNull(ShadowToast.getTextOfLatestToast())
        pass(1000)
        assertEquals(listOf("app.chat"), asked())
        assertEquals("Chat couldn’t open “Mia”", ShadowToast.getTextOfLatestToast())
        pass(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    @Test fun whatCameIsLeftAlone() {
        messenger("Mia", "Tom")
        controller.windowFocusChanged(true)
        assertEquals(listOf("Mia"), tap("Mia"))
        visit()
        pass(20_000)
        // Nor does it follow someone who went home at once.
        assertEquals(listOf("Tom"), tap("Tom"))
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        pass(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    /** An app that has to start first can take a while until it shows something, or doesn't. Home may keep its focus for that long. */
    @Test fun slowAppsGetMoreTime() {
        messenger("Mia", "Tom")
        controller.windowFocusChanged(true)
        assertEquals(listOf("Mia"), tap("Mia"))
        controller.pause()
        pass(3000)
        assertEquals(emptyList<String>(), asked())
        controller.resume()
        pass(600)
        assertEquals(listOf("app.chat"), asked())
        // But not forever: whatever is in front by then is what someone is busy with.
        assertEquals(listOf("Tom"), tap("Tom"))
        controller.pause()
        pass(20_000)
        controller.resume()
        pass(20_000)
        assertEquals(emptyList<String>(), asked())
    }

    /** Android only takes an app that was once started with the same wish to the front as it was left. Nobody asks twice for a chat that they are in. */
    @Test fun askingAgainAtOnceTakesAnotherWay() {
        messenger("Mia", "Tom")
        fun next(name: String) = tap(name).also { visit() }
        assertEquals(listOf("Mia"), next("Mia"))
        assertEquals(listOf("app.chat from its start", "Mia"), next("Mia"))
        assertEquals(listOf("app.chat"), next("Mia"))
        assertEquals("Chat couldn’t open “Mia”", ShadowToast.getTextOfLatestToast())
        assertEquals(listOf("Mia"), next("Mia"))
        assertEquals(listOf("Tom"), next("Tom"))
        assertEquals("after someone else", listOf("Mia"), next("Mia"))
        pass(30_000)
        assertEquals("a while later", listOf("Mia"), next("Mia"))
        wrote(1, "Tom")
        assertEquals(listOf("app.chat1"), next("Tom"))
        assertEquals(listOf("Tom"), next("Tom"))
        assertEquals(listOf("app.chat from its start", "Tom"), next("Tom"))
    }

    @Test fun theScreenOfACallStays() {
        messenger("Mia", "Tom")
        app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION
        tap("Mia")
        visit()
        assertEquals(listOf("Mia"), tap("Mia"))
    }

    @Test fun twoTapsInARowAreOne() {
        messenger("Mia", "Tom")
        controller.windowFocusChanged(true)
        val mia = home.apps.shortcuts(home.apps["app.chat"]!!)[0]
        repeat(3) { home.door.open(mia) }
        assertEquals(listOf("Mia"), asked())
    }

    @Test fun whatIsGoneLeadsToTheAppAtOnce() {
        messenger("Mia", "Tom")
        LauncherAppsWithShortcuts.gone += "Mia"
        assertEquals(listOf("app.chat"), tap("Mia"))
        assertEquals("Chat couldn’t open “Mia”", ShadowToast.getTextOfLatestToast())
    }

    /** Two people can have the same name, so that alone only counts if nothing else works. */
    @Test fun aNameIsOnlyAHint() {
        messenger("Mia", "Tom") { if (it == "Mia") "7" else "8" }
        wrote(1, "Mia")
        controller.windowFocusChanged(true)
        assertEquals(listOf("7"), tap("Mia"))
        pass(1000)
        assertEquals(listOf("app.chat1"), asked())
        visit()
        pass(30_000)
        assertEquals("what stayed shut isn’t waited for again", listOf("app.chat1"), tap("Mia"))
        pass(1000)
        assertEquals(listOf("7"), asked())
        pass(1000)
        assertEquals(listOf("app.chat"), asked())
    }

    /** Some chats stay shut, but Messenger has links as well. */
    @Test fun messengerKnowsItsChatsByNumber() {
        val info = Shadow.newInstanceOf(LauncherActivityInfo::class.java)
        Shadow.extract<FakeInfo>(info).name = "com.facebook.orca"
        shadowOf(app.getSystemService(LauncherApps::class.java)).addActivity(Process.myUserHandle(), info)
        home.apps.reload()
        controller.windowFocusChanged(true)
        fun ask(id: String): List<String> {
            home.door.open(Quick("com.facebook.orca", id, "Mia", true) { null })
            return asked()
        }
        val mia = "ONE_TO_ONE:10000123:10000456"
        assertEquals(listOf(mia), ask(mia))
        pass(1000)
        assertEquals(listOf("fb-messenger://user/10000123"), asked())
        visit()
        pass(30_000)
        assertEquals("at once, now that it is known to stay shut", listOf("fb-messenger://user/10000123"), ask(mia))
        val group = "GROUP:20000789"
        assertEquals(listOf(group), ask(group))
        pass(1000)
        assertEquals(listOf("fb-messenger://groupthreadfbid/20000789"), asked())
        visit()
        assertEquals("led elsewhere", listOf("fb-messenger://user/20000789"), ask(group))
        // Without a number there is only the app.
        assertEquals(listOf("mia"), ask("mia"))
        pass(1000)
        assertEquals(listOf("com.facebook.orca"), asked())
    }

    /** Things an app does without showing anything must not bring it to the front. */
    @Test fun onlyChatsAreLookedAfter() {
        tidy()
        offer("app.browser", "New tab", "Nobody", people = false)
        controller.windowFocusChanged(true)
        hold("Browser")
        press("New tab")
        pass(20_000)
        assertEquals(listOf("New tab"), asked())
    }

    @Test fun chatsOnTheHomeScreenAndInTheSearchOpenTheSameWay() {
        messenger("Mia", "Tom")
        wrote(1, "Mia")
        val page = items() + Item("shortcut", 0, 5, 1, 1, text = "My Mia", app = "app.chat", shortcut = "Mia") + Item("shortcut", 1, 5, 1, 1, text = "Tom", app = "app.chat", shortcut = "Tom") +
            Item("shortcut", 2, 5, 1, 1, text = "Left", app = "app.chat", shortcut = "Left")
        store().save(saved().run { copy(pages = listOf(pages[0].copy(items = page))) }, null)
        controller.destroy()
        launch()
        press("My Mia")
        assertEquals(listOf("app.chat1"), asked())
        press("Tom")
        assertEquals(listOf("Tom"), asked())
        press("Left")
        assertEquals(emptyList<String>(), asked())
        assertEquals("Couldn’t open that app", ShadowToast.getTextOfLatestToast())
        visit()
        up()
        (find { it is EditText } as EditText).setText("chat")
        until("what it offers") { find(find { it is Drawer }!!) { it is TextView && it.text.toString() == "Mia" } != null }
        pass(30_000)
        centre(find(find { it is Drawer }!!) { it is TextView && it.text.toString() == "Mia" }!!).let { (x, y) -> touch(x, y) }
        assertEquals(listOf("app.chat1"), asked())
    }
}
