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
    /** Dark writing suits it. */
    private var light = false

    /** It is so bright that white writing would vanish on it, even if white was chosen. Only known of the live wallpaper. */
    private var glare = false
    private val suited get() = home.screen.theme.text.let { it == "auto" || (glare && Color.luminance(Color.parseColor(it)) > 0.6f) }

    /** Whether the writing on it is dark now. */
    val darkInk get() = light && suited

    /** The theme with an actual colour in place of "auto". */
    fun theme(): Theme = home.screen.theme.let { if (suited) it.copy(text = if (light) "#1C1C1E" else "#FFFFFF") else it }

    /** Looks at the wallpaper again. True if the home screen has to be drawn anew for it. */
    fun look(): Boolean {
        val was = light to glare
        val live = if (Live.on(home)) Live.back(home)?.let { Color.luminance(it) } else null
        glare = live != null && live > 0.7f
        light = if (live != null) live > 0.35f else still()
        whiteBehind = glare
        return was != (light to glare)
    }

    /** Whether an ordinary picture is light, as far as Android says. */
    private fun still(): Boolean {
        if (Build.VERSION.SDK_INT < 27) return false
        val c = try {
            WallpaperManager.getInstance(home).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (_: Exception) {
            null
        } ?: return false
        val dark = Build.VERSION.SDK_INT >= 31 && c.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
        return dark || c.primaryColor.luminance() > 0.35f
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
            when {
                !done -> home.toast("The picture couldn’t be saved")
                Live.on(home) -> {
                    home.toast("Wallpaper changed")
                    if (!home.isDestroyed && look()) home.render()
                }
                !home.startSafely(Live.preview(home)) && !home.startSafely(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) ->
                    home.toast("This phone doesn’t offer live wallpapers")
            }
        }
    }

    private fun use(b: Bitmap) = thread {
        val done = try {
            val m = WallpaperManager.getInstance(home)
            m.suggestDesiredDimensions(b.width, b.height)
            // The lock screen keeps its own picture.
            m.setBitmap(b, null, false, WallpaperManager.FLAG_SYSTEM) != 0
        } catch (_: Exception) {
            false
        }
        home.main.post { home.toast(if (done) "Wallpaper set" else "The phone didn’t allow changing the wallpaper") }
        // Its colours are worked out a moment later, and decide between black and white writing.
        home.main.postDelayed({ if (!home.isDestroyed && look()) home.render() }, 1500)
    }
}
