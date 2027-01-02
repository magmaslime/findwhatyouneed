package com.magmaslime.promptlauncher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.View
import kotlin.concurrent.thread

/** The wallpaper: what can be read on it, and putting another one there. */
class Paper(private val home: HomeActivity) {
    /** Its main colour, which our own live wallpaper is sure to have all around the cats. Of other pictures it says less. */
    private var colour = Color.BLACK
    private var sure = false

    /** Dark writing suits it, with the theme's own colours over it. */
    private var light = false

    /** The writing is black or white, whichever suits it: if the theme says so, or if its own colour could hardly be read. */
    private var suited = false

    /** Whether the writing on it is dark now, whoever decided that. */
    var darkInk = false
        private set

    /** The theme with an actual colour in place of "auto". */
    fun theme(): Theme {
        weigh()
        return home.screen.theme.let { if (suited) it.copy(text = if (light) "#1C1C1E" else "#FFFFFF") else it }
    }

    /** Looks at the wallpaper again. True if the home screen has to be drawn anew for it. */
    fun look(): Boolean {
        val was = listOf(light, suited, whiteBehind)
        val live = if (Live.on(home)) Live.back(home) else null
        sure = live != null
        colour = live ?: still()
        weigh()
        return was != listOf(light, suited, whiteBehind)
    }

    /** Works out how bright it is behind the writing, where the theme's colours may hide much of the wallpaper. */
    private fun weigh() {
        val t = home.screen.theme
        val front = t.veil
        val bright = front.map { Color.luminance(over(it, colour)) }.average().toFloat()
        val known = sure || front.all { Color.alpha(it) > 220 }
        light = bright > 0.35f
        whiteBehind = known && bright > 0.7f
        val ink = if (t.text == "auto") null else Color.luminance(Color.parseColor(t.text))
        suited = ink == null || (known && contrast(ink, bright) < 1.7f)
        darkInk = if (suited) light else ink!! < 0.2f
    }

    private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

    /** The colour of an ordinary picture, as far as Android says. */
    private fun still(): Int {
        if (Build.VERSION.SDK_INT < 27) return Color.BLACK
        val c = try {
            WallpaperManager.getInstance(home).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Exception) {
            null
        } ?: return Color.BLACK
        // Android looks at the whole picture, and knows better than its one main colour whether dark writing can be read on it.
        val dark = Build.VERSION.SDK_INT >= 31 && c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        return if (dark && c.primaryColor.luminance() <= 0.35f) Color.LTGRAY else c.primaryColor.toArgb()
    }

    // ---- another picture

    fun choose(live: Boolean = false) {
        home.toast("Pick your wallpaper picture")
        home.pickPicture(if (live) Request.LIVE else Request.WALLPAPER)
    }

    /** [uri] was picked. */
    fun picked(uri: Uri, live: Boolean) = thread {
        val picture = Fit.load(home, uri)
        val found = picture?.let { Fit.find(it) }
        home.main.post {
            when {
                picture == null || found == null -> home.toast("That picture couldn’t be opened")
                live && found.box == null -> home.toast("Living pictures need a plain background, like your cats on white")
                !home.isDestroyed -> fit(picture, found, live)
            }
        }
    }

    /** Lets [picture] be placed behind the first page. */
    fun fit(picture: Bitmap, found: Fit.Found = Fit.find(picture), live: Boolean = false): FitDialog {
        if (home.editing) home.edit(false)
        home.folder?.close()
        home.showing?.dismiss(atOnce = true)
        home.toFirstPage()
        val root = home.root
        val front = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        // Leaving edit mode changes the page's size, which has to settle before it is drawn.
        fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        root.measure(exactly(root.width), exactly(root.height))
        root.layout(root.left, root.top, root.right, root.bottom)
        home.desk.draw(Canvas(front))
        return FitDialog(home, picture, found, gap(), front, if (live) "Bring to Life" else "Set Wallpaper") { if (live) bringToLife(it) else use(it) }.also { it.show() }
    }

    /** The tallest stretch of rows on the first page with nothing in them, in window coordinates. */
    fun gap(): RectF {
        val v = home.views[0]
        val free = (0 until v.page.rows).map { y -> v.page.items.none { y >= it.y && y < it.y + it.h } }
        var from = 0
        var count = 0
        var run = 0
        free.forEachIndexed { y, empty ->
            run = if (empty) run + 1 else 0
            if (run > count) { count = run; from = y - run + 1 }
        }
        val r = if (count == 0) v.cell(0, 0, v.page.cols, v.page.rows) else v.cell(0, from, v.page.cols, count)
        // Not the page's own place in the window, which would include how far it has slid.
        val p = home.pager.inWindow()
        r.offset(p.left + v.left, p.top + v.top)
        return r.apply { inset(home.dp(4).toFloat(), home.dp(12).toFloat()) }
    }

    /** Gives the picture to the live wallpaper, and lets Android ask to turn that on if it isn't yet. */
    private fun bringToLife(b: Bitmap) = thread {
        val done = try { Live.use(home, b); true } catch (_: Exception) { false }
        home.main.post {
            LockScreen.match(home)
            when {
                !done -> home.toast("The picture couldn’t be saved")
                Live.on(home) -> {
                    home.toast("Wallpaper changed")
                    if (!home.isDestroyed && look()) home.render()
                }
                !home.startSafely(Live.preview(home), ours = true) && !home.startSafely(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) ->
                    home.toast("This phone doesn’t offer live wallpapers")
            }
        }
    }

    private fun use(b: Bitmap) = thread {
        val done = try {
            val m = WallpaperManager.getInstance(home)
            m.suggestDesiredDimensions(b.width, b.height)
            // The lock screen keeps its own picture, unless it is told to match.
            val id = m.setBitmap(b, null, false, WallpaperManager.FLAG_SYSTEM)
            if (id != 0) LockScreen.remember(home, b)
            id != 0
        } catch (_: Exception) {
            false
        }
        home.main.post {
            home.toast(if (done) "Wallpaper set" else "The phone didn’t allow changing the wallpaper")
            LockScreen.match(home)
        }
        // Its colours are worked out a moment later, and decide between black and white writing.
        home.main.postDelayed({ if (!home.isDestroyed && look()) home.render() }, 1500)
    }
}
