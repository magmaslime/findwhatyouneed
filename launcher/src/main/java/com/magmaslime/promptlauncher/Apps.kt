package com.magmaslime.promptlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.MediaStore
import android.view.View
import android.widget.Toast
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * [id] is what layouts use: the package name, or package/activity for the second and later icons
 * of a package that has several.
 */
class App(val id: String, val label: String, val info: LauncherActivityInfo) {
    val component: ComponentName get() = info.componentName
}

/** Something [app] does when asked from outside, such as writing to one [person]. It offers that since it was [made]. [picture] is not for the main thread. */
class Quick(val app: String, val id: String, val name: String, val person: Boolean, val made: Long = 0, val picture: () -> Bitmap?)

class Apps(private val context: Context) {
    private val service = context.getSystemService(LauncherApps::class.java)
    private val icons = ConcurrentHashMap<String, Bitmap>()

    /** Sorted by name. */
    var all: List<App> = emptyList()
        private set
    private var byId: Map<String, App> = emptyMap()

    val names: Map<String, String> get() = all.associate { it.id to it.label }
    val ids: Set<String> get() = byId.keys

    operator fun get(id: String): App? = byId[id]

    private var pack: IconPack? = null

    /** An icon pack's package name, or empty for the apps' own icons. */
    fun usePack(pkg: String) {
        pack = if (pkg.isEmpty()) null else IconPack.load(context, pkg)
        icons.clear()
    }

