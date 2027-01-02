package com.magmaslime.promptlauncher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import kotlin.math.ceil

/** Other apps' widgets. Adding one can take two stops: Android's permission question and the widget's own set-up screen. */
class HostedWidgets(private val activity: Activity, private val onReady: (Item) -> Unit) {
    private val manager = AppWidgetManager.getInstance(activity)
    private val host = AppWidgetHost(activity.applicationContext, 1)
    private val views = HashMap<Int, AppWidgetHostView>()
    private var pending = 0
    private var cell = 1f to 1f
    private var grid = 4 to 6

    fun start() = quietly { host.startListening() }
    fun stop() = quietly { host.stopListening() }

    /** Forgets widgets that neither the screen nor undo can bring back. */
    fun tidy(keep: Set<Int>) = quietly { host.appWidgetIds.filter { it !in keep }.forEach { host.deleteAppWidgetId(it) } }

    fun all(): List<AppWidgetProviderInfo> = try {
        manager.installedProviders.filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
    } catch (_: Exception) {
        emptyList()
    }

    /** The widget one of our numbers stands for; null if it is not ours. */
    fun owner(id: Int): String? = quietly { if (id in host.appWidgetIds) manager.getAppWidgetInfo(id)?.provider?.flattenToString() else null }

    /** Widget views are kept, so redrawing the home screen doesn't make them flicker. */
    fun view(id: Int): View {
        val info = quietly { manager.getAppWidgetInfo(id) }
        val made = if (info == null) null else views[id] ?: quietly { host.createView(activity.applicationContext, id, info) }
        if (made == null) return activity.words("This widget is no longer available", 14f, 0xB3FFFFFF.toInt()).apply { gravity = Gravity.CENTER }
        (made.parent as? ViewGroup)?.removeView(made)
        if (views.put(id, made) == null) {
            val tell = Runnable {
                val w = (made.width / made.unit).toInt()
                val h = (made.height / made.unit).toInt()
                @Suppress("DEPRECATION")
                quietly { made.updateAppWidgetSize(null, w, h, w, h) }
            }
            made.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) {
                    v.removeCallbacks(tell)
                    // While it is pulled by its corner the size changes all the time. The other app only needs the last one.
                    v.postDelayed(tell, if (or == ol) 0 else 200)
                }
            }
        }
        return made
    }

    fun cells(info: AppWidgetProviderInfo, cellW: Float, cellH: Float, cols: Int, rows: Int): Pair<Int, Int> =
        ceil(info.minWidth / cellW - 0.15f).toInt().coerceIn(1, cols) to ceil(info.minHeight / cellH - 0.15f).toInt().coerceIn(1, rows)

    fun add(info: AppWidgetProviderInfo, cellW: Float, cellH: Float, cols: Int, rows: Int) {
        cell = cellW to cellH
        grid = cols to rows
        pending = quietly { host.allocateAppWidgetId() } ?: return
        if (quietly { manager.bindAppWidgetIdIfAllowed(pending, info.provider) } == true) configure() else {
            val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            @Suppress("DEPRECATION")
            if (quietly { activity.startActivityForResult(ask, Request.BIND) } == null) cancel()
        }
    }

    private fun configure() {
        val info = quietly { manager.getAppWidgetInfo(pending) } ?: return cancel()
        val optional = Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        if (info.configure == null || optional) return finish()
        // Some set-up screens refuse to open; the widget usually works without.
        quietly { host.startAppWidgetConfigureActivityForResult(activity, pending, 0, Request.CONFIGURE, null) } ?: finish()
    }

    private fun finish() {
        val id = pending
        val info = quietly { manager.getAppWidgetInfo(id) } ?: return cancel()
        pending = 0
        val (w, h) = cells(info, cell.first, cell.second, grid.first, grid.second)
        onReady(Item("widget", 0, 0, w, h, widget = id))
    }

    private fun cancel() {
        if (pending != 0) quietly { host.deleteAppWidgetId(pending) }
        pending = 0
    }

    /** True if [request] was one of ours. */
    fun result(request: Int, result: Int): Boolean {
        if (request != Request.BIND && request != Request.CONFIGURE) return false
        if (pending == 0) return true
        if (result != Activity.RESULT_OK) cancel() else if (request == Request.BIND) configure() else finish()
        return true
    }

    /** Null if Android or the other app objected. */
    private fun <T> quietly(action: () -> T): T? = try {
        action()
    } catch (_: Exception) {
        null
    }
}
