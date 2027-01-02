package com.magmaslime.promptlauncher

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Process
import android.view.View
import android.widget.EditText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/** The launcher’s own widgets, except the weather. */
class WidgetsTest : HomeTest() {
    @Test fun newWidgetsStacksAndBigFolders() {
        val all = names.map { "app.${it.lowercase()}" }
        val start = Layout(
            Theme(iconShape = "rounded", labels = false),
            listOf(Page(4, 6, listOf(Item("stack", 0, 0, 2, 2, cards = listOf("weather", "calendar")), Item("rings", 2, 0, 2, 2), Item("folder", 0, 2, 1, 1, text = "Big", apps = all), Item("countdown", 2, 2, 2, 2), Item("breathe", 2, 4, 2, 2))), Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2)))),
            emptyList(), mapOf("swipeUp" to "drawer"),
        )
        store().save(start, null)
        controller.destroy()
        launch()
        val stack = find { it is StackView } as StackView
        val (x, y) = centre(stack)
        touch(x, y + 60, x, y - 160)
        assertEquals(1, stack.current)
        assertNull("the drawer stays shut", described("Suggestions")?.takeIf { it.isShown && find { v -> v is EditText } != null })
        touch(x, y - 60, x, y + 160)
        assertEquals(0, stack.current)

        val (fx, fy) = icon("Big")
        touch(fx, fy, hold = 700)
        press("Big Folder")
        assertEquals(2, items().single { it.type == "folder" }.w)
        shot("14-stack")
        press("Camera")
        assertEquals("app.camera", store().opens().last().app)

        touch(window.width * 0.9f, fy, window.width * 0.1f, fy)
        shot("14-today")
        press("Calendar")
        assertNotNull(shadowOf(home).lastRequestedPermission)
    }

    /** Answers like the phone's calendar storage. */
    class FakeCalendar : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, what: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
            val c = MatrixCursor(what)
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now()
            fun add(title: String, place: String?, day: Long, from: Int, to: Int, colour: Int) {
                fun ms(h: Int) = today.plusDays(day).atTime(h, 30).atZone(zone).toInstant().toEpochMilli()
                c.addRow(arrayOf(title, place, ms(from), ms(to), 0, colour))
            }
            val utc = today.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            add("Design review with everybody", "Shibuya", 0, 22, 23, 0x0A84FF)
            add("Dentist", null, 1, 10, 11, 0x30D158)
            add("Gym", "Ebisu", 1, 18, 19, 0xFF9F0A)
            c.addRow(arrayOf("Christmas", null, utc, utc + 86_400_000, 1, 0xFF453A))
            return c
        }
        override fun getType(u: Uri) = null
        override fun insert(u: Uri, v: ContentValues?) = null
        override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    private fun calendarScreens(name: String) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        ShadowContentResolver.registerProviderInternal("com.android.calendar", FakeCalendar())
        weather("Tokyo", 1)
        val first = Layout(Theme(iconShape = "rounded", labels = false, text = "#FFFFFF"), listOf(Page(4, 6, listOf(Item("weather", 0, 0, 2, 2), Item("calendar", 2, 0, 2, 2), Item("calendar", 0, 2, 4, 4))), Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2), Item("screentime", 0, 2, 2, 2), Item("countdown", 2, 2, 2, 2), Item("controls", 0, 4, 4, 1)))), listOf("app.phone"), emptyMap())
        store().save(first, null)
        controller.destroy()
        launch()
        fun draw() = window.draw(Canvas(Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)))
        // Cards ask for events when they are drawn.
        repeat(50) { if (Agenda.events.isEmpty()) { draw(); Thread.sleep(20); settle() } }
        draw()
        assertEquals(4, Agenda.events.size)
        assertTrue(described("Calendar")!!.let { v -> find(v) { it is CalendarTile }!!.contentDescription.contains("Design review") })
        shot("$name-sizes")
        goRight()
        settle()
        shot("$name-today")
    }

    @Test fun calendarShowsEvents() = calendarScreens("15-day")

    @Test @Config(qualifiers = "+night") fun calendarAtNight() = calendarScreens("15-night")

    /** Notes down where words are drawn. */
    private class Watching(b: Bitmap) : Canvas(b) {
        val words = mutableListOf<Pair<String, RectF>>()
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            val ink = Rect().also { paint.getTextBounds(text, 0, text.length, it) }
            val before = when (paint.textAlign!!) {
                Paint.Align.LEFT -> 0f
                Paint.Align.CENTER -> paint.measureText(text) / 2
                Paint.Align.RIGHT -> paint.measureText(text)
            }
            if (!ink.isEmpty) words += text to RectF(ink).apply { offset(x - before, y) }
            super.drawText(text, x, y, paint)
        }
    }

    /** Weather and events to show. */
    private fun plenty() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        ShadowContentResolver.registerProviderInternal("com.android.calendar", FakeCalendar())
        weather("Sagamihara", 1, answer(LocalDateTime.now(), 1, wet = 2..4), here = true)
        launch()
        Weather.refresh(home)
        Agenda.wake()
        Agenda.refresh(home)
        until("weather and events") { Agenda.loaded && Weather.now != null }
    }

    @Test fun wordsKeepTheirPlaceAtEverySize() {
        plenty()
        assertEquals(4, Agenda.events.size)
        val wrong = mutableListOf<String>()
        fun check(view: View, w: Int, h: Int) {
            view.measure(View.MeasureSpec.makeMeasureSpec(home.dp(w), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(home.dp(h), View.MeasureSpec.EXACTLY))
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            val drawn = Watching(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)).also(view::draw).words
            val what = "${view.javaClass.simpleName} of $w by $h"
            val card = RectF(-1f, -1f, view.width + 1f, view.height + 1f)
            for ((words, at) in drawn) if (!card.contains(at)) wrong += "$what: “$words” leaves the card"
            for ((i, a) in drawn.withIndex()) for (b in drawn.drop(i + 1)) if (RectF.intersects(a.second, b.second)) wrong += "$what: “${a.first}” runs into “${b.first}”"
        }
        val sides = 48..360 step 24
        for (w in sides) for (h in sides) {
            for (view in listOf(WeatherTile(home), CalendarTile(home, Color.RED), BriefCard(home), PhotoTile(home, null, "20", 0), PhotoTile(home, "content://nothing", "20", 0), MusicCard(home, true) {})) check(view, w, h)
        }
        for (s in sides) for (view in listOf(RingsTile(home), CountdownTile(home, "The longest name for a day", null))) check(view, s, s)
        assertEquals("", wrong.joinToString("\n"))
    }

    /** By the corner of a thing any size can be had. */
    @Test fun everythingCanHaveAnySize() {
        plenty()
        for (id in ids.take(5)) store().opened(id)
        controller.pause().stop().start().resume()
        home.edit(true)
        Thread.sleep(300) // ranking happens on its own thread
        settle()
        val cw = home.dp(95)
        val ch = home.dp(92)
        for (type in Layout.TYPES - "app" - "shortcut" - "widget") {
            val sheet = Bitmap.createBitmap(10 * cw, 10 * ch, Bitmap.Config.ARGB_8888)
            val c = Canvas(sheet)
            c.drawColor(0xFF7A8CA5.toInt())
            for (w in 1..4) for (h in 1..4) {
                if (type in setOf("folder", "analog", "rings", "screentime", "breathe", "countdown") && w != h) continue
                if (type == "folder" && w > 2) continue
                val v = home.blocks.build(Item(type, 0, 0, w, h, text = if (type == "text") "Hello there" else if (type == "countdown") "Summer holidays" else if (type == "folder") "Talk" else null, apps = ids.take(7), cards = listOf("weather", "calendar")))
                home.root.addView(v)
                v.measure(View.MeasureSpec.makeMeasureSpec(w * cw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h * ch, View.MeasureSpec.EXACTLY))
                v.layout(0, 0, w * cw, h * ch)
                c.save()
                c.translate(listOf(0, 1, 3, 6)[w - 1] * cw.toFloat(), listOf(0, 1, 3, 6)[h - 1] * ch.toFloat())
                v.draw(c)
                c.restore()
                home.root.removeView(v)
            }
            System.getenv("SCREENSHOTS")?.let { folder -> java.io.File(folder, "25-$type.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    }

    @Test fun suggestsWhatIsOpened() {
        repeat(3) { store().opened("app.racer") }
        store().opened("app.photos")
        controller.pause().stop().start().resume()
        Thread.sleep(300) // ranking happens on its own thread
        settle()
        val row = find { it is Blocks.AppRow } as Blocks.AppRow
        assertEquals(listOf("app.racer", "app.photos"), row.shown.map { it.first.id }.take(2))
        Badges.show(mapOf("app.racer" to List(3) { "r$it" }, "app.chess" to List(12) { "c$it" }))
        settle()
        shot("10-home")

        // Held, a suggestion has its own menu; dragged, it joins the screen.
        val (x, y) = centre(row.shown[0].second.anchor)
        touch(x, y, hold = 700)
        assertNotNull(described("Don’t Suggest"))
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        drag(x to y, cell(0, 4), hold = 700)
        assertEquals(0, items().first { it.app == "app.racer" }.x)
    }

    @Test fun appHistoryIsReadOnceAndThenOnlyWhatIsNew() {
        val now = System.currentTimeMillis()
        shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_ALLOWED)
        fun opened(id: String, ago: Long) = used(id, UsageEvents.Event.ACTIVITY_RESUMED, now - ago)
        opened("app.chess", 90_000)
        opened("app.maps", 80_000)
        opened("app.chess", 70_000)
        val u = Usage(app, store())
        assertEquals(listOf("app.chess", "app.maps"), u.rank(now - 60_000))
        opened("app.maps", 50_000)
        opened("app.mail", 40_000)
        opened("app.maps", 30_000)
        val again = u.rank(now)
        assertEquals(Usage(app, store()).rank(now), again)
        assertEquals("app.maps", again.first())
    }

    @Test fun musicShowsUpWhilePlaying() {
        relaunchCalm()
        assertNull("nothing playing, so nothing to show", find { it is MusicCard })

        val player = MediaController(app, MediaSession(app, "t").sessionToken)
        val cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply {
            Canvas(this).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 300f, 300f, 0xFFFF2D88.toInt(), 0xFF5A2DFF.toInt(), Shader.TileMode.CLAMP)
            })
        }
        shadowOf(player).apply {
            setPackageName("app.music")
            setMetadata(
                MediaMetadata.Builder().putString("android.media.metadata.TITLE", "Midnight Walk Through Town").putString("android.media.metadata.ARTIST", "The Black Cats")
                    .putLong("android.media.metadata.DURATION", 200_000).putBitmap("android.media.metadata.ALBUM_ART", cover).build(),
            )
            setPlaybackState(PlaybackState.Builder().setState(3, 80_000, 1f).build())
        }
        shadowOf(app.getSystemService(MediaSessionManager::class.java)).addController(player)
        weather("Tokyo", 2)
        controller.destroy()
        launch()
        val card = find { it is MusicCard }
        assertNotNull("music did not show up", card)
        shot("12-music")
        said(card!!) // draws it, which is how it knows where its buttons are
        val (x, y) = centre(card)
        touch(window.width * 0.9f, y) // next track: must not crash
        touch(x * 0.6f, y) // opens the player
        assertEquals("app.music", store().opens().last().app)
    }

    @Test fun clockAndWeatherAreTappedApart() {
        weather("Tokyo", 1)
        relaunchCalm()
        val clock = find { it is HeroClock }!!
        var taps = 0
        clock.setOnClickListener { taps++ }
        val (x, y) = centre(clock)
        touch(x, y)
        assertNull(find { it is Forecast })
        assertEquals(1, taps)
        val p = IntArray(2)
        line().getLocationInWindow(p)
        // Beside the words it is still the clock.
        touch(window.width * 0.95f, p[1] + line().height * 0.4f)
        assertNull(find { it is Forecast })
        assertEquals(2, taps)
        tapWeather()
        assertNotNull(find { it is Forecast })
    }
}
