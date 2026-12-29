package com.magmaslime.promptlauncher

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.random.Random
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Nothing on [page] overlaps or sticks out. */
fun assertSound(page: Page) = page.items.forEach { assertTrue("$it", page.copy(items = page.items - it).fits(it)) }

class LayoutTest {
    private val known = setOf("a", "b", "c", "d")

    private fun layout(items: String) =
        JSONObject("""{"theme":{},"pages":[{"cols":4,"rows":4,"items":[$items]}],"dock":["a"],"gestures":{"swipeUp":"drawer"}}""")

    @Test fun roundTrip() {
        val start = Preset.build(known.associateWith { it }, null, listOf("a", "b"), emptyList())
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
        assertSound(page)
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

    @Test fun readingLeavesTheTextAlone() {
        val json = layout("""{"type":"countdown","format":"soon","x":0,"y":0,"w":2,"h":2},{"type":"widget","widget":5,"x":2,"y":0,"w":2,"h":2},{"type":"widget","widget":5,"x":2,"y":2,"w":2,"h":2}""")
        val before = json.toString()
        val p = Layout.parse(json, known)
        assertEquals(before, json.toString())
        assertEquals(listOf(null, null), p.layout.pages[0].items.map { it.format })
        assertEquals(2, p.problems.size) // no date, and the same widget twice
    }

    @Test fun photosTakeTurnsInAKnownWay() {
        for (good in listOf("20", "5", "week", "month", "300 all", "month all")) {
            val p = Layout.parse(layout("""{"type":"photo","format":"$good","x":0,"y":0,"w":2,"h":2}"""), known)
            assertEquals(good, p.layout.pages[0].items[0].format)
            assertEquals(emptyList<String>(), p.problems)
        }
        for (bad in listOf("0", "year", "all", "week  all", "2000", "' OR 1=1")) {
            val p = Layout.parse(layout("""{"type":"photo","format":"$bad","x":0,"y":0,"w":2,"h":2}"""), known)
            assertNull(bad, p.layout.pages[0].items[0].format)
            assertEquals(1, p.problems.size)
        }
    }

    @Test fun sortsAppsByWhatTheyAreFor() {
        for ((id, name, kind) in listOf(Triple("jp.co.recruit.hotpepper.gourmet", "ホットペッパー", "Work & study"), Triple("com.duolingo", "Duolingo", "Work & study"), Triple("com.duosecurity.duomobile", "Duo Mobile", "Tools"), Triple("org.freeotp", "FreeOTP", "Money")))
            assertEquals(id, kind, Categories.of(id, name, -1))
    }

    @Test fun findsLayoutInChatReply() {
        val reply = "Sure {here} you go:\n```json\n" + layout("""{"type":"text","text":"a } brace \" {","x":0,"y":0,"w":2,"h":1}""") + "\n```\nMoved it."
        assertTrue(LayoutReader.find(reply)!!.has("pages"))
        assertNull(LayoutReader.find("no layout {} here"))
        assertNull(LayoutReader.find("{ never closed"))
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
        assertTrue(a.message.contains("didn’t fit"))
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
        val today = LocalDate.of(2026, 12, 22)
        for ((date, days) in listOf(null to 10L, "2026-12-22" to 0L, "2026-12-23" to 1L, "2027-1-1" to 10L, "2027-02-30" to 70L, "2020-01-01" to 0L))
            assertEquals(date, days, CountdownTile.days(date, today))
    }

    @Test fun stacksSurviveSaving() {
        val l = Layout(
            Theme(tint = "#FF6EA8FF"), listOf(Page(4, 6, listOf(Item("stack", 0, 0, 2, 2, cards = listOf("weather", "rings")), Item("countdown", 2, 0, 2, 2, format = "2027-03-31")))),
            emptyList(), mapOf("swipeUp" to "drawer", "swipeDown" to "ask", "doubleTap" to "lock"),
        )
        val back = Layout.parse(l.toJson(), null)
        assertEquals(emptyList<String>(), back.problems)
        assertEquals(l, back.layout)
    }

    @Test fun agendaPicksWhatIsNext() {
        val now = LocalDateTime.of(2026, 12, 22, 12, 0)
        fun e(t: String, day: Int, from: Int, day2: Int, to: Int, all: Boolean = false) =
            Event(t, "", LocalDateTime.of(2026, 12, day, from, 0), LocalDateTime.of(2026, 12, day2, to, 0), all, 0)
        val trip = e("trip", 21, 0, 24, 0, true)
        val found = Agenda.coming(listOf(e("over", 22, 9, 22, 10), e("now", 22, 11, 22, 13), trip, e("later", 25, 9, 25, 10), e("far", 31, 9, 31, 10)), now)
        assertEquals(listOf("trip" to 22, "now" to 22, "later" to 25), found.map { it.second.title to it.first.dayOfMonth })
        assertTrue("the end of an all-day event is not part of it", !trip.on(LocalDate.of(2026, 12, 24)))
    }

    /** Whatever is installed: nothing twice, nothing on top of something else, and the apps used most lie loose. */
    @Test fun aNewPhoneGetsAFinishedScreen() {
        val mine = listOf("com.whatsapp", "com.ichi2.anki", "com.substack.app", "com.medium.reader", "com.anthropic.claude", "com.brave.browser", "com.facebook.orca", "dialer", "jp.a", "jp.b", "x", "y")
        val r = Random(3)
        val some = List(200) { mine.filter { r.nextBoolean() }.toSet() } + listOf(emptySet(), mine.toSet())
        for (apps in some) {
            val ranked = mine.shuffled(r)
            val l = Preset.build(apps.associateWith { it }, "dialer".takeIf { it in apps }, listOf("x", "y").filter { it in apps }, ranked)
            assertEquals(l, Layout.parse(l.toJson(), apps).also { assertEquals(emptyList<String>(), it.problems) }.layout)
            val all = l.dock + l.pages.flatMap { p -> p.items.flatMap { listOfNotNull(it.app) + it.apps } }
            assertEquals("$apps", all.distinct(), all)
            val loose = l.pages[1].items.mapNotNull { it.app }
            assertEquals(loose.sortedBy { ranked.indexOf(it) }, loose)
        }
        val l = Preset.build(mine.associateWith { it }, "dialer", listOf("x", "y"), listOf("com.medium.reader", "com.whatsapp"))
        assertEquals(listOf("dialer", "com.facebook.orca", "com.brave.browser"), l.dock)
        assertEquals(listOf("com.medium.reader", "com.whatsapp", "com.anthropic.claude", "com.ichi2.anki"), l.pages[1].items.mapNotNull { it.app })
        assertEquals(listOf("com.substack.app"), l.pages[1].items.single { it.text == "Everyday" }.apps)
        assertEquals(listOf("jp.a", "jp.b"), l.pages[1].items.single { it.text == "Japan" }.apps)
        assertEquals("every cell is used", 28, l.pages[2].items.sumOf { it.w * it.h })
        assertEquals("a phone that has none of them", listOf("dialer", "x", "y"), Preset.build(listOf("dialer", "x", "y", "z").associateWith { it }, "dialer", listOf("x", "y"), emptyList()).dock)
    }
}
