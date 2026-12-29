package com.magmaslime.promptlauncher

import android.annotation.TargetApi
import android.os.Build
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.inputmethod.InputMethodManager
import android.widget.EditText

/** The keyboard, which comes for the search box and for the name of a folder, and otherwise stays away. */
class Keyboard(private val home: HomeActivity) {
    private var up = false
    private val service get() = home.getSystemService(InputMethodManager::class.java)

    fun show(field: EditText) {
        field.requestFocus()
        service.showSoftInput(field, 0)
    }

    fun hide() {
        service.hideSoftInputFromWindow(home.root.windowToken, 0)
        // That only works for a box that still has the cursor. This always does.
        if (Build.VERSION.SDK_INT >= 30) home.root.windowInsetsController?.hide(WindowInsets.Type.ime())
        home.allApps.drawer?.rest()
    }

    /** Putting the keyboard away is the end of typing, however that was done. */
    fun changed(now: Boolean) {
        val was = up
        up = now
        if (was && !now) home.allApps.drawer?.rest()
        if (now && !was) stray()
    }

    /** Sends off a keyboard that came without a box to type in, for example late, after the drawer was shut again. */
    fun stray() {
        if (up && home.root.hasWindowFocus() && home.root.findFocus() !is EditText) hide()
    }

    /** Lets the search box ride up and down on the keyboard. */
    @TargetApi(30)
    inner class Ride : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
        /** Where the top of the keyboard is, or of the bar at the bottom, counted from below. */
        private var at = 0
        private var moving = false

        // Everything has been laid out for where it ends by the time it starts, so it has to be shown where it still is.
        override fun onPrepare(a: WindowInsetsAnimation) {
            if (!moving) at = home.insets.bottom
            moving = true
        }

        override fun onStart(a: WindowInsetsAnimation, b: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
            place()
            return b
        }

        override fun onProgress(i: WindowInsets, all: List<WindowInsetsAnimation>): WindowInsets {
            at = maxOf(i.getInsets(WindowInsets.Type.ime()).bottom, i.getInsets(WindowInsets.Type.systemBars()).bottom)
            place()
            return i
        }

        override fun onEnd(a: WindowInsetsAnimation) {
            moving = false
            at = home.insets.bottom
            place()
        }

        private fun place() {
            home.allApps.drawer?.ride((home.insets.bottom - at).toFloat())
        }
    }
}
