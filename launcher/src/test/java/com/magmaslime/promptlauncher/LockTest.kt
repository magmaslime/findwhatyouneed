package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog

/** Locking with a double tap. */
class LockTest : HomeTest() {
    /** PayPay wouldn't run while this app had an accessibility service. */
    @Test fun noAccessibilityService() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PERMISSIONS)
        assertTrue(info.services!!.none { it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" })
        assertFalse("android.permission.SYSTEM_ALERT_WINDOW" in info.requestedPermissions!!)
    }

    private fun doubleTap() {
        val x = window.width / 2f
        val y = window.height * 0.6f
        fun send(a: Int) = window.dispatchTouchEvent(MotionEvent.obtain(SystemClock.uptimeMillis(), SystemClock.uptimeMillis(), a, x, y, 0))
        repeat(2) {
            send(MotionEvent.ACTION_DOWN)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(30))
            send(MotionEvent.ACTION_UP)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(70))
        }
        settle()
    }

    private fun lockScreen() {
        store().save(Layout(Theme(), listOf(Page(4, 6, listOf(Item("app", 0, 0, 1, 1, app = "app.chess")))), emptyList(), mapOf("doubleTap" to "lock")), null)
        controller.destroy()
        launch()
        while (shadowOf(app).nextStartedActivity != null) Unit
        doubleTap()
    }

    private fun pressInDialog(which: Int) {
        ShadowAlertDialog.getLatestAlertDialog().getButton(which).performClick()
        settle()
    }

    @Test fun doubleTapLocksAtOnce() {
        val manager = app.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(app, LockAdmin::class.java)
        lockScreen()
        pressInDialog(AlertDialog.BUTTON_NEUTRAL)
        val page = shadowOf(app).nextStartedActivity
        assertEquals("android.app.action.ADD_DEVICE_ADMIN", page.action)
        assertEquals("Android closes that page at once if it isn’t part of home", 0, page.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertFalse(Lock.ready(app))
        shadowOf(manager).setActiveAdmin(admin)
        assertTrue(Lock.ready(app))
        ShadowAlertDialog.reset()
        doubleTap()
        assertNull("asked again", ShadowAlertDialog.getLatestAlertDialog())
        assertNull("went black instead", shadowOf(app).nextStartedActivity)
        Lock.choose(app, "")
        assertFalse(manager.isAdminActive(admin))
    }

    @Test fun doubleTapGoesBlackAndPutsTheTimeoutBack() {
        val key = Settings.System.SCREEN_OFF_TIMEOUT
        fun timeout() = Settings.System.getInt(app.contentResolver, key)
        fun allowed(yes: Boolean) = shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode("android:write_settings", Process.myUid(), app.packageName, if (yes) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_ERRORED)
        Settings.System.putInt(app.contentResolver, key, 120_000)
        allowed(false)
        lockScreen()
        pressInDialog(AlertDialog.BUTTON_POSITIVE)
        assertEquals("android.settings.action.MANAGE_WRITE_SETTINGS", shadowOf(app).nextStartedActivity.action)
        allowed(true)
        doubleTap()
        assertEquals(DarkActivity::class.java.name, shadowOf(app).nextStartedActivity.component!!.className)
        val dark = Robolectric.buildActivity(DarkActivity::class.java).setup()
        assertEquals(10_000, timeout())
        dark.pause().stop()
        assertEquals(120_000, timeout())
        assertTrue(dark.get().isFinishing)
        // Killed while black: coming home puts it back.
        Robolectric.buildActivity(DarkActivity::class.java).setup()
        assertEquals(10_000, timeout())
        controller.pause().stop().start().resume()
        assertEquals(120_000, timeout())
    }
}
