package com.magmaslime.promptlauncher

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.media.AudioManager
import android.net.Uri
import android.os.Process
import android.view.View
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowToast

/** Getting into a chat, also if its messenger doesn't do its part. */
class DoorTest : MessengerTest() {
    /** Goes there from the menu of the messenger, which has done nothing so far after this. */
    private fun tap(name: String): List<String> {
        hold("Chat")
        centre(described(name)!!).let { (x, y) -> touch(x, y) }
        assertNull(home.showing)
        return asked()
    }

    /** Something hides home for so long, and is gone again. */
    private fun hidden(ms: Long = 2000) {
        controller.pause().stop()
        pass(ms)
        controller.restart().resume()
        settle()
    }

    /** Goes there, and someone comes back from it. */
    private fun visit(name: String) = tap(name).also { hidden() }

    private val nothing = emptyList<String>()

    private fun said() = ShadowToast.getTextOfLatestToast()

    /** The launcher has started anew. */
    private fun again() {
        controller.destroy()
        launch()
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

    /** The one app whose links are known. */
    private val real = "com.facebook.orca"

    private fun realMessenger(vararg ids: String) {
        val info = Shadow.newInstanceOf(LauncherActivityInfo::class.java)
        Shadow.extract<FakeInfo>(info).name = real
        shadowOf(app.getSystemService(LauncherApps::class.java)).addActivity(Process.myUserHandle(), info)
        home.apps.reload()
        offer(real, *ids.map { "Friend ${it.filter(Char::isLetterOrDigit)}" }.toTypedArray()) { name -> ids.first { name == "Friend ${it.filter(Char::isLetterOrDigit)}" } }
    }

    private fun ask(id: String): List<String> {
        home.door.open(home.apps.shortcuts(home.apps[real]!!).first { it.id == id })
        return asked()
    }

    /** What is tried next, if that comes soon. */
    private fun then(): List<String> {
        repeat(15) {
            pass(100)
            asked().let { if (it.isNotEmpty()) return it }
        }
        return nothing
    }

    @Test fun aChatOpensTheWayItsLastNotificationDid() {
        messenger("Mia", "Tom", "Anna")
        wrote(1, "Mia")
        wrote(2, "Tom")
        assertEquals(listOf("app.chat1"), visit("Mia"))
        assertEquals("counts as opening the app", "app.chat", store().opens().last().app)
        assertEquals(listOf("app.chat2"), visit("Tom"))
        assertEquals("nobody wrote", listOf("Anna"), visit("Anna"))
        wrote(3, "Mia")
        assertEquals(listOf("app.chat3"), visit("Mia"))
        // Messengers can take a way back.
        pass(30_000)
        way("app.chat3").cancel()
        assertEquals(listOf("Mia"), visit("Mia"))
    }

    @Test fun aWayThatLeadsElsewhereIsNotTaken() {
        messenger("Mia", "Tom")
        // Some apps lead all their notifications to what came last.
        wrote(1, "Mia", "app.chat.last")
        wrote(2, "Tom", "app.chat.last")
        assertEquals(listOf("Mia"), visit("Mia"))
        assertEquals(listOf("app.chat.last"), visit("Tom"))
        // And a missed call leads to the calls.
        post("app.chat", 3) { setShortcutId("Mia").setCategory("missed_call").setContentTitle("Mia").setContentText("Missed call") }
        drop("app.chat", 3)
        assertEquals(listOf("Mia"), visit("Mia"))
    }

    @Test fun ifNothingComesTheNextWayIsTaken() {
        messenger("Mia", "Tom")
        wrote(1, "Mia")
        assertEquals(listOf("app.chat1"), tap("Mia"))
        assertNull(said())
        assertEquals(listOf("Mia"), then())
        assertEquals("Chat didn’t open the chat. Trying another way…", said())
        assertEquals(listOf("Mia in a window of its own"), then())
        assertEquals(listOf("app.chat from its start", "Mia"), then())
        assertEquals(listOf("app.chat"), then())
        assertEquals("Chat couldn’t open “Mia”", said())
        hidden()
        assertFalse("still to be read in the app", shadowOf(ShadowToast.getLatestToast()).isCancelled)
        pass(30_000)
        assertEquals("nothing more", nothing, asked())
        assertEquals("nobody waits for what doesn’t work", listOf("app.chat"), visit("Mia"))
        // Until the app offers it anew.
        pass(30_000)
        Thread.sleep(5)
        offer("app.chat", "Mia", "Tom")
        assertEquals(listOf("Mia"), visit("Mia"))
    }

    /** A messenger that does nothing can look like this from home. */
    @Test fun nothingHasManyFaces() {
        messenger("Mia", "Tom")
        val other = listOf("Mia in a window of its own")
        tap("Mia")
        hidden(400)
        assertEquals("a screen that closes itself", other, then())
        hidden()
        pass(30_000)
        assertEquals(nothing, asked())
        assertEquals("nobody waits for that twice", other, visit("Mia"))

        again()
        tap("Mia")
        controller.pause()
        pass(5500)
        assertEquals(nothing, asked())
        assertEquals("something that can’t be seen stays in front", other, then())
        pass(2500)
        assertEquals(nothing, asked())
        assertEquals("by now the app has started", listOf("app.chat from its start", "Mia"), then())
        controller.stop()
        pass(2000)
        controller.restart().resume()
        settle()

        again()
        tap("Mia")
        controller.pause()
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        controller.resume()
        assertEquals("it asks for home", other, then())
        hidden()

        again()
        tap("Mia")
        controller.pause()
        pass(100)
        controller.resume()
        assertEquals("it comes and goes before anyone can see it", other, then())

        again()
        controller.topActivityResumed(false)
        tap("Mia")
        pass(1000)
        assertEquals(nothing, asked())
        controller.topActivityResumed(true)
        assertEquals("home is only late to hear that it is in use again", other, then())
    }

    @Test fun whatCameIsLeftAlone() {
        messenger("Mia", "Tom", "Anna", "Ben")
        visit("Mia")
        pass(30_000)
        assertEquals(nothing, asked())
        // An app that has to start first takes a while, and even more of it until home is told to stop.
        tap("Tom")
        controller.pause()
        pass(5000)
        home.root.dispatchWindowVisibilityChanged(View.GONE)
        pass(10_000)
        controller.stop()
        home.root.dispatchWindowVisibilityChanged(View.VISIBLE)
        controller.restart().resume()
        pass(30_000)
        assertEquals(nothing, asked())
        // Nor does anything follow someone who went home at once.
        tap("Anna")
        controller.pause().stop()
        pass(300)
        controller.restart()
        controller.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        controller.resume()
        pass(30_000)
        assertEquals(nothing, asked())
        // A bubble doesn't hide home.
        tap("Ben")
        controller.topActivityResumed(false)
        pass(30_000)
        assertEquals(nothing, asked())
    }

    /** Android only takes an app that was once started with the same wish to the front as it was left. Nobody asks twice for a chat that they are in. */
    @Test fun askingAgainAtOnceTakesAnotherWay() {
        messenger("Mia", "Tom")
        assertEquals(listOf("Mia"), visit("Mia"))
        assertEquals(listOf("app.chat from its start", "Mia"), visit("Mia"))
        assertEquals(listOf("Mia in a window of its own"), visit("Mia"))
        assertEquals(listOf("app.chat"), visit("Mia"))
        assertEquals("Chat couldn’t open “Mia”", said())
        assertEquals("all over again", listOf("app.chat from its start", "Mia"), visit("Mia"))
        assertEquals(listOf("Tom"), visit("Tom"))
        assertEquals("nothing of that is for every time", listOf("Mia"), visit("Mia"))
        pass(30_000)
        wrote(1, "Tom")
        assertEquals(listOf("app.chat1"), visit("Tom"))
        assertEquals(listOf("Tom"), visit("Tom"))
        assertEquals(listOf("app.chat from its start", "Tom"), visit("Tom"))
    }

    @Test fun askingAgainForWhatClosedItselfTakesAnotherWay() {
        messenger("Mia", "Tom") { if (it == "Mia") "7" else "8" }
        wrote(1, "Mia")
        tap("Mia")
        hidden(1000)
        pass(3000)
        assertEquals("someone may have gone back", nothing, asked())
        assertEquals("but nobody asks again then", listOf("7 in a window of its own"), visit("Mia"))
        assertEquals(listOf("app.chat1"), visit("Mia"))
        pass(30_000)
        assertEquals(listOf("app.chat1"), visit("Mia"))
    }

    @Test fun whoStaysForAWhileWasInTheRightPlace() {
        messenger("Mia", "Tom")
        repeat(3) {
            assertEquals(listOf("Mia"), tap("Mia"))
            hidden(15_000)
        }
    }

    @Test fun theScreenOfACallStays() {
        messenger("Mia", "Tom")
        app.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION
        visit("Mia")
        assertEquals(listOf("Mia"), visit("Mia"))
    }

    @Test fun twoTapsInARowAreOne() {
        messenger("Mia", "Tom")
        val mia = home.apps.shortcuts(home.apps["app.chat"]!!)[0]
        repeat(3) { home.door.open(mia) }
        assertEquals(listOf("Mia"), asked())
    }

    @Test fun whatIsGoneLeadsToTheAppAtOnce() {
        messenger("Mia", "Tom")
        LauncherAppsWithShortcuts.gone += "Mia"
        assertEquals(listOf("app.chat"), visit("Mia"))
        assertEquals("Chat couldn’t open “Mia”", said())
    }

    /** Two people can have the same name, so that alone only counts if nothing else works. */
    @Test fun aNameIsOnlyAHint() {
        messenger("Mia", "Tom") { if (it == "Mia") "7" else "8" }
        wrote(1, "Mia")
        assertEquals(listOf("7"), tap("Mia"))
        assertEquals(listOf("7 in a window of its own"), then())
        assertEquals(listOf("app.chat1"), then())
        hidden()
        pass(30_000)
        assertEquals("what stayed shut isn’t waited for again", listOf("app.chat1"), visit("Mia"))
    }

    @Test fun whatOpenedOneChatIsTriedFirstForTheNext() {
        messenger("Mia", "Tom") { if (it == "Mia") "7" else "8" }
        wrote(1, "Tom")
        tap("Mia")
        repeat(2) { then() }
        hidden()
        tap("Tom")
        assertEquals("first to see what it asks for, then as always", listOf("8"), then())
        assertEquals("before the name", listOf("app.chat from its start", "8"), then())
    }

    /** Messenger has links to its chats, by a number. The one that all its chats have is the number of whoever uses the phone. */
    @Test fun messengerKnowsItsChatsByNumber() {
        val (mia, tom, club) = listOf("ONE_TO_ONE:10000999:10000123", "ONE_TO_ONE:10000999:10000456", "GROUP:20000789")
        realMessenger(mia, tom, club, "someone")
        assertEquals(listOf(mia), ask(mia))
        assertEquals(listOf("$mia in a window of its own"), then())
        assertEquals(listOf("fb-messenger://user/10000123"), then())
        assertEquals(listOf("https://m.me/10000123"), then())
        assertEquals(listOf("fb-messenger://groupthreadfbid/10000123"), then())
        assertEquals(listOf("$real from its start", mia), then())
        hidden()
        ask(club)
        then()
        assertEquals("what did it last", listOf("$real from its start", club), then())
        assertEquals(listOf("$club in a window of its own"), then())
        assertEquals("surely a group", listOf("fb-messenger://groupthreadfbid/20000789"), then())
        hidden()
        pass(30_000)
        assertEquals("remembered", listOf("fb-messenger://groupthreadfbid/20000789"), ask(club))
        hidden()
        assertEquals("but it led elsewhere", listOf(real), ask(club))
        hidden()
        // Without a number there is no link.
        ask("someone")
        repeat(3) { then() }
        assertEquals(listOf(real), then())
    }

    /** Where one chat stays shut, the others show how their app opens them. */
    @Test fun othersShowHowItIsDone() {
        val (mia, tom, ben) = listOf("ONE_TO_ONE:10000999:10000123", "ONE_TO_ONE:10000999:10000456", "ONE_TO_ONE:10000999:10000789")
        realMessenger(mia, tom, ben)
        ask(mia)
        repeat(6) { then() }
        hidden()
        pass(30_000)
        assertEquals("nothing helped", listOf(real), ask(mia))
        hidden()
        LauncherAppsWithShortcuts.links[real] = "fb-messenger://thread/?key="
        assertEquals(listOf("fb-messenger://thread/?key=$tom"), ask(tom))
        hidden()
        assertEquals("that could be different for everyone", listOf(real), ask(mia))
        hidden()
        ask(ben)
        hidden()
        assertEquals(listOf("fb-messenger://thread/?key=$mia"), ask(mia))
        hidden()
        // That is remembered without anyone's number.
        assertFalse(Regex("\\d{5,}") in store().likes.toString())
        again()
        LauncherAppsWithShortcuts.links.clear()
        assertEquals(listOf(mia), ask(mia))
        then()
        assertEquals(listOf("fb-messenger://thread/?key=$mia"), then())
    }

    /** What an app asks for is asked for by the launcher then, which may do more than the app. */
    @Test fun whatIsCopiedStaysInItsApp() {
        val (mia, tom) = listOf("ONE_TO_ONE:10000999:10000123", "ONE_TO_ONE:10000999:10000456")
        realMessenger(mia, tom)
        fun tried(link: String): Intent? {
            store().likes = mapOf(real to link)
            again()
            ask(mia)
            repeat(2) { pass(1000) }
            return shadowOf(app).nextStartedActivity.takeIf { "thread" in it.dataString.orEmpty() }.also { asked() }
        }
        val plain = tried("intent://thread/<id>#Intent;scheme=content;launchFlags=0x1000c3;end")!!
        assertEquals("content://thread/$mia", plain.dataString)
        assertEquals(real, plain.`package`)
        assertEquals("nobody is let in to what only the launcher may read", Intent.FLAG_ACTIVITY_NEW_TASK, plain.flags)
        assertNull("not for others", tried("intent://thread/<id>#Intent;scheme=tel;component=app.phone/.Call;end"))
        assertNull(tried("intent://thread/<id>#Intent;scheme=tel;SEL;component=app.phone/.Call;end")!!.selector)
    }

    /** Things an app does without showing anything must not bring it to the front. */
    @Test fun onlyChatsAreLookedAfter() {
        tidy()
        offer("app.browser", "New tab", "Nobody", people = false)
        hold("Browser")
        press("New tab")
        pass(30_000)
        assertEquals(listOf("New tab"), asked())
    }

    @Test fun whoHasToFindOutWhyGetsAReport() {
        messenger("Mia Wong", "Tom") { if (it == "Tom") "ONE_TO_ONE:10000999:10000456" else "ONE_TO_ONE:10000999:10000123" }
        fun offered(): Boolean {
            hold("Chat")
            return (described("Didn’t Open? Copy a Report") != null).also { back() }
        }
        visit("Tom")
        assertFalse("all is well", offered())
        pass(30_000)
        tap("Mia Wong")
        then()
        hidden()
        assertTrue(offered())
        hold("Chat")
        press("Didn’t Open? Copy a Report")
        val text = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertEquals("Copied. Paste it into your chat with Claude.", said())
        for (part in listOf("app.chat", "ONE_TO_ONE:A8:", "OFFER", "nothing FRONT", "WINDOW", "arrived GONE", "home GONE", "asks for go")) assertTrue("$part in\n$text", part in text)
        val asks = Report(home).run {
            ask(Quick("app.chat", "1", "Анна B", true) { null })
            words(Intent("chat Анна B", Uri.parse("chat://with/%D0%90%D0%BD%D0%BD%D0%B0%20B/123456?text=Hello&to=7")).putExtra("words", "Hello you").putExtra("word", "Hello").putExtra("kind", "ONE_TO_ONE").putExtra("number", 654321L).putExtra("new", true))
        }
        assertEquals(setOf("chat", "NAME", "chat://with/NAME/A6?text&to", "0x0", "new=true", "number=B6", "word=text", "words=text", "kind=ONE_TO_ONE"), asks.split(" ").map { it.trim('{', '}') }.toSet())
        // Nobody who reads it learns who that is.
        for (secret in listOf("Mia", "Wong", "Tom", "10000123", "10000456", "10000999")) assertFalse("$secret in\n$text", secret in text)
        asked()
        pass(600_000)
        assertFalse("long ago", offered())
    }

    @Test fun chatsOnTheHomeScreenAndInTheSearchOpenTheSameWay() {
        messenger("Mia", "Tom")
        wrote(1, "Mia")
        val page = items() + Item("shortcut", 0, 5, 1, 1, text = "My Mia", app = "app.chat", shortcut = "Mia") + Item("shortcut", 1, 5, 1, 1, text = "Tom", app = "app.chat", shortcut = "Tom") +
            Item("shortcut", 2, 5, 1, 1, text = "Left", app = "app.chat", shortcut = "Left")
        store().save(saved().run { copy(pages = listOf(pages[0].copy(items = page))) }, null)
        again()
        fun go(name: String): List<String> {
            centre(described(name)!!).let { (x, y) -> touch(x, y) }
            return asked().also { hidden() }
        }
        assertEquals(listOf("app.chat1"), go("My Mia"))
        assertEquals(listOf("Tom"), go("Tom"))
        press("Left")
        assertEquals(nothing, asked())
        assertEquals("Couldn’t open that app", said())
        up()
        (find { it is EditText } as EditText).setText("chat")
        until("what it offers") { find(find { it is Drawer }!!) { it is TextView && it.text.toString() == "Mia" } != null }
        pass(30_000)
        centre(find(find { it is Drawer }!!) { it is TextView && it.text.toString() == "Mia" }!!).let { (x, y) -> touch(x, y) }
        assertEquals(listOf("app.chat1"), asked())
        assertNotNull(home)
    }
}
