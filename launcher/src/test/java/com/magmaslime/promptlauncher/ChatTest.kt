package com.magmaslime.promptlauncher

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.net.Uri
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** Looking into a chat without opening it. */
class ChatTest : MessengerTest() {
    private val peek get() = find { it is Peek && it.parent != null } as Peek?

    /** The words in the open chat from top to bottom, without what is written around them. */
    private fun said(): List<String> = texts(peek!!).filter { it.javaClass.simpleName == "Snug" }.map { it.text.toString() }

    private fun texts(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun holdOn(what: String) = centre(described(what)!!).let { (x, y) -> touch(x, y, hold = 700) }

    private fun nothingWasOpened() {
        assertNull("something was opened", shadowOf(app).nextStartedActivity)
        assertEquals("something was started", emptyList<String>(), LauncherAppsWithShortcuts.started)
    }

    @Test fun aTapLooksIntoAChatWithoutOpeningIt() {
        tidy()
        offer("app.chat", "Mia", "Tom", "Hiking club", "Grandma and grandpa")
        listen()
        heard()
        post("app.chat", 1) {
            lists(
                Triple("Mia", "Did you get home all right?", 190), Triple(null, "Yes! Just missed the last train though", 188), Triple(null, "Walked the rest 😅", 188),
                Triple("Mia", "Oh no", 42), Triple("Mia", "Are you coming tonight? We could get ramen first, the new place by the station is open now.", 3), Triple("Mia", "🍜🍜", 2),
            )
        }
        post("app.chat", 2) { lists(Triple("Tom", "I’ll bring the map", 45), group = "Hiking club") }
        hold("Chat")
        faces()
        press("Mia: 🍜🍜")
        faces()
        assertEquals(listOf("Did you get home all right?", "Yes! Just missed the last train though", "Walked the rest 😅", "Oh no", "Are you coming tonight? We could get ramen first, the new place by the station is open now.", "🍜🍜"), said())
        for (words in listOf("Mia", "Not marked as read", "From your notifications. The rest is in Chat")) assertNotNull("missing: $words", text(words))
        shot("24-chat")
        nothingWasOpened()
        assertEquals("it still waits", 2, listener.activeNotifications.size)
        fun side(words: String) = text(words)!!.inWindow()
        assertTrue("what was written here is on the right", side("Walked the rest 😅").left > window.width / 3f && side("Oh no").right < window.width / 2f)
        assertNull("the menu is out of sight", described("App Info"))

        // One step back is the menu, and another one home.
        back()
        assertNull("the chat is still open", peek)
        assertNotNull(described("Hiking club: Tom: I’ll bring the map"))
        assertNotNull(described("App Info"))
        press("Hiking club: Tom: I’ll bring the map")
        assertEquals(listOf("I’ll bring the map"), said())
        assertNotNull("who wrote it", text("Tom"))
        // So is a tap beside it.
        touch(window.width / 2f, peek!!.inWindow().top - 60)
        assertNull(peek)
        assertNotNull(home.showing)
        back()
        assertNull(home.showing)
        nothingWasOpened()
    }

    @Test fun aChatIsOpenedOrClearedFromThere() {
        tidy()
        listen()
        chat("app.chat", 1, 2, "Mia", "Are you there?")
        chat("app.chat", 2, 9, "Tom", "Call me")
        heard()
        hold("Chat")
        press("Mia: Are you there?")
        press("Clear")
        assertNull(peek)
        assertNotNull("back in the menu", home.showing)
        assertNull("it is off the list", described("Mia: Are you there?"))
        assertEquals(listOf("app.chat"), listener.activeNotifications.map { it.packageName })
        nothingWasOpened()
        press("Tom: Call me")
        press("Open")
        assertNull(home.showing)
        assertEquals("app.chat2", shadowOf(app).nextStartedActivity.`package`)
        assertEquals("counts as opening the app", "app.chat", store().opens().last().app)
    }

    /** A tap, a hold, and the finger that held moving on. */
    @Test fun aFingerThatHeldDoesNothingElse() {
        tidy()
        listen()
        chat("app.chat", 1, 2, "Mia", "Are you there?")
        heard()
        hold("Chat")
        val (x, y) = centre(described("Mia: Are you there?")!!)
        drag(x to y, x + window.width * 0.45f to y, hold = 700)
        assertNotNull("holding it looks in as well", peek)
        assertEquals("it was swiped away", 1, listener.activeNotifications.size)
        back()
        assertEquals(0f, described("Mia: Are you there?")!!.translationX)
        nothingWasOpened()
    }

    @Test fun peopleAreLookedIntoByHolding() {
        tidy()
        offer("app.chat", "Mia", "Tom", "Hiking club", "Grandma and grandpa")
        listen()
        heard()
        post("app.chat", 1) { lists(Triple("Mia", "First", 30)) }
        // Whoever has read or cleared it can still look at it.
        drop("app.chat", 1)
        post("app.chat", 1) { lists(Triple("Mia", "Second", 20)) }
        post("app.chat", 2) { lists(Triple("Tom", "Over there", 10)) }
        drop("app.chat", 2)
        hold("Chat")
        faces()
        holdOn("Mia")
        assertEquals(listOf("First", "Second"), said())
        assertNotNull(text("Not marked as read"))
        back()
        // While someone waits for an answer, a tap doesn't tell them either.
        press("Mia")
        assertEquals(listOf("First", "Second"), said())
        nothingWasOpened()
        press("Clear")
        assertEquals(0, listener.activeNotifications.size)
        holdOn("Tom")
        faces()
        assertEquals(listOf("Over there"), said())
        assertNotNull(text("Nothing new"))
        assertNull("there is nothing to clear", described("Clear"))
        back()
        holdOn("Grandma and grandpa")
        faces()
        shot("24-chat-nothing")
        assertEquals(emptyList<String>(), said())
        nothingWasOpened()
        press("Open")
        assertEquals(listOf("Grandma and grandpa"), LauncherAppsWithShortcuts.started)
        assertNull(home.showing)
        // A tap goes there at once, as before.
        hold("Chat")
        press("Tom")
        assertEquals("Tom", LauncherAppsWithShortcuts.started.last())
    }

    /** It grows out of what was touched, and has all its corners on the way. */
    @Test fun aChatGrowsOutOfItsRow() {
        tidy()
        listen()
        heard()
        post("app.chat", 1) { lists(Triple("Mia", "Hi", 5), Triple(null, "Hello!", 4), Triple("Mia", "Good to see you", 3)) }
        post("app.chat", 2) { lists(Triple("Tom", "I’ll bring the map", 45)) }
        hold("Chat")
        for (name in listOf("Mia: Good to see you", "Tom: I’ll bring the map")) {
            val row = described(name)!!.inWindow()
            press(name)
            val card = peek!!.getChildAt(0)
            val shape = Outline()
            val seen = Rect()
            for (i in 0..10) {
                peek!!.grow(i / 10f)
                card.outlineProvider.getOutline(card, shape)
                assertTrue(shape.getRect(seen))
                assertTrue("$name is cut off at $i: $seen", seen.left >= 0 && seen.top >= 0 && seen.right <= card.width && seen.bottom <= card.height)
                if (i == 0) assertEquals("$name begins elsewhere", row.bottom, card.inWindow().top + seen.bottom, 2f)
                if (i == 10) assertEquals(Rect(0, 0, card.width, card.height), seen)
            }
            back()
        }
    }

    /** What an app lists is how things are now: what was taken back or changed goes, and what came before stays. */
    @Test fun aChatIsPutTogetherFromItsNotifications() {
        listen()
        heard()
        fun lines() = Chats[Chats.key("app.chat", "Mia")]!!.lines.map { (it.who ?: "I") + ": " + it.text }
        post("app.chat", 1) { lists(Triple("Mia", "One", 50), Triple("Mia", "Tow", 40)) }
        post("app.chat", 1) { lists(Triple("Mia", "One", 50), Triple("Mia", "Two", 40), Triple("Mia", "Oops", 39)) }
        assertEquals(listOf("Mia: One", "Mia: Two", "Mia: Oops"), lines())
        post("app.chat", 1) { lists(Triple("Mia", "Two", 40), Triple(null, "Three", 30)) }
        assertEquals(listOf("Mia: One", "Mia: Two", "I: Three"), lines())
        drop("app.chat", 1)
        post("app.chat", 1) { lists(Triple("Mia", "Four", 1)) }
        assertEquals(listOf("Mia: One", "Mia: Two", "I: Three", "Mia: Four"), lines())
        // It doesn't go on forever.
        for (i in 1..70) post("app.chat", 1) { lists(Triple("Mia", "Number $i", -i)) }
        assertEquals(50, lines().size)
        assertEquals("Mia: Number 70", lines().last())
        for (i in 1..60) post("app.mail", i) { lists(Triple("Somebody $i", "Hello", 1)) }
        assertNull("the quietest chat makes room", Chats[Chats.key("app.chat", "Mia")])
        // Nothing stays once the launcher may no longer listen.
        listener.onListenerDisconnected()
        assertNull(Chats[Chats.key("app.mail", "Somebody 60")])
    }

    /** Not every messenger lists its chats. Some post each line by itself. */
    @Test fun messengersThatTellOneLineAtATime() {
        tidy()
        listen()
        heard()
        val now = System.currentTimeMillis()
        fun line(number: Int, who: String, words: String, ago: Int) = post("app.chat", number) {
            setCategory(Notification.CATEGORY_MESSAGE).setContentTitle(who).setContentText(words).setWhen(now - ago * minute)
        }
        line(1, "Mia", "Are you up?", 9)
        line(1, "Mia", "Are you up?", 9)
        line(2, "Mia", "I’m outside", 4)
        line(3, "Tom", "Hi", 2)
        line(1, "Mia", "Are you up?", 9)
        // Some pile up what was said, and leave out the oldest at some point.
        fun piled(words: String, ago: Int): List<String> {
            line(4, "Anna", words, ago)
            return Chats[Chats.key("app.chat", "Anna")]!!.lines.map { it.text }
        }
        assertEquals(listOf("One"), piled("One", 8))
        assertEquals(listOf("One", "Two"), piled("One\nTwo", 7))
        assertEquals(listOf("One", "Two", "Three\nFour"), piled("One\nTwo\nThree\nFour", 6))
        assertEquals(listOf("One", "Two", "Three\nFour"), piled("One\nTwo\nThree\nFour", 5))
        assertEquals(listOf("One", "Two", "Three\nFour", "Five"), piled("Two\nThree\nFour\nFive", 4))
        assertEquals("the same words much later are new", listOf("Three\nFour", "Five", "Five"), piled("Five", 1).takeLast(3))
        drop("app.chat", 4)
        hold("Chat")
        assertNotNull("one row for a chat, with its newest line", described("Mia: I’m outside"))
        assertNull(described("Mia: Are you up?"))
        press("Mia: I’m outside")
        assertEquals(listOf("Are you up?", "I’m outside"), said())
        line(5, "Mia", "Hello??", 0)
        assertEquals(listOf("Are you up?", "I’m outside", "Hello??"), said())
        back()
        press("Mia: Hello??")
        press("Clear")
        assertEquals("all of that chat", listOf(3), listener.activeNotifications.map { it.id })
        nothingWasOpened()
    }

    /** Some only say which chat it is from. And one that can't be read doesn't hide the others. */
    @Test fun messengersThatTellLittle() {
        tidy()
        listen()
        waits("app.chat", 1) { setContentTitle("Broken") }.extras = null
        waits("app.chat", 2) { setShortcutId("mia").setContentTitle("Mia").setContentText("Hello") }
        heard()
        hold("Chat")
        press("Mia: Hello")
        assertEquals(listOf("Hello"), said())
        nothingWasOpened()
    }

    @Test fun lettersAndNewsOpenAsBefore() {
        tidy()
        listen()
        waits("app.chat", 1) { setContentTitle("Your story").setContentText("3 people liked it") }
        waits("app.mail", 1) {
            setCategory(Notification.CATEGORY_EMAIL).setContentTitle("The library").setContentText("A book is waiting for you")
            style = Notification.BigTextStyle().bigText("A book is waiting for you\nPlease come by until Friday. We are open from ten to six.")
        }
        heard()
        hold("Talk")
        holdOn("The library: A book is waiting for you\nPlease come by until Friday. We are open from ten to six.")
        assertEquals("all of it can be read", 1, said().size)
        assertNotNull("whose it is", text("Mail"))
        assertNull(text("Not marked as read"))
        shot("24-letter")
        nothingWasOpened()
        back()
        press("Your story: 3 people liked it")
        assertEquals("app.chat1", shadowOf(app).nextStartedActivity.`package`)
        assertNull(home.showing)
        assertNull("only chats are remembered", Chats[Chats.key("app.chat", "Your story")])
    }

    @Test fun whatComesInMeanwhileIsAdded() {
        tidy(ink = "#1C1C1E")
        backdrop = Color.WHITE
        listen()
        heard()
        val picture = File(app.cacheDir, "sent.png").apply { outputStream().use { face("Lake").let { b -> Bitmap.createScaledBitmap(b, 400, 300, true) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val long = (1..14).map { Triple(if (it % 5 == 0) null else if (it % 3 == 0) "Anna" else "Tom", "Line $it, which goes on for a little while so that it needs some room", 60 - it) }
        post("app.chat", 2) { lists(*long.toTypedArray(), group = "Hiking club") }
        hold("Chat")
        press("Hiking club: Tom: Line 14, which goes on for a little while so that it needs some room")
        faces()
        fun bottom(words: String) = text(words)!!.inWindow().bottom
        val floor = bottom(long.last().second)
        assertTrue("it begins at the newest", floor < described("Open")!!.inWindow().top)
        val now = System.currentTimeMillis()
        post("app.chat", 2) {
            setContentIntent(way("app.chat3")).lists(*long.toTypedArray(), Triple("Анна", "Маргааш өглөө уулзъя, үүр цайхад", 1), group = "Hiking club")
            (style as Notification.MessagingStyle).addMessage(Notification.MessagingStyle.Message("Photo", now, android.app.Person.Builder().setName("Анна").build()).setData("image/png", Uri.fromFile(picture)))
        }
        until("the picture") { find(peek!!) { it is ImageView && it.contentDescription == "Photo" } != null }
        settle()
        assertEquals("Маргааш өглөө уулзъя, үүр цайхад", said().last())
        assertTrue("it stays at the newest", find(peek!!) { it.contentDescription == "Photo" }!!.inWindow().bottom <= described("Open")!!.inWindow().top)
        shot("24-chat-group")
        // Further up is what came before.
        val (x, y) = centre(peek!!)
        touch(x, y - 200, x, y + 500)
        touch(x, y - 200, x, y + 500)
        touch(x, y - 200, x, y + 500)
        shot("24-chat-top")
        assertNotNull(peek)
        nothingWasOpened()
        // The menu has heard of it as well, and goes where the newest one leads.
        back()
        press("Hiking club: Анна: Photo")
        press("Open")
        assertEquals("app.chat3", shadowOf(app).nextStartedActivity.`package`)
    }

    @Test fun timesAreNamedTheWayPeopleSayThem() {
        tidy()
        listen()
        heard()
        val today = LocalDate.now()
        fun at(day: LocalDate, hour: Int) = day.atTime(LocalTime.of(hour, 5)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        post("app.chat", 1) {
            val mia = android.app.Person.Builder().setName("Mia").build()
            style = Notification.MessagingStyle(android.app.Person.Builder().setName("Me").build())
                .addMessage("a", at(today.minusDays(40), 9), mia).addMessage("b", at(today.minusDays(3), 9), mia).addMessage("c", at(today.minusDays(3), 9) + 5 * minute, mia)
                .addMessage("d", at(today.minusDays(3), 14), mia).addMessage("e", at(today.minusDays(1), 23), mia).addMessage("f", at(today, 0), mia)
        }
        hold("Chat")
        press("Mia: f")
        val day = today.minusDays(3).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        val times = texts(peek!!).map { it.text.toString() }.filter { ":05" in it }
        assertEquals(5, times.size)
        assertTrue("$times", times[1].startsWith("$day ") && times[2].startsWith("$day ") && times[3].startsWith("Yesterday ") && times[4].startsWith("Today "))
        assertFalse("$times", times[0].startsWith("$day "))
    }
}
