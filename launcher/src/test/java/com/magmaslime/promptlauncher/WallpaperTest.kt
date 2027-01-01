package com.magmaslime.promptlauncher

import android.app.AlarmManager
import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWallpaperManager

/** Numbers the pictures as Android does, and keeps the live wallpaper when the lock screen gets a picture of its own. */
@Implements(WallpaperManager::class)
class NumberedWallpapers : ShadowWallpaperManager() {
    @Implementation
    override fun setBitmap(b: Bitmap, r: Rect?, backup: Boolean, which: Int): Int {
        if (which == WallpaperManager.FLAG_LOCK) locked = b else super.setBitmap(b, r, backup, which)
        ids[which] = ++last
        return last
    }

    @Implementation
    protected fun getWallpaperId(which: Int) = ids[which] ?: -1

    @Implementation
    protected fun clear(which: Int) { ids -= which }

    companion object {
        val ids = HashMap<Int, Int>()
        var last = 0
        lateinit var locked: Bitmap
    }
}

/** Fitting a wallpaper, bringing it to life, and staying readable on it. */
@Config(shadows = [NumberedWallpapers::class])
class WallpaperTest : HomeTest() {
    private val manager get() = WallpaperManager.getInstance(app)
    private val lock get() = NumberedWallpapers.ids[WallpaperManager.FLAG_LOCK]

    /** The picture on the lock screen. */
    private val locked get() = NumberedWallpapers.locked

    private fun bright(c: Int) = Color.luminance(c)

