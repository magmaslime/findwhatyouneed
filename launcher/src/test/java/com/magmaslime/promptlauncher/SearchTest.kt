package com.magmaslime.promptlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SearchTest {
    private val apps = listOf(
        "com.instagram.android" to "Instagram", "com.google.android.apps.maps" to "Maps", "jp.co.jorudan.nrkj" to "乗換案内", "com.ichi2.anki" to "AnkiDroid",
        "com.google.android.youtube" to "YouTube", "com.google.android.apps.youtube.music" to "YouTube Music", "jp.naver.line.android" to "LINE", "com.kouzoh.mercari" to "メルカリ",
        "com.sec.android.app.clockpackage" to "Clock", "com.revolut.revolut" to "Revolut", "com.whatsapp" to "WhatsApp", "com.nintendo.zara" to "とけいアプリ", "com.clash.royale" to "Clash Royale",
    ).map { Search.Entry(it.first, it.second) }

    private fun find(q: String, often: Map<String, Int> = emptyMap(), picks: Map<String, String> = emptyMap()) = Search.rank(q, apps, often, picks)

    @Test fun namesWordsAndInitials() {
        assertEquals("com.instagram.android", find("ins").first())
        assertEquals("com.ichi2.anki", find("droid").first())
        assertEquals("com.google.android.apps.youtube.music", find("yo mu").first())
        assertEquals("com.google.android.apps.youtube.music", find("ym").first())
        assertEquals("com.whatsapp", find("whats").first())
    }

    @Test fun smallMistakes() {
        assertEquals("com.instagram.android", find("isntagram").first())
        assertEquals("com.revolut.revolut", find("revlout").first())
        assertEquals("com.whatsapp", find("watsap").first())
        assertTrue(find("qqqq").isEmpty())
    }

    @Test fun japaneseInAnyScript() {
        assertEquals("com.kouzoh.mercari", find("merukari").first())
        assertEquals("com.kouzoh.mercari", find("めるかり").first())
        assertEquals("com.nintendo.zara", find("tokei").first())
        assertEquals("chattokyou", Search.romaji(Search.plain("チャットキョウ")))
    }

    @Test fun purposes() {
        assertTrue("jp.co.jorudan.nrkj" in find("train"))
        assertEquals("com.revolut.revolut", find("bank").first())
        assertEquals("com.sec.android.app.clockpackage", find("alarm").first())
    }

    @Test fun habitsDecide() {
        assertEquals("com.google.android.apps.youtube.music", find("y", often = mapOf("com.google.android.apps.youtube.music" to 0, "com.google.android.youtube" to 5)).first())
        assertEquals("com.clash.royale", find("cl", picks = mapOf("cl" to "com.clash.royale")).first())
    }

    @Test fun answers() {
        val now = ZonedDateTime.of(2026, 12, 22, 20, 0, 0, 0, ZoneId.of("Asia/Tokyo"))
        fun a(q: String) = Search.answer(q, now)?.text
        assertEquals("144", a("12*12"))
        assertEquals("3.107 mi", a("5 km"))
        assertEquals("68°F", a("20c"))
        assertEquals("2.205 lb", a("1 kg to lb"))
        assertNull(a("5 km to kg"))
        assertNull(a("clock"))
        val t = Search.answer("time in ulaanbaatar", now)!!
        assertTrue(t.text, t.text.startsWith("7:00"))
        assertEquals("In Mongolia", Search.answer("mongolia time", now)!!.note)
        assertNull(a("screen time"))
    }

    @Test fun settings() {
        fun s(q: String) = Search.SETTINGS.filter { Search.fits(q, it.name, it.words) }.map { it.name }
        assertTrue("Wi-Fi" in s("wifi"))
        assertTrue("Wi-Fi" in s("wi-fi"))
        assertTrue("Bluetooth" in s("blue"))
    }
}
