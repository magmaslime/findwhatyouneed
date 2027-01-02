package com.magmaslime.promptlauncher

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

// Becoming the phone's home screen.

/** The app that is the home screen now. */
fun Context.homeApp(): String? =
    packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

fun Context.isDefault() = homeApp() == packageName

fun HomeActivity.becomeDefault() {
    if (isDefault()) return toast("This is already your home screen")
    if (Build.VERSION.SDK_INT >= 29) {
        val roles = getSystemService(RoleManager::class.java)
        if (roles.isRoleAvailable(RoleManager.ROLE_HOME)) try {
            @Suppress("DEPRECATION")
            return startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), Request.HOME)
        } catch (_: Exception) {
            // On to the settings page.
        }
    }
    openHomeSettings()
}

/** Android can turn the request down without showing anything, so then its own settings page opens. */
fun HomeActivity.openHomeSettings() = when {
    startSafely(Intent(Settings.ACTION_HOME_SETTINGS)) -> toast("Choose Prompt Launcher here")
    startSafely(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) -> toast("Tap Home app, then Prompt Launcher")
    else -> toast("Open Settings → Apps → Choose default apps → Home app")
}

/** The strip at the top for as long as another app is the home screen. */
fun HomeActivity.homeBanner(close: () -> Unit) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    background = rounded(0xF2D97757.toInt(), 20 * unit)
    setPadding(dp(18), 0, dp(6), 0)
    addView(words("Set as home screen", 16f).apply {
        setPadding(0, dp(14), 0, dp(14))
        setOnClickListener { becomeDefault() }
    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    addView(words("✕", 16f).apply {
        contentDescription = "Not now"
        gravity = Gravity.CENTER
        setOnClickListener { close() }
    }, LinearLayout.LayoutParams(dp(44), dp(44)))
}
