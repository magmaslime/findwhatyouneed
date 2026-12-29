package com.magmaslime.promptlauncher

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowChoreographer
import org.xmlpull.v1.XmlPullParserFactory

/** Settings, focus, backup and what else opens from there. */
class SettingsTest : HomeTest() {
    @Test fun focusHasItsOwnScreen() {
        relaunchCalm()
        val everyday = saved()
        more("Focus")
        press("Night")
        settle()
        assertEquals("night", store().mode)
        assertTrue(saved().theme.grayscale)
        assertNotNull(described("Focus: Night"))
        shot("17-night")
        // Changes stay with the screen they were made on, and so does undo.
        val changed = saved().let { it.copy(gestures = it.gestures + ("doubleTap" to "lock")) }
        store().save(changed, saved())
        press("Focus: Night")
        shot("17-focus")
        press("Everyday")
        settle()
        assertEquals(everyday, saved())
        assertEquals(changed, store().layoutOf("night"))
        controller.destroy()

        // All day, every day: the clock brings it on, a choice by hand holds, and turning it off ends it.
        store().plans = store().plans + ("night" to Focus.Plan(true, 0, 0, (1..7).toSet()))
        launch()
        assertEquals("night", store().mode)
        assertEquals(changed, saved())
        press("Focus: Night")
        press("Everyday")
        controller.destroy()
        launch()
        assertEquals("", store().mode)
        store().plans = store().plans + ("night" to Focus.Plan(false, 0, 0, (1..7).toSet()))
        store().switchTo("night") { error("already there") }
        controller.destroy()
        launch()
        assertEquals("", store().mode)
        assertEquals(everyday, saved())
    }

    @Test fun backupComesBack() {
        val widget = Item("widget", 0, 0, 1, 1, widget = 7)
        val mine = saved().let { l -> l.copy(pages = l.pages + Page(4, 6, listOf(widget, Item("text", 0, 1, 4, 1, text = "日本 “hi”")))) }
        store().save(mine, null)
        store().hidden = setOf("app.chess")
        store().apiKeyForTest("sk-secret")
        controller.destroy()
        launch()
        val file = File.createTempFile("backup", ".json")
        val uri = Uri.fromFile(file)
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { file.outputStream() }
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
        fun answer(row: String) {
            more("Settings")
            tap(row)
            val asked = shadowOf(home).nextStartedActivityForResult
            shadowOf(home).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri))
            repeat(20) { Thread.sleep(20); settle() }
        }
        answer("Back up")
        assertTrue(file.length() > 100)
        assertTrue("secret" !in file.readText())

        controller.destroy()
        app.getSharedPreferences("launcher", 0).edit().clear().commit()
        store().save(crowded().copy(dock = listOf("app.maps")), null)
        launch()
        answer("Restore a backup")
        val dialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        // A widget number from before can't be trusted.
        assertTrue(shadowOf(dialog).message.toString().contains("1 apps or widgets"))
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle()
        assertEquals(mine.copy(pages = mine.pages.map { p -> p.copy(items = p.items - widget) }), saved())
        assertEquals(setOf("app.chess"), store().hidden)
        // Undo goes back to before.
        assertEquals(listOf("app.maps"), store().undo()!!.dock)

        file.writeText("{\"hello\":1}")
        assertNull(Backup.read(file.readText(), emptySet()) { null })
    }

    private fun Store.apiKeyForTest(k: String) = app.getSharedPreferences("launcher", 0).edit().putString("key", k).commit()

    /** Presses a row that may be scrolled out of sight. */
    private fun tap(row: String) {
        described(row)!!.performClick()
        settle()
    }

    @Test fun smoothnessCheckMeasures() {
        relaunchCalm()
        more("Settings")
        // The meter asks for every frame, so frames must take time here as they do on a phone.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        tap("Smoothness check")
        val meter = find { it is Meter } as Meter
        fun run(ms: Int, step: Long) = repeat(ms / step.toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step)) }
        run(8000, 16)
        // Frames came every 16 ms, and it has to say so.
        assertTrue("${meter.report?.fps}", meter.report!!.fps in 58..64)
        assertEquals("Smooth", meter.report!!.verdict)
        assertNotNull(text(meter.report!!.verdict))
        shot("18-smooth")
        press("Close")
        assertNull(find { it is Meter })
    }

    @Test fun powerUseIsShown() {
        more("Settings")
        tap("Power use")
        assertNotNull(text("Processor time"))
        shot("18-power")
    }

    @Test fun settingsChangeTheScreen() {
        more("Settings")
        shot("10-settings")
        val before = saved().pages
        press("Less Rows")
        assertEquals(before.map { it.rows - 1 }, saved().pages.take(before.size).map { it.rows })
        press("Names under icons")
        press("Names under icons")
        press("More Columns")
        press("More Rows")
        press("Less Columns")
        assertEquals("trying out grids moved things for good", before, saved().pages)
        press("More Columns")
        assertEquals(5, saved().pages[0].cols)
        press("Names under icons")
        assertEquals(false, saved().theme.labels)
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        shot("10-five-columns")
    }

    @Test fun readsIconPacks() {
        val xml = XmlPullParserFactory.newInstance().newPullParser()
        xml.setInput("""<resources><iconback img1="b"/><item component="ComponentInfo{a.b/a.b.Main}" drawable="one"/>
            <item component="ComponentInfo{c.d/.Main}" drawable="two"/><item component=":BROWSER" drawable="x"/></resources>""".reader())
        assertEquals(mapOf("a.b/a.b.Main" to "one", "c.d/c.d.Main" to "two"), IconPack.read(xml))
    }

    @Test fun sheetsArePulledDown() {
        weather("Tokyo", 1, answer(LocalDateTime.now(), 1, wet = 2..4), here = true)
        relaunchCalm()
        tapWeather()
        fun sheet() = find { it is Sheet } as Sheet?
        fun on(name: String) = text(name)!!.let { v -> IntArray(2).also(v::getLocationInWindow).let { 200f to it[1] + v.height / 2f } }
        val panel = (sheet()!!.getChildAt(0) as ViewGroup)
        val (x, y) = on("Next 24 hours")
        // A little is not enough, and it comes back up.
        drag(x to y, x to y + 120f, before = { assertTrue("it doesn't follow the finger", panel.translationY > 40) })
        assertNotNull(sheet())
        assertEquals(0f, panel.translationY)
        // Sideways it's the hours that move.
        val strip = find { it is HorizontalScrollView && it.isShown }!!
        drag(900f to y + 200, 200f to y + 220)
        assertTrue(strip.scrollX > 0)
        assertEquals(0f, panel.translationY)
        // Scrolled down, pulling scrolls back up instead.
        val body = panel.getChildAt(2)
        drag(x to y + 700, x to y - 100)
        val low = body.scrollY
        assertTrue(low > 0)
        drag(x to 1300f, x to 1400f)
        assertTrue(body.scrollY < low)
        assertNotNull(sheet())
        // By its top it can always be pulled.
        body.scrollTo(0, 400)
        val top = on("Tokyo")
        drag(top, top.first to top.second + 1200)
        assertNull("still there", sheet())
        tapWeather()
        assertNotNull(sheet())
        drag(on("Next 24 hours"), x to window.height - 50f)
        assertNull(sheet())
        // Tapping beside it still closes it.
        tapWeather()
        touch(window.width / 2f, 60f)
        assertNull(sheet())
    }
}