    /** Makes our live wallpaper the one that is on, with something black on white as its picture. */
    private fun live() {
        Live.use(app, Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawRect(300f, 900f, 700f, 1500f, Paint()) } })
        assertEquals(Color.WHITE, Live.back(app))
        shadowOf(app).grantPermissions("android.permission.SET_WALLPAPER_COMPONENT")
        manager.javaClass.getMethod("setWallpaperComponent", ComponentName::class.java).invoke(manager, ComponentName(app, Live::class.java))
        assertTrue("not seen as on", Live.on(app))
    }

    /** Presses [name] in the question that Android shows. */
    private fun answer(name: String) {
        val d = ShadowAlertDialog.getLatestAlertDialog()
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).map { d.getButton(it) }.single { it?.text == name }.performClick()
        settle()
    }

    private fun toast() = ShadowToast.getTextOfLatestToast()

    @Before fun fresh() {
        NumberedWallpapers.ids.clear()
        ShadowToast.reset()
    }

    @Test fun theLockScreenMatchesOnceThatIsWanted() {
        tidy()
        live()
        controller.pause().stop()
        settle()
        assertNull("nobody asked for it", lock)
        controller.restart().start().resume()
        settle()

        more("Settings")
        press("Lock screen")
        val ask = ShadowAlertDialog.getLatestAlertDialog().window!!.decorView
        keep("26-lock-ask", Bitmap.createBitmap(ask.width, ask.height, Bitmap.Config.ARGB_8888).also { ask.draw(Canvas(it)) })
        answer("Match home")
        until("the lock screen") { toast() == "Your lock screen matches now" }
        keep("26-lock-day", locked)
        assertEquals(window.width, locked.width)
        assertEquals(Color.WHITE, locked.getPixel(5, 5))
        assertEquals(Color.BLACK, locked.getPixel(500, 1200))
        assertNotNull(text("Matches home"))
        back()
        press("Done")

        /** Leaves the home screen, which is when the other one is brought up to date. */
        fun leave() {
            controller.pause().stop()
            Thread.sleep(500)
            settle()
            controller.restart().start().resume()
            settle()
        }
        val first = lock
        leave()
        assertEquals("nothing is different", first, lock)
        home.switchMode("night")
        leave()
        until("the night") { lock != first }
        assertTrue("still light at night", bright(locked.getPixel(5, 5)) < 0.1f && bright(locked.getPixel(5, 2000)) < 0.1f)
        home.switchMode("")
        leave()
        until("the day") { bright(locked.getPixel(5, 5)) > 0.9f }

        // At night it is often seen before the home screen, which has to be shown to change.
        controller.pause().stop()
        store().plans = store().plans + ("night" to Focus.Plan(true, 1350, 390, (1..7).toSet()))
        app.sendBroadcast(Intent(app, LockScreenTime::class.java))
        until("the call for the next change") { shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty() }
        store().plans = store().plans + ("night" to Focus.Plan(true, 0, 0, (1..7).toSet()))
        app.sendBroadcast(Intent(app, LockScreenTime::class.java))
        until("the night, by the clock") { bright(locked.getPixel(5, 5)) < 0.1f }
        keep("26-lock-night", locked)
        assertEquals("only the lock screen", "", store().mode)
        Veil.look(app)
        assertTrue("the live wallpaper doesn't know", bright(Veil.over(Color.WHITE)) < 0.1f)
        store().plans = store().plans + ("night" to Focus.Plan(false, 0, 0, (1..7).toSet()))
        controller.restart().start().resume()
        leave()
        until("the day again") { bright(locked.getPixel(5, 5)) > 0.9f }
        assertEquals(Color.WHITE, Veil.over(Color.WHITE))

        // Another picture chosen in Android's settings is left alone, for good.
        manager.setBitmap(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888), null, false, WallpaperManager.FLAG_LOCK)
        val theirs = lock
        home.switchMode("night")
        leave()
        assertEquals(theirs, lock)
        assertFalse(LockScreen.on(app))
    }

    @Test fun theLockScreenCanHaveAnOrdinaryPicture() {
        tidy()
        more("Settings")
        press("Lock screen")
        answer("Match home")
        until("the question for the picture") { toast()?.startsWith("Pick your wallpaper once more") == true }
        assertNull("it doesn't match yet", text("Matches home"))
        assertEquals("android.provider.action.PICK_IMAGES", shadowOf(home).nextStartedActivityForResult.intent.action)
        back()
        press("Done")
        val picture = Bitmap.createBitmap(540, 1170, Bitmap.Config.ARGB_8888).also { it.eraseColor(0xFF3366CC.toInt()) }
        val dialog = home.paper.fit(picture)
        settle()
        find(dialog.window!!.decorView) { it is TextView && it.text == "Set Wallpaper" }!!.performClick()
        until("both") { lock != null && NumberedWallpapers.ids[WallpaperManager.FLAG_SYSTEM] != null }
        assertEquals(0x33 / 255f, Color.red(locked.getPixel(9, 9)) / 255f, 0.02f)
        // Stopping gives the lock screen back to Android.
        settle()
        more("Settings")
        press("Lock screen")
        answer("Stop matching")
        assertNull(lock)
        assertFalse(LockScreen.on(app))
    }

    /** As long as our own wallpaper is there, it has the colours of the home screen in front of its picture. */
    @Test fun theLiveWallpaperDrawsTheColours() {
        tidy()
        var drawn = 0
        val wall = object : Veil.Wall {
            override var behindHome = true
            override fun repaint() { drawn++ }
            override fun tell() = Unit
        }
        /** What the wallpaper lays over white. */
        fun seen() = Bitmap.createBitmap(4, 400, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); Veil.draw(Canvas(it)) }
        try {
            home.switchMode("night")
            settle()
            assertNotNull("without it home draws them itself", home.root.background)
            Veil.add(wall)
            assertNull(home.root.background)
            assertTrue(bright(seen().getPixel(1, 5)) < 0.05f)
            assertTrue("the lock screen shows a dark clock on black", bright(Veil.over(Color.WHITE)) < 0.1f)
            drawn = 0
            home.switchMode("")
            settle()
            assertTrue("one fades into the other", drawn > 5)
            assertEquals(Color.WHITE, seen().getPixel(1, 5))
            assertEquals(Color.WHITE, Veil.over(Color.WHITE))
            assertNull(home.root.background)

            // It is blurred along with everything else behind a menu.
            val (x, y) = icon("Maps")
            touch(x, y, hold = 700)
            settle()
            assertTrue(Veil.blur > 0)
            back()
            assertEquals(0, Veil.blur)
            touch(x, y, hold = 700)
            settle()
            assertTrue(Veil.blur > 0)
            controller.pause().stop()
            assertEquals("blurred behind other apps", 0, Veil.blur)
            controller.restart().start().resume()
            settle()

            home.switchMode("night")
            settle()
            wall.behindHome = false
            Veil.watch!!()
            assertNotNull("it only is on the lock screen", home.root.background)
            wall.behindHome = true
            Veil.watch!!()
            assertNull(home.root.background)
        } finally {
            Veil.remove(wall)
        }
        assertNotNull("it was taken away", home.root.background)
    }

    @Test fun wallpaperFitsTheGap() {
        relaunchCalm()
        store().save(saved().let { l -> l.copy(theme = l.theme.copy(text = "#1C1C1E"), pages = l.pages.map { p -> p.copy(items = p.items.filter { it.type != "suggestions" }) }) }, null)
        controller.destroy()
        launch()
        // Whatever the picture's size and wherever the cats are in it.
        val b = Bitmap.createBitmap(900, 2400, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFFBFBFBF.toInt())
        val black = Paint().apply { color = Color.BLACK }
        for ((x, y) in listOf(180f to 1250f, 700f to 1200f, 440f to 1600f, 150f to 1950f, 740f to 2050f)) {
            c.drawCircle(x, y, 90f, black)
            c.drawRect(x - 70, y, x + 70, y + 220, black)
        }
        val real = System.getenv("LAYOUT")?.let { File(it, "wall.png") }?.takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
        for ((name, picture) in listOfNotNull("made" to b, real?.let { "real" to it })) {
            ShadowToast.reset()
            val dialog = home.paper.fit(picture)
            settle()
            val gap = home.paper.gap()
            val decor = dialog.window!!.decorView
            keep("16-fit-$name", Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { decor.draw(Canvas(it)) })
            val out = dialog.view.result()
            val box = Fit.find(out).box!!
            assertEquals(0xFFBFBFBF.toInt(), out.getPixel(3, 3))
            assertTrue("$box in $gap", box.top >= gap.top - 12 && box.bottom <= gap.bottom + 12 && box.left >= gap.left - 12 && box.right <= gap.right + 12)
            assertTrue("fills it one way", box.width() > gap.width() * 0.93 || box.height() > gap.height() * 0.93)
            val button = find(decor) { it is TextView && it.text == "Set Wallpaper" }!!
            button.performClick()
            repeat(100) { if (ShadowToast.getTextOfLatestToast() == null) { Thread.sleep(50); settle() } }
            assertEquals("Wallpaper set", ShadowToast.getTextOfLatestToast())
            val file = WallpaperManager.getInstance(app).getWallpaperFile(WallpaperManager.FLAG_SYSTEM)!!
            val set = BitmapFactory.decodeFileDescriptor(file.fileDescriptor)
            assertEquals(window.width to window.height, set.width to set.height)
        }
        // No plain background: covers the screen instead.
        val busy = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
        for (x in 0 until 300) for (y in 0 until 300) busy.setPixel(x, y, Color.rgb(x * 255 / 300, y * 255 / 300, (x * y) % 255))
        assertNull(Fit.find(busy).box)
        home.paper.fit(busy).dismiss()
    }

    @Test fun pictureComesToLife() {
        relaunchCalm()
        more("Live Wallpaper")
        assertEquals("android.provider.action.PICK_IMAGES", shadowOf(home).nextStartedActivityForResult.intent.action)
        Live.file(app).delete()
        while (shadowOf(app).nextStartedActivity != null) Unit // the picker was looked at above
        val dialog = home.paper.fit(Cats.drawing(1080, 1920), live = true)
        settle()
        val button = find(dialog.window!!.decorView) { it is TextView && it.text.toString() == "Bring to Life" }!!
        button.performClick()
        var sent: Intent? = null
        repeat(300) { if (sent == null) { Thread.sleep(20); settle(); sent = shadowOf(app).nextStartedActivity } }
        assertEquals("android.service.wallpaper.CHANGE_LIVE_WALLPAPER", sent!!.action)
        @Suppress("DEPRECATION")
        assertEquals(ComponentName(app, Live::class.java), sent!!.getParcelableExtra("android.service.wallpaper.extra.LIVE_WALLPAPER_COMPONENT"))
        val kept = BitmapFactory.decodeFile(Live.file(app).path)
        assertEquals(window.width, kept.width)
        assertEquals(3, Cats(kept, Fit.find(kept).color).cats.size)
    }

    @Test @Config(qualifiers = "+night") fun textTurnsDarkOnAWhiteLiveWallpaper() {
        live()
        for (ink in listOf("auto", "#FFFFFF")) {
            store().save(Layout(Theme(background = "#00000000", text = ink, iconShape = "rounded"), listOf(Page(4, 6, listOf(Item("hero", 0, 0, 4, 2), Item("folder", 0, 3, 2, 2, text = "Games", apps = listOf("app.chess", "app.racer")), Item("app", 0, 5, 1, 1, app = "app.chess")))), listOf("app.phone", "app.chat"), emptyMap()), null)
            controller.destroy()
            launch()
            val label = find { it is TextView && it.text.toString() == "Search" } as TextView
            assertTrue("$ink gives light text on white", Color.luminance(label.currentTextColor) < 0.2f)
            backdrop = Color.WHITE
            shot("22-white-${ink.trim('#')}")
        }

        // Night covers the white with black, and everything on it has to follow.
        fun bars() = @Suppress("DEPRECATION") (window.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR != 0)
        fun ink() = Color.luminance((text("Search") as TextView).currentTextColor)
        assertTrue("dark signs at the top, on white", bars())
        home.switchMode("night")
        settle()
        for (when_ in listOf("just now", "after coming back")) {
            assertTrue("dark words on black $when_: ${ink()}", ink() > 0.8f)
            assertFalse("dark signs at the top, on black $when_", bars())
            controller.pause().stop().restart().start().resume()
            settle()
        }
        fade()
        shot("22-white-night")
        home.switchMode("")
        settle()
        assertTrue("light words on white", ink() < 0.2f)
        assertTrue(bars())
        backdrop = null
    }
}
