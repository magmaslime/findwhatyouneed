package com.magmaslime.promptlauncher

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LayoutTest {
    private val known = setOf("a", "b", "c", "d")

    private fun layout(items: String) =
        JSONObject("""{"theme":{},"pages":[{"cols":4,"rows":4,"items":[$items]}],"dock":["a"],"gestures":{"swipeUp":"drawer"}}""")

    @Test fun roundTrip() {
        val start = Preset.build(known.associateWith { it }, listOf("a", "b"))
        val back = Layout.parse(start.toJson(), known)
        assertEquals(emptyList<String>(), back.problems)
        assertEquals(start, back.layout)
    }

    @Test fun repairsAndReportsBadItems() {
        val p = Layout.parse(
            layout(
                """{"type":"app","app":"a","x":0,"y":0,"w":1,"h":1},
                   {"type":"app","app":"b","x":0,"y":0,"w":1,"h":1},
                   {"type":"app","app":"nope","x":2,"y":0,"w":1,"h":1},
                   {"type":"clock","x":3,"y":3,"w":4,"h":1,"color":"red"},
                   {"type":"stocks","x":0,"y":0,"w":1,"h":1}""",
            ),
            known,
        )
        val page = p.layout.pages[0]
        assertEquals(listOf("a", "b", null), page.items.map { it.app })
        page.items.forEachIndexed { i, it -> assertTrue(page.fits(it, ignore = i)) }
        assertEquals(5, p.problems.size) // overlap, unknown app, colour, outside, type
    }

    @Test fun sortsJapaneseApps() {
        for ((id, name) in listOf("jp.ne.paypay.android.app" to "PayPay", "com.kouzoh.mercari" to "メルカリ", "jp.x" to "ｶﾗｵｹ", "com.nttdocomo.keitai.payment" to "d払い"))
            assertTrue(id, Preset.isJapanese(id, name))
        for ((id, name) in listOf("com.taobao.taobao" to "淘宝", "air.com.amateral.hitblow" to "Hit＆Blow", "com.whatsapp" to "WhatsApp"))
            assertTrue(id, !Preset.isJapanese(id, name))
    }

    @Test fun garbageStillDraws() {
        assertEquals(1, Layout.parse(JSONObject(), known).layout.pages.size)
        val p = Layout.parse(JSONObject("""{"pages":["x",{"cols":999,"rows":-4,"items":[1,{}]}],"dock":7,"theme":null}"""), known)
        assertEquals(12, p.layout.pages[0].cols)
        assertEquals(3, p.layout.pages[0].rows)
    }

    @Test fun findsLayoutInChatReply() {
        val reply = "Sure {here} you go:\n```json\n" + layout("""{"type":"text","text":"a } brace \" {","x":0,"y":0,"w":2,"h":1}""") + "\n```\nMoved it."
        assertTrue(Layout.extractJson(reply)!!.has("pages"))
        assertNull(Layout.extractJson("no layout {} here"))
        assertNull(Layout.extractJson("{ never closed"))
    }

    // ---- the API client against a local stand-in server

    private val sent = mutableListOf<JSONObject>()

    private fun withServer(vararg replies: Pair<Int, JSONObject>, test: (ClaudeClient) -> Unit) {
        val server = MockWebServer()
        replies.forEach { (code, body) -> server.enqueue(MockResponse().setResponseCode(code).setBody(body.toString())) }
        server.start()
        try {
            test(ClaudeClient("key", "claude-opus-5-6", server.url("/").toString()))
        } finally {
            server.shutdown()
        }
        repeat(server.requestCount) {
            val r = server.takeRequest()
            assertEquals("key", r.getHeader("x-api-key"))
            sent += JSONObject(r.body.readUtf8())
        }
    }

    private fun call(items: String) = 200 to JSONObject().put("stop_reason", "tool_use").put(
        "content",
        JSONArray().put(JSONObject().put("type", "thinking").put("thinking", "").put("signature", "s")).put(
            JSONObject().put("type", "tool_use").put("id", "t1").put("name", "set_layout")
                .put("input", JSONObject().put("summary", "Moved.").put("layout", layout(items))),
        ),
    )

    private val good = """{"type":"app","app":"a","x":1,"y":1,"w":1,"h":1}"""
    private val bad = """{"type":"app","app":"zzz","x":1,"y":1,"w":1,"h":1}"""

    @Test fun appliesAnswer() {
        withServer(call(good)) {
            val a = it.ask("hi", known)
            assertEquals("Moved.", a.message)
            assertEquals("a", a.layout!!.pages[0].items[0].app)
        }
        assertEquals("default", sent[0].getString("fallbacks"))
    }

    @Test fun sendsProblemsBackToClaude() {
        withServer(call(bad), call(good)) {
            assertEquals("a", it.ask("hi", known).layout!!.pages[0].items[0].app)
        }
        val m = sent[1].getJSONArray("messages")
        assertEquals(3, m.length())
        assertEquals("s", m.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature"))
        val result = m.getJSONObject(2).getJSONArray("content").getJSONObject(0)
        assertEquals("t1", result.getString("tool_use_id"))
        assertTrue(result.getString("content").contains("zzz"))
    }

    @Test fun givesUpWithARepairedLayout() = withServer(call("$good,$bad"), call("$good,$bad"), call("$good,$bad")) {
        val a = it.ask("hi", known)
        assertEquals(1, a.layout!!.pages[0].items.size)
        assertTrue(a.message.contains("didn't fit"))
    }

    @Test fun plainAnswerChangesNothing() = withServer(
        200 to JSONObject("""{"stop_reason":"end_turn","content":[{"type":"text","text":"No weather, sorry."}]}"""),
    ) {
        val a = it.ask("hi", known)
        assertNull(a.layout)
        assertEquals("No weather, sorry.", a.message)
    }

    @Test fun errorsAreReadable() {
        for ((reply, words) in listOf(
            (401 to JSONObject("""{"error":{"message":"invalid"}}""")) to "API key",
            (400 to JSONObject("""{"error":{"message":"credit balance is too low"}}""")) to "credit balance",
            (200 to JSONObject("""{"stop_reason":"refusal","content":[]}""")) to "declined",
        )) withServer(reply) {
            try {
                it.ask("hi", known)
                fail("no error")
            } catch (e: ClaudeError) {
                assertTrue(e.message, e.message!!.contains(words))
            }
        }
    }

    @Test fun sums() {
        assertEquals("14", Calc.solve("2+3*4"))
        assertEquals("-9", Calc.solve("-3^2"))
        assertEquals("0.3", Calc.solve("0.1 + 0.2"))
        assertEquals("1500", Calc.solve("(1,000+500)×1="))
        assertEquals("30", Calc.solve("200*15%"))
        for (no in listOf("7-", "2048", "1/0", "7-eleven", "(1+2", "1..2+3", "")) assertNull(no, Calc.solve(no))
    }

    @Test fun screenTimeAddsUp() {
        val e = listOf(Triple(1, "a", 0L), Triple(1, "b", 100L), Triple(2, "a", 110L), Triple(16, "", 150L), Triple(1, "a", 400L))
        assertEquals(mapOf("a" to 200L, "b" to 50L), Usage.spent(e, 500))
    }

    @Test fun countsDays() {
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 22, 23, 59, 0) }
        assertEquals(10, CountdownTile.days(null, now))
        assertEquals(0, CountdownTile.days("2026-12-22", now))
        assertEquals(1, CountdownTile.days("2026-12-23", now))
        assertEquals(0, CountdownTile.days("2020-01-01", now))
    }

    @Test fun stacksSurviveSaving() {
        val l = Preset.arrange(Layout(Theme(tint = "#FF6EA8FF"), listOf(Page(4, 6, emptyList())), emptyList(), mapOf("swipeUp" to "drawer", "swipeDown" to "ask", "doubleTap" to "lock")), emptyList())
        val back = Layout.parse(l.toJson(), null)
        assertEquals(emptyList<String>(), back.problems)
        assertEquals(l, back.layout)
        assertEquals("weather", l.pages[2].items[0].type)
    }

    @Test fun agendaPicksWhatIsNext() {
        val now = java.time.LocalDateTime.of(2026, 12, 22, 12, 0)
        fun e(t: String, day: Int, from: Int, day2: Int, to: Int, all: Boolean = false) =
            Event(t, "", java.time.LocalDateTime.of(2026, 12, day, from, 0), java.time.LocalDateTime.of(2026, 12, day2, to, 0), all, 0)
        val trip = e("trip", 21, 0, 24, 0, true)
        val found = Agenda.coming(listOf(e("over", 22, 9, 22, 10), e("now", 22, 11, 22, 13), trip, e("later", 25, 9, 25, 10), e("far", 31, 9, 31, 10)), now)
        assertEquals(listOf("trip" to 22, "now" to 22, "later" to 25), found.map { it.second.title to it.first.dayOfMonth })
        assertTrue("the end of an all-day event is not part of it", !trip.on(java.time.LocalDate.of(2026, 12, 24)))
    }

    @Test fun arrangeKeepsEverythingChosen() {
        val apps = ('a'..'l').map { "$it" }
        val first = Page(4, 6, listOf(Item("hero", 0, 0, 4, 2)))
        val second = Page(4, 6, listOf(Item("weather", 0, 0, 2, 2), Item("rings", 2, 0, 2, 2)) +
            apps.mapIndexed { i, a -> Item("app", i % 4, 2 + i / 4, 1, 1, app = a) } + Item("folder", 0, 5, 1, 1, text = "Japan", apps = listOf("x", "y")))
        val third = Page(4, 6, listOf(Item("widget", 0, 0, 4, 2, widget = 7), Item("photo", 0, 2, 2, 2, text = "content://x"), Item("photo", 2, 2, 2, 2)))
        val old = Layout(Theme(), listOf(first, second, third), listOf("p"), emptyMap())
        val new = Preset.arrange(old, listOf("f", "b"))
        assertEquals(first, new.pages[0])
        assertEquals("calendar", new.pages[1].items[0].type)
        assertEquals(listOf("f", "b", "a", "c"), new.pages[1].items.mapNotNull { it.app })
        assertEquals(listOf("Everyday", "Japan"), new.pages[1].items.filter { it.w == 2 }.map { it.text })
        assertEquals(Edit.apps(old).toSet(), Edit.apps(new).toSet())
        val rest = new.pages.drop(2).flatMap { it.items }
        assertEquals(7, rest.single { it.type == "widget" }.widget)
        assertEquals("content://x", rest.single { it.type == "photo" }.text)
        for (p in new.pages) p.items.forEachIndexed { i, it -> assertTrue("$it", p.fits(it, i)) }
        assertEquals("a second time changes nothing", new, Preset.arrange(new, listOf("f", "b")))
    }

    @Test fun fillKeepsWhatWasPicked() {
        val page = Page(4, 6, emptyList())
        fun with(vararg i: Item) = Layout(Theme(), listOf(page, page, page.copy(items = i.toList())), emptyList(), emptyMap())
        // The phone's third page: nothing picked by hand, so it is replaced.
        val full = Preset.fill(with(Item("stack", 0, 0, 2, 2, cards = listOf("weather", "countdown")), Item("controls", 0, 2, 4, 1))).pages[2]
        assertEquals("every cell is used", 28, full.items.sumOf { it.w * it.h })
        full.items.forEachIndexed { i, it -> assertTrue(full.fits(it, i)) }
        val widget = Item("widget", 0, 3, 4, 2, widget = 5)
        val kept = Preset.fill(with(widget)).pages[2]
        assertEquals(widget, kept.items[0])
        assertTrue(kept.items.size > 2)
        kept.items.forEachIndexed { i, it -> assertTrue(kept.fits(it, i)) }
        assertEquals("2027-03-31", Preset.fill(with(Item("countdown", 0, 0, 2, 2, format = "2027-03-31"))).pages[2].items.single { it.type == "countdown" }.format)
    }
}
