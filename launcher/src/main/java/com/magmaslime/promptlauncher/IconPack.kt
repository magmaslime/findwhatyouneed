package com.magmaslime.promptlauncher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/** Icons from an installed icon pack, in the format nearly all packs use: appfilter.xml. */
class IconPack private constructor(private val pkg: String, private val res: Resources, private val names: Map<String, String>) {
    @SuppressLint("DiscouragedApi")
    fun icon(c: ComponentName): Drawable? = try {
        names[c.flattenToString()]?.let { res.getIdentifier(it, "drawable", pkg) }?.takeIf { it != 0 }?.let { res.getDrawable(it, null) }
    } catch (_: Exception) {
        null
    }

    companion object {
        /** Package name to label. */
        fun installed(context: Context): List<Pair<String, String>> =
            listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")
                .flatMap { context.packageManager.queryIntentActivities(Intent(it), 0) }
                .map { it.activityInfo.packageName to it.loadLabel(context.packageManager).toString() }
                .distinctBy { it.first }.sortedBy { it.second.lowercase() }

        @SuppressLint("DiscouragedApi")
        fun load(context: Context, pkg: String): IconPack? = try {
            val res = context.packageManager.getResourcesForApplication(pkg)
            val id = res.getIdentifier("appfilter", "xml", pkg)
            if (id != 0) res.getXml(id).use { IconPack(pkg, res, read(it)) }
            else res.assets.open("appfilter.xml").use { file ->
                IconPack(pkg, res, read(XmlPullParserFactory.newInstance().newPullParser().apply { setInput(file, null) }))
            }
        } catch (_: Exception) {
            null
        }

        fun read(xml: XmlPullParser): Map<String, String> {
            val names = HashMap<String, String>()
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType != XmlPullParser.START_TAG || xml.name != "item") continue
                val name = xml.getAttributeValue(null, "drawable") ?: continue
                val inside = xml.getAttributeValue(null, "component")?.substringAfter("ComponentInfo{", "")?.substringBefore('}') ?: continue
                ComponentName.unflattenFromString(inside)?.let { names.putIfAbsent(it.flattenToString(), name) }
            }
            return names
        }
    }
}
