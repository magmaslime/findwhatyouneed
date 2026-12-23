package com.magmaslime.promptlauncher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatsTest {
    private fun draw(c: Cats) = Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888).also { c.draw(Canvas(it)) }
    private fun save(b: Bitmap, name: String) = System.getenv("SCREENSHOTS")?.let { f -> File(f, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }

    /** How many pixels clearly differ. */
    private fun differ(a: Bitmap, b: Bitmap): Int {
        val p = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        val q = IntArray(p.size).also { b.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
        return p.indices.count { abs(Color.red(p[it]) - Color.red(q[it])) + abs(Color.green(p[it]) - Color.green(q[it])) + abs(Color.blue(p[it]) - Color.blue(q[it])) > 60 }
    }

    private fun run(c: Cats, seconds: Float) = repeat((seconds * 60).toInt()) { c.step(1 / 60f) }

    private fun check(picture: Bitmap, name: String, count: Int, tails: Int, eyed: Int) {
        val c = Cats(picture, Fit.find(picture).color, Random(4))
        assertEquals("cats", count, c.cats.size)
        // Taken apart and put together again, nothing may have changed.
        val still = draw(c)
        assertTrue("${differ(still, picture)}", differ(still, picture) < picture.width * picture.height / 4000)
        save(still, "$name-still")
        System.getenv("SCREENSHOTS")?.let { f -> File(f, "$name.txt").writeText(c.cats.joinToString("\n") { "${it.middle.toInt()} ${it.top.toInt()} tail=${it.hasTail} eyes=${it.eyes.map { e -> "${e.x.toInt()},${e.y.toInt()} ${e.r}" }}" }) }
        assertEquals("tails", tails, c.cats.count { it.hasTail })
        assertEquals("eyes", eyed, c.cats.count { it.eyes.size == 2 })
        c.hello()
        for (i in 0 until 6) {
            run(c, 0.35f)
            save(draw(c), "$name-$i")
        }
        assertTrue(c.moving)
        assertTrue(differ(draw(c), still) > 300)
    }

    @Test fun drawnCats() = check(Cats.drawing(1080, 2340), "20-drawn", 3, 3, 3)

    /** The user's own picture, which is not in the repository. */
    @Test fun ownPicture() {
        val file = File(System.getenv("LAYOUT") ?: return).let { if (it.isDirectory) it else it.parentFile }.resolve("cats.jpg")
        if (!file.exists()) return
        val own = BitmapFactory.decodeFile(file.path)
        val b = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Fit.find(own).color); drawBitmap(own, 0f, 300f, null) }
        check(b, "21-own", 5, 3, 3)
        val c = Cats(b, Fit.find(b).color, Random(1))
        val eye = c.cats.first { it.eyes.size == 2 }.eyes[0]
        c.touch(1000f, 1500f)
        run(c, 0.5f)
        save(draw(c), "21-look")
        assertTrue(c.tap(eye.x, eye.y))
        run(c, 0.1f)
        save(draw(c), "21-tap")
        run(c, 0.035f)
        save(draw(c), "21-shut")
        c.night = true
        run(c, 40f)
        save(draw(c), "21-night")
    }

    @Test fun theyComeToRestAndSleep() {
        val c = Cats(Cats.drawing(540, 1170), Cats.GREY, Random(2)).also { it.hello() }
        var drawn = 0
        var seconds = 0f
        // Two minutes on an untouched home screen, resting the way the wallpaper does.
        while (seconds < 120) {
            c.step(1 / 60f)
            seconds += 1 / 60f
            if (c.moving) drawn++ else c.quiet.let { c.skip(it); seconds += it }
        }
        println("moving ${drawn / 60f} s of 120")
        System.getenv("SCREENSHOTS")?.let { File(it, "20-rest.txt").writeText("moving ${drawn / 60f} s of 120") }
        assertTrue("$drawn", drawn < 120 * 60 / 5)
        val cat = c.cats[0]
        assertFalse(c.tap(5f, 5f))
        assertTrue(c.tap(cat.eyes[0].x, cat.eyes[0].y))
        assertTrue(c.moving)
    }
}
