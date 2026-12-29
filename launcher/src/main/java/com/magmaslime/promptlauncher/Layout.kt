package com.magmaslime.promptlauncher

import org.json.JSONArray
import org.json.JSONObject

data class Theme(
    val background: String = "#33000000",
    val background2: String? = null,
    val text: String = "#FFFFFF",
    val accent: String = "#D97757",
    val font: String = "sans",
    val iconShape: String = "original",
    val iconSize: Double = 1.0,
    val grayscale: Boolean = false,
    val labels: Boolean = true,
    /** Paints every icon in shades of this colour. */
    val tint: String? = null,
)

data class Item(
    val type: String,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val app: String? = null,
    val apps: List<String> = emptyList(),
    val text: String? = null,
    val format: String? = null,
    val show: String? = null,
    val color: String? = null,
    val bg: String? = null,
    val radius: Int = 16,
    val size: Int? = null,
    val align: String = "center",
    /** Android's number for another app's widget. */
    val widget: Int? = null,
    /** Which of the app's shortcuts this opens. */
    val shortcut: String? = null,
    /** The widgets in a stack, by type. */
    val cards: List<String> = emptyList(),
) {
    fun overlaps(o: Item) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h

    /** Stays the same when an item moves or changes size, so that it can be seen travelling. */
    fun identity() = when (type) {
        "app" -> "app:$app"
        "folder", "text", "photo", "countdown" -> "$type:$text"
        "stack" -> "stack:$cards"
        "widget" -> "widget:$widget"
        "shortcut" -> "shortcut:$shortcut"
        else -> type
    }

    companion object {
        /** A single app that has no place yet. */
        fun app(id: String) = Item("app", 0, 0, 1, 1, app = id)
    }
}

data class Page(val cols: Int, val rows: Int, val items: List<Item>) {
    /** True if [item] is inside the grid and touches nothing except the item at [ignore]. */
    fun fits(item: Item, ignore: Int = -1): Boolean =
        item.x >= 0 && item.y >= 0 && item.w >= 1 && item.h >= 1 &&
            item.x + item.w <= cols && item.y + item.h <= rows &&
            items.withIndex().none { (i, o) -> i != ignore && o.overlaps(item) }

    /** [item] moved to the first gap that holds it, or null if the page is full. */
    fun place(item: Item): Item? {
        for (y in 0..rows - item.h) for (x in 0..cols - item.w) {
            val moved = item.copy(x = x, y = y)
            if (fits(moved)) return moved
        }
        return null
    }
}

data class Layout(
    val theme: Theme,
    val pages: List<Page>,
    val dock: List<String>,
    /** swipeUp / swipeDown / doubleTap -> drawer, search, ask, notifications, lock, none or app:<id> */
    val gestures: Map<String, String>,
) {
    fun toJson(): JSONObject {
        val t = JSONObject()
            .put("background", theme.background)
            .putOpt("background2", theme.background2)
            .put("text", theme.text)
            .put("accent", theme.accent)
            .put("font", theme.font)
            .put("iconShape", theme.iconShape)
            .put("iconSize", theme.iconSize)
            .put("grayscale", theme.grayscale)
            .put("labels", theme.labels)
            .putOpt("tint", theme.tint)
        val ps = JSONArray()
        for (p in pages) {
            val items = JSONArray()
            for (i in p.items) {
                val o = JSONObject().put("type", i.type)
                    .put("x", i.x).put("y", i.y).put("w", i.w).put("h", i.h)
                    .putOpt("app", i.app).putOpt("text", i.text).putOpt("format", i.format)
                    .putOpt("show", i.show).putOpt("color", i.color).putOpt("bg", i.bg)
                    .putOpt("size", i.size).putOpt("widget", i.widget).putOpt("shortcut", i.shortcut)
                if (i.apps.isNotEmpty()) o.put("apps", JSONArray(i.apps))
                if (i.cards.isNotEmpty()) o.put("cards", JSONArray(i.cards))
                if (i.radius != 16) o.put("radius", i.radius)
                if (i.align != "center") o.put("align", i.align)
                items.put(o)
            }
            ps.put(JSONObject().put("cols", p.cols).put("rows", p.rows).put("items", items))
        }
        return JSONObject().put("theme", t).put("pages", ps)
            .put("dock", JSONArray(dock)).put("gestures", JSONObject(gestures))
    }

    companion object {
        val TYPES = setOf(
            "app", "folder", "list", "clock", "date", "battery", "text", "ask", "search", "drawer",
            "calendar", "analog", "suggestions", "widget", "shortcut",
            "hero", "music", "weather", "rings",
            "stack", "brief", "screentime", "breathe", "countdown", "photo", "controls",
        )
        val CARDS = listOf("weather", "calendar", "analog", "rings", "screentime", "breathe", "countdown", "brief")
        val GESTURES = listOf("swipeUp", "swipeDown", "doubleTap")
        val FONTS = setOf("sans", "light", "condensed", "serif", "mono")
        val SHAPES = setOf("original", "circle", "rounded", "square")

        /** The most there can be. Dragging apps by hand fills the dock only up to [Edit.DOCK_SIZE]. */
        const val PAGES = 8
        const val DOCK = 7

        /** See [LayoutReader]. */
        fun parse(json: JSONObject, known: Set<String>?): Parsed = LayoutReader(known).read(json)
    }
}
