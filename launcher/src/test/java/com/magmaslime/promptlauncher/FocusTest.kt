package com.magmaslime.promptlauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class FocusTest {
    private fun at(s: String) = LocalDateTime.parse(s) // 2026-12-21 is a Monday

    @Test fun nightsRunIntoTheNextMorning() {
        val night = Focus.Plan(true, 22 * 60, 6 * 60, setOf(5))
        assertNull(night.running(at("2026-12-25T21:59")))
        assertEquals(0, night.running(at("2026-12-25T22:00")))
        assertEquals(7 * 60, night.running(at("2026-12-26T05:00")))
        assertNull(night.running(at("2026-12-26T06:00")))
        assertNull("that is Thursday's night", night.running(at("2026-12-25T05:00")))
        assertNull(night.copy(on = false).running(at("2026-12-25T23:00")))
        // Sunday into Monday crosses the end of the week.
        assertEquals(120, night.copy(days = setOf(7)).running(at("2026-12-21T00:00")))
    }

    @Test fun theLatestToBeginWins() {
        val plans = mapOf("work" to Focus.Plan(true, 540, 1380, (1..7).toSet()), "night" to Focus.Plan(true, 1320, 360, (1..7).toSet()))
        assertEquals("", Focus.due(plans, at("2026-12-22T08:00")))
        assertEquals("work", Focus.due(plans, at("2026-12-22T21:59")))
        assertEquals("night", Focus.due(plans, at("2026-12-22T22:30")))
    }

    @Test fun plansSurviveSavingAndNonsense() {
        val p = Focus.Plan(true, 60, 120, setOf(2, 4))
        assertEquals(p, Focus.plans(JSONObject().put("night", JSONObject(p.toJson().toString())))["night"])
        val odd = Focus.plans(JSONObject("""{"night":{"on":true,"from":9999,"days":[0,12]}}""")).getValue("night")
        assertEquals(1439, odd.from)
        assertEquals((1..7).toSet(), odd.days)
    }

    @Test fun firstScreensAreValid() {
        val names = listOf("com.ichi2.anki", "com.anthropic.claude", "com.sec.android.app.clockpackage", "com.spotify.music", "com.discord").associateWith { it }
        val everyday = Preset.build(names, null, emptyList(), emptyList())
        for (m in Focus.MODES) {
            val l = Focus.first(m.id, everyday, names, listOf("com.discord"))
            assertTrue(m.id, Layout.parse(l.toJson(), names.keys).problems.isEmpty())
            assertEquals(everyday.dock, l.dock)
        }
    }

    @Test fun smoothnessVerdicts() {
        fun ms(n: Int, vararg v: Double) = (0 until n).map { (v[it % v.size] * 1e6).toLong() }
        val good = Smooth.report(ms(300, 8.33), 2, 300, 120f, 120f)!!
        assertEquals("Smooth", good.verdict)
        assertEquals(120, good.fps)
        assertTrue(Smooth.report(ms(300, 16.7), 0, 300, 60f, 120f)!!.verdict.startsWith("Screen is at 60"))
        assertTrue(Smooth.report(ms(300, 16.67), 0, 300, 120f, 120f)!!.verdict.startsWith("The phone limits"))
        val bad = Smooth.report(ms(300, 8.33, 8.33, 25.0), 90, 300, 120f, 120f)!!
        assertEquals("Dropping frames", bad.verdict)
        assertEquals(40, bad.dropped)
        assertEquals(25, bad.worst)
        // Heavy work on every frame is the launcher's fault, not a limit.
        assertEquals("Dropping frames", Smooth.report(ms(300, 16.67), 280, 300, 120f, 120f)!!.verdict)
        assertNull(Smooth.report(ms(5, 8.33), 0, 5, 120f, 120f))
    }
}
