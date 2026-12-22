package com.magmaslime.promptlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import android.widget.Toast

/**
 * [id] is what layouts use: the package name, or package/activity for the second and later icons
 * of a package that has several.
 */
class App(val id: String, val label: String, val info: LauncherActivityInfo) {
    val component: ComponentName get() = info.componentName
}

class Apps(private val context: Context) {
    private val service = context.getSystemService(LauncherApps::class.java)
    private val icons = HashMap<String, Bitmap>()

    /** Sorted by name. */
    var all: List<App> = emptyList()
        private set
    private var byId: Map<String, App> = emptyMap()

    val names: Map<String, String> get() = all.associate { it.id to it.label }
    val ids: Set<String> get() = byId.keys

    operator fun get(id: String): App? = byId[id]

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

    fun watch(callback: LauncherApps.Callback) = service.registerCallback(callback)

    fun unwatch(callback: LauncherApps.Callback) = service.unregisterCallback(callback)

    fun open(app: App) = attempt { service.startMainActivity(app.component, Process.myUserHandle(), null, null) }

    fun details(app: App) = attempt { service.startAppDetailsActivity(app.component, Process.myUserHandle(), null, null) }

    fun uninstall(app: App) = attempt {
        context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.component.packageName)))
    }

    private fun attempt(action: () -> Unit) {
        try {
            action()
        } catch (_: Exception) {
            Toast.makeText(context, "Couldn't open that app", Toast.LENGTH_SHORT).show()
        }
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
        val raw = try {
            app.info.getBadgedIcon(0)
        } catch (_: Exception) {
            context.packageManager.defaultActivityIcon
        }
        draw(raw, shape)
    }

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
        val corner = when (shape) {
            "circle" -> f / 2
            "rounded" -> f * 0.24f
            else -> f * 0.04f
        }
        canvas.clipPath(Path().apply { addRoundRect(0f, 0f, f, f, corner, corner, Path.Direction.CW) })
        if (icon is AdaptiveIconDrawable) {
            // Adaptive layers are 108 units wide with the middle 72 visible.
            val extra = px / 4
            for (layer in listOfNotNull(icon.background, icon.foreground)) {
                layer.setBounds(-extra, -extra, px + extra, px + extra)
                layer.draw(canvas)
            }
        } else {
            canvas.drawColor(Color.WHITE)
            val inset = px / 8
            icon.setBounds(inset, inset, px - inset, px - inset)
            icon.draw(canvas)
        }
        return bitmap
    }
}
