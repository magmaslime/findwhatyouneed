package com.magmaslime.promptlauncher

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Fitting a wallpaper, bringing it to life, and staying readable on it. */
class WallpaperTest : HomeTest() {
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
            System.getenv("SCREENSHOTS")?.let { f ->
                val s = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)
                decor.draw(Canvas(s))
                File(f, "16-fit-$name.png").outputStream().use { s.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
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
        val white = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawRect(300f, 900f, 700f, 1500f, Paint()) } }
        Live.use(app, white)
        assertEquals(Color.WHITE, Live.back(app))
        val name = ComponentName(app, Live::class.java)
        shadowOf(app).grantPermissions("android.permission.SET_WALLPAPER_COMPONENT")
        val manager = app.getSystemService(WallpaperManager::class.java)
        manager.javaClass.getMethod("setWallpaperComponent", ComponentName::class.java).invoke(manager, name)
        assertTrue("not seen as on", Live.on(app))
        for (ink in listOf("auto", "#FFFFFF")) {
            store().save(Layout(Theme(background = "#00000000", text = ink, iconShape = "rounded"), listOf(Page(4, 6, listOf(Item("hero", 0, 0, 4, 2), Item("folder", 0, 3, 2, 2, text = "Games", apps = listOf("app.chess", "app.racer")), Item("app", 0, 5, 1, 1, app = "app.chess")))), listOf("app.phone", "app.chat"), emptyMap()), null)
            controller.destroy()
            launch()
            val label = find { it is TextView && it.text.toString() == "Search" } as TextView
            assertTrue("$ink gives light text on white", Color.luminance(label.currentTextColor) < 0.2f)
            backdrop = Color.WHITE
            shot("22-white-${ink.trim('#')}")
            backdrop = null
        }
    }
}
