package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View

/** Holds the one right the lock gesture needs: to lock the screen. It asks for nothing else. */
class LockAdmin : DeviceAdminReceiver()

/**
 * Turns the screen off for a gesture, without the accessibility permission that payment apps refuse to run beside.
 * [NOW] locks at once, after which Android wants the PIN. [DARK] shows black until the phone's own timeout, which keeps fingerprints working.
 */
object Lock {
    const val NOW = "now"
    const val DARK = "dark"

    /** As short as Android goes. */
    const val SHORT = 10_000

    private fun prefs(c: Context) = c.getSharedPreferences("lock", Context.MODE_PRIVATE)
    private fun policies(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun admin(c: Context) = ComponentName(c, LockAdmin::class.java)

    /** Which way was chosen, or empty. */
    fun way(c: Context) = prefs(c).getString("way", "").orEmpty()
    fun ready(c: Context) = when (way(c)) {
        NOW -> policies(c).isAdminActive(admin(c))
        DARK -> Settings.System.canWrite(c)
        else -> false
    }

    /** Remembers the choice, and gives up the right to lock when it isn't needed. */
    fun choose(c: Context, way: String) {
        prefs(c).edit().putString("way", way).apply()
        if (way != NOW && policies(c).isAdminActive(admin(c))) policies(c).removeActiveAdmin(admin(c))
    }

    /** Android's page where the chosen way is allowed. */
    fun permission(c: Context): Intent = if (way(c) == DARK) Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${c.packageName}"))
    else Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(c))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Lets a gesture on the home screen lock the phone. It can do nothing else.")

    fun go(c: Activity): Boolean {
        if (!ready(c)) return false
        try {
            if (way(c) == NOW) policies(c).lockNow() else c.startActivity(Intent(c, DarkActivity::class.java))
        } catch (_: Exception) {
            return false
        }
        return true
    }

    internal fun shorten(c: Context) {
        if (!Settings.System.canWrite(c) || prefs(c).contains("was")) return
        val was = Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0)
        if (was <= SHORT) return
        // Written down first, so that it comes back even if the phone restarts in between.
        if (prefs(c).edit().putInt("was", was).commit()) Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, SHORT)
    }

    /** Puts the phone's own timeout back. */
    fun restore(c: Context) {
        val was = prefs(c).getInt("was", 0)
        if (was == 0 || !Settings.System.canWrite(c)) return
        // Unless it was changed in Settings meanwhile.
        if (Settings.System.getInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 0) == SHORT) Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, was)
        prefs(c).edit().remove("was").apply()
    }
}

/** Nothing but black, until the screen turns itself off or a finger comes back. */
class DarkActivity : Activity() {
    @Suppress("DEPRECATION")
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.attributes = window.attributes.apply { screenBrightness = 0f }
        setContentView(View(this).apply { setBackgroundColor(0xFF000000.toInt()) })
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onStart() {
        super.onStart()
        Lock.shorten(this)
    }

    override fun onStop() {
        Lock.restore(this)
        finish()
        super.onStop()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) finish()
        return true
    }
}
