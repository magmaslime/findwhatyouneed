package com.magmaslime.promptlauncher

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.concurrent.thread

/** Called when a [Focus] begins or ends, so that the lock screen doesn't have to wait for the home screen. */
class LockScreenTime : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val store = Store(c)
        val theme = store.coming() ?: store.layout()?.theme ?: return
        val wait = goAsync()
        LockScreen.match(c, theme) { wait.finish() }
    }
}

/**
 * Gives the lock screen the picture of the home screen, with the same colours over it. That picture is all an app can change there.
 * It only does so once the user has switched it on, and stops as soon as they choose another picture themselves.
 */
object LockScreen {
    private fun prefs(c: Context) = c.getSharedPreferences("lockscreen", Context.MODE_PRIVATE)
    private fun papers(c: Context) = WallpaperManager.getInstance(c)

    /** The last ordinary picture this app has put on the home screen. Android doesn't let apps look at any wallpaper. */
    private fun still(c: Context) = File(c.filesDir, "still.jpg")

    /** Notes down that [b] is on the home screen now. Not for the main thread. */
    fun remember(c: Context, b: Bitmap) {
        still(c).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        prefs(c).edit().putInt("home", papers(c).getWallpaperId(WallpaperManager.FLAG_SYSTEM)).apply()
    }

    private fun known(c: Context) = prefs(c).run { contains("home") && getInt("home", 0) == papers(c).getWallpaperId(WallpaperManager.FLAG_SYSTEM) } && still(c).exists()

    /** Whether the picture on the home screen can be put on the lock screen too. */
    fun possible(c: Context) = Live.on(c) || known(c)

    private fun wanted(c: Context) = prefs(c).getBoolean("on", false)

    /** The picture there is still the one this app has put there. */
    private fun ours(c: Context) = prefs(c).run { contains("lock") && getInt("lock", 0) == papers(c).getWallpaperId(WallpaperManager.FLAG_LOCK) }

    /** The lock screen matches, and will go on to. */
    fun on(c: Context) = wanted(c) && ours(c) && possible(c)

    private fun forget(c: Context) = prefs(c).edit().remove("on").remove("lock").remove("mark").apply()

    /** From now on the lock screen matches, whatever is there now. If the picture isn't known, it does as soon as there is one. */
    fun start(home: HomeActivity, done: (Boolean) -> Unit) {
        forget(home)
        prefs(home).edit().putBoolean("on", true).apply()
        match(home) { fits ->
            if (!fits && possible(home)) forget(home)
            done(fits)
        }
    }

    /** Takes the picture away. What shows then is up to Android, which usually is the home screen's. */
    fun stop(c: Context) {
        if (ours(c)) try { papers(c).clear(WallpaperManager.FLAG_LOCK) } catch (_: Exception) { }
        forget(c)
    }

    /** Brings the lock screen up to date if that is wanted and something has changed. [done] hears whether it matches. */
    fun match(home: HomeActivity, done: (Boolean) -> Unit = {}) = match(home, home.screen.theme, done)

    internal fun match(from: Context, theme: Theme, done: (Boolean) -> Unit) {
        if (!wanted(from)) return done(false)
        val c = from.applicationContext
        thread(priority = Thread.MIN_PRIORITY + 1) {
            val fits = try { update(c, theme.veil) } catch (_: Exception) { false }
            if (fits) try { wake(c) } catch (_: Exception) { }
            Handler(Looper.getMainLooper()).post { done(fits) }
        }
    }

    /** Asks Android to call when the clock wants other colours: the lock screen is often seen before the home screen. */
    private fun wake(c: Context) {
        val at = Focus.next(Store(c).plans, LocalDateTime.now()) ?: return
        val call = PendingIntent.getBroadcast(c, 0, Intent(c, LockScreenTime::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(AlarmManager::class.java).setWindow(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), 600_000, call)
    }

    @Synchronized
    private fun update(c: Context, veil: List<Int>): Boolean {
        val live = Live.on(c)
        if (!live && !known(c)) return false
        val size = DisplayMetrics().also { @Suppress("DEPRECATION") c.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(it) }
        val w = minOf(size.widthPixels, size.heightPixels)
        val h = maxOf(size.widthPixels, size.heightPixels)
        val mark = "${if (live) Live.changed(c) else still(c).lastModified()} $veil $w $h"
        if (prefs(c).getString("mark", null) == mark) return true
        if (prefs(c).contains("lock") && !ours(c)) {
            forget(c)
            return false
        }
        val picture = (if (live) Live.picture(c, w, h) else BitmapFactory.decodeFile(still(c).path)) ?: return false
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val k = maxOf(w / picture.width.toFloat(), h / picture.height.toFloat())
        Canvas(b).run {
            save()
            translate((w - picture.width * k) / 2, (h - picture.height * k) / 2)
            scale(k, k)
            drawBitmap(picture, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            restore()
            cover(veil, Paint())
        }
        if (papers(c).setBitmap(b, null, false, WallpaperManager.FLAG_LOCK) == 0) return false
        prefs(c).edit().putInt("lock", papers(c).getWallpaperId(WallpaperManager.FLAG_LOCK)).putString("mark", mark).apply()
        return true
    }
}