    fun reload() {
        icons.clear()
        val seen = HashSet<String>()
        all = service.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != context.packageName }
            .map {
                val pkg = it.componentName.packageName
                val id = if (seen.add(pkg)) pkg else it.componentName.flattenToShortString()
                App(id, it.label?.toString().orEmpty().ifEmpty { pkg }, it)
            }
            .sortedBy { it.label.lowercase() }
        byId = all.associateBy { it.id }
    }

    /** Other home screen apps: installed, but never what someone at home is looking for. */
    val launchers: Set<String> by lazy {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet() - "com.android.settings"
    }

    /** The app that makes calls. */
    fun phone(): String? = (listOf("com.samsung.android.dialer") + listOfNotNull(
        context.packageManager.resolveActivity(Intent(Intent.ACTION_DIAL), 0)?.activityInfo?.packageName,
    )).firstOrNull { it in byId }

    fun watch(callback: LauncherApps.Callback) = service.registerCallback(callback)

    fun unwatch(callback: LauncherApps.Callback) = service.unregisterCallback(callback)

    /** Opens an app; its window grows out of [from] when given. */
    fun open(app: App, from: View?): Boolean = attempt { service.startMainActivity(app.component, Process.myUserHandle(), null, from?.growing()) }

    private var drawn: Pair<List<App>, String>? = null

    /** Every icon has been drawn. */
    @Volatile var ready = false
        private set

    /** Draws every icon ahead of time so scrolling never has to wait for one. [then] is called, on any thread, once they are there. */
    fun preload(shape: String, then: () -> Unit) {
        val list = all
        if (drawn == list to shape && icons.isNotEmpty()) return then()
        drawn = list to shape
        ready = false
        thread(priority = Thread.MIN_PRIORITY) {
            for (a in list) icon(a, shape)
            ready = true
            then()
        }
    }

    fun details(app: App) = attempt { service.startAppDetailsActivity(app.component, Process.myUserHandle(), null, null) }

    fun uninstall(app: App) = attempt {
        context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.component.packageName)))
    }

    /** The phone's own word for this kind of app, such as "Games". Used to name new folders. */
    fun category(id: String): String? = try {
        ApplicationInfo.getCategoryTitle(context, this[id]!!.info.applicationInfo.category)?.toString()
    } catch (_: Exception) {
        null
    }

    fun removable(app: App) = try {
        app.info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0
    } catch (_: Exception) {
        true
    }

    /** What the app offers when held, such as "New message". Android only tells the default launcher. */
    fun shortcuts(app: App): List<Quick> = offers(app).map(::quick)

    fun offers(app: App): List<ShortcutInfo> = offers(ShortcutQuery().setPackage(app.component.packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_DYNAMIC or ShortcutQuery.FLAG_MATCH_MANIFEST))
        .filter { it.isEnabled }.sortedBy { it.rank }.take(4)

    /** One of them that has a place of its own on the home screen. */
    fun pinned(pkg: String, id: String): Quick? = pin(pkg, id)?.let(::quick)

    private fun pin(pkg: String, id: String) = offers(ShortcutQuery().setPackage(pkg).setShortcutIds(listOf(id)).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED)).firstOrNull()

    private fun offers(which: ShortcutQuery): List<ShortcutInfo> = try {
        if (service.hasShortcutHostPermission()) service.getShortcuts(which, Process.myUserHandle()).orEmpty() else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    /** Only what things can be shared with has a category: people and groups. */
    private fun quick(s: ShortcutInfo) = Quick(s.`package`, s.id, s.shortLabel.toString(), !s.categories.isNullOrEmpty(), s.lastChangedTimestamp) { service.getShortcutIconDrawable(s, 0)?.let { round(it) } }

    fun shortcutIcon(pkg: String, id: String, shape: String): Bitmap? = icons["$pkg/$id|$shape"] ?: try {
        pin(pkg, id)?.let { service.getShortcutIconDrawable(it, 0) }?.let { draw(it, shape) }?.also { icons["$pkg/$id|$shape"] = it }
    } catch (_: Exception) {
        null
    }

    /** Does what [q] says. If that fails, somebody else tells so when it is to be [quiet]. In a [window] of its own, what else the app has open doesn't matter. */
    fun start(q: Quick, from: View?, quiet: Boolean = false, window: Boolean = false) = attempt(quiet) {
        val how = from?.growing() ?: Bundle()
        // Android listens to this, but has no name for it that apps can use.
        if (window) how.putBoolean("android:activity.applyMultipleTaskFlagForShortcut", true)
        service.startShortcut(q.app, q.id, null, how, Process.myUserHandle())
    }

    /** Does what [q] says, and tells what that asks its app for. */
    fun look(q: Quick, from: View?, seen: (Intent) -> Unit): Boolean = Build.VERSION.SDK_INT >= 31 && try {
        service.getShortcutIntent(q.app, q.id, null, Process.myUserHandle())?.let { context.follow(it, from, seen) } == true
    } catch (_: Exception) {
        false
    }

    /**
     * Does what [q] says on top of the first screen of its [app], and closes what else is open there, as Android itself does for what an app always offers.
     * Otherwise an app that was once started with this very wish only comes back as it was left, whatever it showed by then.
     */
    fun fresh(app: App, q: Quick, from: View?): Boolean {
        // The screen of a call has to stay.
        if (context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL)
            attempt(quiet = true) { context.startActivity(Intent.makeRestartActivityTask(app.component), from?.growing()) }
        return start(q, from, quiet = true)
    }

    private fun attempt(quiet: Boolean = false, action: () -> Unit): Boolean = try {
        action()
        true
    } catch (_: Exception) {
        if (!quiet) Toast.makeText(context, "Couldn’t open that app", Toast.LENGTH_SHORT).show()
        false
    }

    /** Phone, messages, browser and camera: whichever ones exist. */
    fun favourites(): List<String> = listOf(
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
    ).mapNotNull { context.packageManager.resolveActivity(it, 0)?.activityInfo?.packageName }
        .filter { it in byId }.distinct()

    fun icon(app: App, shape: String): Bitmap = icons.getOrPut(app.id + "|" + shape) {
        pack?.icon(app.component)?.let { return@getOrPut draw(it, "original") }
        val raw = try {
            app.info.getBadgedIcon(0)
        } catch (_: Exception) {
            context.packageManager.defaultActivityIcon
        }
        draw(raw, shape)
    }

    /** [picture] cut to a circle, the way faces are shown. */
    fun round(picture: Drawable) = draw(picture, "circle")

    private fun draw(icon: Drawable, shape: String): Bitmap {
        val px = 192
        val f = px.toFloat()
        val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (shape == "original") {
            icon.setBounds(0, 0, px, px)
            icon.draw(canvas)
            return bitmap
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val outline = outline(shape, f)
        // Drawn as a layer and then cut with an anti-aliased shape; clipping alone leaves jagged edges.
        canvas.saveLayer(0f, 0f, f, f, null)
        if (icon is AdaptiveIconDrawable) {
            // Adaptive layers are 108 units wide with the middle 72 visible.
            val extra = px / 4
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-extra, -extra, px + extra, px + extra)
                layer.draw(canvas)
            }
        } else {
            val probe = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            icon.setBounds(0, 0, px, px)
            icon.draw(Canvas(probe))
            // Old-style icons that aren't full squares sit on a white tile instead.
            val edge = px / 14
            val full = listOf(edge to px / 2, px - 1 - edge to px / 2, px / 2 to edge, px / 2 to px - 1 - edge)
                .all { (x, y) -> Color.alpha(probe.getPixel(x, y)) > 240 }
            if (full) canvas.drawBitmap(probe, 0f, 0f, null) else {
                canvas.drawColor(Color.WHITE)
                val inset = px / 8
                icon.setBounds(inset, inset, px - inset, px - inset)
                icon.draw(canvas)
            }
        }
        // A hint of an edge, so white icons don't melt into a pale wallpaper.
        canvas.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = 0x1F000000 })
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.saveLayer(0f, 0f, f, f, paint)
        canvas.drawPath(outline, Paint(Paint.ANTI_ALIAS_FLAG))
        canvas.restore()
        canvas.restore()
        return bitmap
    }

    private fun outline(shape: String, f: Float) = Path().apply {
        when (shape) {
            "circle" -> addOval(0f, 0f, f, f, Path.Direction.CW)
            "square" -> addRoundRect(0f, 0f, f, f, f * 0.05f, f * 0.05f, Path.Direction.CW)
            else -> {
                // A superellipse: corners flow into the sides instead of starting abruptly.
                val r = f / 2
                for (i in 0 until 180) {
                    val a = i * 2 * Math.PI / 180
                    val x = r + r * Math.signum(cos(a)) * abs(cos(a)).pow(0.4)
                    val y = r + r * Math.signum(sin(a)) * abs(sin(a)).pow(0.4)
                    if (i == 0) moveTo(x.toFloat(), y.toFloat()) else lineTo(x.toFloat(), y.toFloat())
                }
                close()
            }
        }
    }
}
