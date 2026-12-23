package com.magmaslime.promptlauncher

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceHolder
import java.io.File
import java.time.LocalTime
import kotlin.math.hypot
import kotlin.math.max

/** The live wallpaper. It draws only while something moves, and nothing at all while it can't be seen. */
class Live : WallpaperService() {
    override fun onCreateEngine(): Engine = Home()

    /** Dark mode went on or off. */
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        homes.toList().forEach { it.run() }
    }

    private inner class Home : Engine(), Choreographer.FrameCallback {
        private val main = Handler(Looper.getMainLooper())
        private var cats: Cats? = null
        private var picture: Bitmap? = null
        private var read = -1L
        private var seen = false
        private var running = false
        private var last = 0L
        private var rested = 0L
        private var downX = 0f
        private var downY = 0f
        private var downAt = 0L
        private var wide = 0
        private var high = 0
        private val wake = Runnable { start() }
        private val renew = Runnable { load(); paint() }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            setTouchEventsEnabled(true)
            homes += renew
        }

        override fun onDestroy() {
            homes -= renew
            stop()
            super.onDestroy()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
            super.onSurfaceChanged(holder, format, w, h)
            wide = w
            high = h
            load()
            paint()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) = paint()

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            stop()
            seen = false
            super.onSurfaceDestroyed(holder)
        }

        /** Finding the cats takes a moment; until then the picture is simply shown. */
        private fun load() {
            val file = file(this@Live)
            val now = if (file.exists()) file.lastModified() else 0
            if (now == read || wide == 0) return
            read = now
            val (w, h) = wide to high
            kotlin.concurrent.thread(priority = Thread.MIN_PRIORITY + 1) {
                val b = (if (now > 0) BitmapFactory.decodeFile(file.path) else null) ?: Cats.drawing(w, h)
                main.post { if (now == read) { cats = null; picture = b; paint(); tell() } }
                val found = Cats(b, Fit.find(b).color)
                main.post {
                    if (now != read) return@post
                    cats = found
                    picture = null
                    if (seen) { found.hello(); start() }
                }
            }
        }

        private fun tell() { if (Build.VERSION.SDK_INT >= 27) notifyColorsChanged() }

        /** Tells home screens whether dark or light text can be read on it. */
        override fun onComputeColors(): WallpaperColors? = if (Build.VERSION.SDK_INT < 27) null else (picture ?: cats?.let { c ->
            Bitmap.createBitmap(c.width / 8, c.height / 8, Bitmap.Config.ARGB_8888).also { b -> Canvas(b).apply { scale(0.125f, 0.125f); c.draw(this) } }
        })?.let { WallpaperColors.fromBitmap(it) }

        override fun onVisibilityChanged(visible: Boolean) {
            seen = visible
            if (!visible) return stop()
            load()
            cats?.night = LocalTime.now().hour.let { it >= 23 || it < 6 }
            cats?.hello()
            paint()
            start()
        }

        private fun start() {
            main.removeCallbacks(wake)
            if (!seen || running) return
            // Saving power means no motion at all.
            if (getSystemService(PowerManager::class.java).isPowerSaveMode) return
            val c = cats ?: return
            if (rested > 0) c.skip((SystemClock.uptimeMillis() - rested) / 1000f)
            rested = 0
            running = true
            last = 0
            Choreographer.getInstance().postFrameCallback(this)
        }

        private fun stop() {
            running = false
            rested = 0
            main.removeCallbacks(wake)
            Choreographer.getInstance().removeFrameCallback(this)
        }

        override fun doFrame(now: Long) {
            val c = cats
            if (!running || c == null) return
            val dt = if (last == 0L) 1 / 60f else (now - last) / 1e9f
            // Sixty pictures a second is plenty for a tail, also on a faster screen.
            if (dt < 0.0125f) return Choreographer.getInstance().postFrameCallback(this)
            last = now
            c.step(dt.coerceAtMost(0.05f))
            paint()
            if (c.moving) Choreographer.getInstance().postFrameCallback(this) else {
                running = false
                rested = SystemClock.uptimeMillis()
                main.postDelayed(wake, (c.quiet * 1000).toLong().coerceIn(50, 600_000))
            }
        }

        private fun paint() {
            val holder = surfaceHolder
            if (!holder.surface.isValid) return
            val canvas = try { holder.lockHardwareCanvas() } catch (_: Exception) { try { holder.lockCanvas() } catch (_: Exception) { null } } ?: return
            try {
                val c = cats
                val p = picture
                val (w, h) = if (c != null) c.width to c.height else if (p != null) p.width to p.height else return canvas.drawColor(Cats.GREY)
                val k = scale(w, h)
                canvas.translate((canvas.width - w * k) / 2, (canvas.height - h * k) / 2)
                canvas.scale(k, k)
                if (c != null) c.draw(canvas) else canvas.drawBitmap(p!!, 0f, 0f, null)
                // Phones dim ordinary wallpapers in dark mode, but leave this one to do it itself.
                if (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) canvas.drawColor(0x40000000)
            } finally {
                try { holder.unlockCanvasAndPost(canvas) } catch (_: Exception) { }
            }
        }

        private fun scale(w: Int, h: Int) = max(wide / w.toFloat(), high / h.toFloat())

        override fun onTouchEvent(e: MotionEvent) {
            val c = cats ?: return
            val k = scale(c.width, c.height)
            val x = (e.x - (wide - c.width * k) / 2) / k
            val y = (e.y - (high - c.height * k) / 2) / k
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = x; downY = y; downAt = e.eventTime; c.touch(x, y) }
                MotionEvent.ACTION_MOVE -> c.touch(x, y)
                MotionEvent.ACTION_UP -> if (e.eventTime - downAt < 300 && hypot(x - downX, y - downY) < c.width * 0.03f) c.tap(x, y)
                else -> return
            }
            start()
        }
    }

    companion object {
        private val homes = HashSet<Runnable>()

        fun file(c: Context) = File(c.filesDir, "live.png")

        /** Keeps [b] as the picture; a wallpaper that is already on changes at once. Not for the main thread. */
        fun use(c: Context, b: Bitmap) {
            val new = File(c.filesDir, "live.new")
            new.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            check(new.renameTo(file(c)))
            Handler(Looper.getMainLooper()).post { homes.toList().forEach { it.run() } }
        }

        fun on(c: Context) = try { WallpaperManager.getInstance(c).wallpaperInfo?.component == ComponentName(c, Live::class.java) } catch (_: Exception) { false }

        /** Android's own preview, which has the button that sets it. */
        fun preview(c: Context): Intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(c, Live::class.java))
    }
}
