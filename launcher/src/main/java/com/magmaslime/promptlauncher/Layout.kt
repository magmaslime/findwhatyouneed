package com.magmaslime.promptlauncher

import org.json.JSONArray
import org.json.JSONException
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
    /** swipeUp / swipeDown / doubleTap -> drawer, search, ask, notifications, none or app:<id> */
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
        private val DATE = Regex("\\d{4}-\\d{1,2}-\\d{1,2}")
        val GESTURES = listOf("swipeUp", "swipeDown", "doubleTap")
        val FONTS = setOf("sans", "light", "condensed", "serif", "mono")
        val SHAPES = setOf("original", "circle", "rounded", "square")
        private val COLOR = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

        /** Pulls the layout object out of a chat reply that may have prose or code fences around it. */
        fun extractJson(reply: String): JSONObject? {
            var start = reply.indexOf('{')
            while (start >= 0) {
                val end = matchingBrace(reply, start) ?: return null
                try {
                    val o = JSONObject(reply.substring(start, end + 1))
                    if (o.has("pages")) return o
                    o.optJSONObject("layout")?.let { if (it.has("pages")) return it }
                } catch (_: JSONException) {
                    // Prose with a brace in it; keep looking.
                }
                start = reply.indexOf('{', start + 1)
            }
            return null
        }

        private fun matchingBrace(s: String, start: Int): Int? {
            var depth = 0
            var quoted = false
            var i = start
            while (i < s.length) {
                val c = s[i]
                if (quoted) {
                    if (c == '\\') i++ else if (c == '"') quoted = false
                } else when (c) {
                    '"' -> quoted = true
                    '{' -> depth++
                    '}' -> if (--depth == 0) return i
                }
                i++
            }
            return null
        }

        /**
         * Always returns a layout that can be drawn. Anything wrong is repaired or left out and
         * described in [Parsed.problems]. [known] is the set of installed app ids; null skips that check.
         */
        fun parse(json: JSONObject, known: Set<String>?): Parsed {
            val problems = mutableListOf<String>()

            fun color(o: JSONObject, key: String, where: String): String? {
                val v = o.str(key) ?: return null
                if (COLOR.matches(v)) return v
                problems += "$where.$key: \"$v\" is not #RRGGBB or #AARRGGBB"
                return null
            }

            fun choice(o: JSONObject, key: String, allowed: Set<String>, where: String): String? {
                val v = o.str(key) ?: return null
                if (v in allowed) return v
                problems += "$where.$key: \"$v\" is not one of ${allowed.joinToString()}"
                return null
            }

            fun app(id: String, where: String): String? {
                if (known == null || id in known) return id
                problems += "$where: no installed app has the id \"$id\""
                return null
            }

            fun appList(a: JSONArray?, where: String): List<String> =
                (0 until (a?.length() ?: 0)).mapNotNull { i -> app(a!!.optString(i), "$where[$i]") }.distinct()

            val t = json.optJSONObject("theme") ?: JSONObject()
            val d = Theme()
            val theme = Theme(
                background = color(t, "background", "theme") ?: d.background,
                background2 = color(t, "background2", "theme"),
                text = if (t.str("text") == "auto") "auto" else color(t, "text", "theme") ?: d.text,
                accent = color(t, "accent", "theme") ?: d.accent,
                font = choice(t, "font", FONTS, "theme") ?: d.font,
                iconShape = choice(t, "iconShape", SHAPES, "theme") ?: d.iconShape,
                iconSize = t.optDouble("iconSize", 1.0).let { if (it.isNaN()) 1.0 else it.coerceIn(0.5, 2.0) },
                grayscale = t.optBoolean("grayscale", false),
                labels = t.optBoolean("labels", true),
                tint = color(t, "tint", "theme"),
            )

            val pages = mutableListOf<Page>()
            val ps = json.optJSONArray("pages") ?: JSONArray()
            if (ps.length() == 0) problems += "pages: at least one page is needed"
            if (ps.length() > 8) problems += "pages: at most 8 pages"
            for (pi in 0 until minOf(ps.length(), 8)) {
                val p = ps.optJSONObject(pi) ?: continue
                var page = Page(p.optInt("cols", 4).coerceIn(2, 12), p.optInt("rows", 7).coerceIn(3, 20), emptyList())
                val items = p.optJSONArray("items") ?: JSONArray()
                for (ii in 0 until items.length()) {
                    val o = items.optJSONObject(ii) ?: continue
                    val where = "pages[$pi].items[$ii]"
                    val type = o.optString("type")
                    if (type !in TYPES) {
                        problems += "$where.type: \"$type\" is not one of ${TYPES.joinToString()}"
                        continue
                    }
                    val appId = if (type == "app" || type == "shortcut") app(o.optString("app"), "$where.app") ?: continue else null
                    val apps = if (type == "folder" || type == "list") appList(o.optJSONArray("apps"), "$where.apps") else emptyList()
                    if ((type == "folder" || type == "list") && apps.isEmpty()) {
                        problems += "$where.apps: needs at least one installed app"
                        continue
                    }
                    val widget = if (type == "widget") o.optInt("widget") else null
                    if (widget != null && (widget <= 0 || (pages + page).any { p -> p.items.any { it.widget == widget } })) {
                        problems += "$where.widget: must be the number of a widget already on the screen, used once"
                        continue
                    }
                    val shortcut = if (type == "shortcut") o.str("shortcut") else null
                    if (type == "shortcut" && shortcut == null) {
                        problems += "$where.shortcut: missing; shortcuts can only be moved, not made"
                        continue
                    }
                    val given = o.optJSONArray("cards")
                    val cards = if (type == "stack") (0 until (given?.length() ?: 0)).map { given!!.optString(it) }.filter { it in CARDS }.distinct() else emptyList()
                    if (type == "stack" && cards.size < 2) {
                        problems += "$where.cards: needs at least two of ${CARDS.joinToString()}"
                        continue
                    }
                    if (type == "countdown") o.str("format")?.let {
                        if (!DATE.matches(it)) {
                            problems += "$where.format: \"$it\" is not a date like 2027-03-31"
                            o.remove("format")
                        }
                    }
                    var item = Item(
                        type = type,
                        x = o.optInt("x"), y = o.optInt("y"),
                        w = o.optInt("w", 1).coerceIn(1, page.cols), h = o.optInt("h", 1).coerceIn(1, page.rows),
                        app = appId, apps = apps,
                        text = o.str("text")?.take(500), format = o.str("format")?.take(60),
                        show = choice(o, "show", setOf("icon", "text", "both"), where),
                        color = color(o, "color", where), bg = color(o, "bg", where),
                        radius = o.optInt("radius", 16).coerceIn(0, 200),
                        size = if (o.has("size")) o.optInt("size", 16).coerceIn(8, 200) else null,
                        align = choice(o, "align", setOf("left", "center", "right"), where) ?: "center",
                        widget = widget, shortcut = shortcut, cards = cards,
                    )
                    if (!page.fits(item)) {
                        val hit = page.items.firstOrNull { it.overlaps(item) }
                        problems += "$where: $type at x=${item.x} y=${item.y} w=${item.w} h=${item.h} " +
                            (if (hit != null) "overlaps the ${hit.type} at x=${hit.x} y=${hit.y} w=${hit.w} h=${hit.h}"
                            else "is outside the ${page.cols}x${page.rows} grid")
                        item = page.place(item) ?: continue
                    }
                    page = page.copy(items = page.items + item)
                }
                pages += page
            }
            if (pages.isEmpty()) pages += Page(4, 7, emptyList())

            val dock = appList(json.optJSONArray("dock"), "dock")
            if (dock.size > 7) problems += "dock: at most 7 apps"

            val g = json.optJSONObject("gestures") ?: JSONObject()
            val gestures = mutableMapOf("swipeUp" to "drawer", "swipeDown" to "ask", "doubleTap" to "none")
            for (k in GESTURES) {
                val v = g.str(k) ?: continue
                when {
                    v == "drawer" || v == "search" || v == "ask" || v == "notifications" || v == "lock" || v == "none" -> gestures[k] = v
                    v.startsWith("app:") -> app(v.removePrefix("app:"), "gestures.$k")?.let { gestures[k] = "app:$it" }
                    else -> problems += "gestures.$k: \"$v\" is not drawer, search, ask, notifications, lock, none or app:<id>"
                }
            }
            return Parsed(Layout(theme, pages, dock.take(7), gestures), problems)
        }

        private fun JSONObject.str(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    }
}

data class Parsed(val layout: Layout, val problems: List<String>)
