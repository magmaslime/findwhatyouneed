package com.magmaslime.promptlauncher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/** Turns the screen off for the lock gesture. It is told nothing about what is on the screen. */
class Locker : AccessibilityService() {
    override fun onServiceConnected() { here = this }
    override fun onUnbind(intent: Intent?): Boolean { here = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        private var here: Locker? = null

        /** False if it isn't switched on. */
        fun lock(): Boolean = Build.VERSION.SDK_INT >= 28 && here?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
    }
}
