package com.magmaslime.promptlauncher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What was read, and what was wrong with it. */
class Parsed(val layout: Layout, val problems: List<String>)

/**
 * Reads a layout that anyone may have written. What comes out can always be drawn: anything wrong is repaired or
 * left out, and described in [problems]. [known] is the set of installed app ids; null skips that check.
 */
class LayoutReader(private val known: Set<String>?) {
    private val problems = mutableListOf<String>()

    /** Other apps' widgets that have a place already. */
    private val widgets = mutableSetOf<Int>()

    fun read(json: JSONObject): Parsed {
        val theme = theme(json.optJSONObject("theme") ?: JSONObject())
        val pages = pages(json.optJSONArray("pages") ?: JSONArray())
        val dock = apps(json.optJSONArray("dock"), "dock")
        if (dock.size > Layout.DOCK) problems += "dock: at most ${Layout.DOCK} apps"
        val gestures = gestures(json.optJSONObject("gestures") ?: JSONObject())
        return Parsed(Layout(theme, pages, dock.take(Layout.DOCK), gestures), problems)
    }

    private fun theme(t: JSONObject): Theme {
        val usual = Theme()
        return Theme(
            background = colour(t, "background", "theme") ?: usual.background,
            background2 = colour(t, "background2", "theme"),
            text = if (t.str("text") == "auto") "auto" else colour(t, "text", "theme") ?: usual.text,
            accent = colour(t, "accent", "theme") ?: usual.accent,
            font = choice(t, "font", Layout.FONTS, "theme") ?: usual.font,
            iconShape = choice(t, "iconShape", Layout.SHAPES, "theme") ?: usual.iconShape,
            iconSize = t.optDouble("iconSize", 1.0).let { if (it.isNaN()) 1.0 else it.coerceIn(0.5, 2.0) },
            grayscale = t.optBoolean("grayscale", false),
            labels = t.optBoolean("labels", true),
            tint = colour(t, "tint", "theme"),
        )
    }

    private fun pages(a: JSONArray): List<Page> {
        if (a.length() == 0) problems += "pages: at least one page is needed"
        if (a.length() > Layout.PAGES) problems += "pages: at most ${Layout.PAGES} pages"
        return a.objects().filter { (i, _) -> i < Layout.PAGES }.map { (i, p) -> page(p, "pages[$i]") }.ifEmpty { listOf(Page(4, 7, emptyList())) }
    }

    private fun page(p: JSONObject, where: String): Page {
        var page = Page(p.optInt("cols", 4).coerceIn(Layout.COLS), p.optInt("rows", 7).coerceIn(Layout.ROWS), emptyList())
        for ((i, o) in p.optJSONArray("items").objects()) {
            val at = "$where.items[$i]"
            val item = item(o, page, at)?.let { placed(it, page, at) } ?: continue
            item.widget?.let { widgets += it }
            page = page.copy(items = page.items + item)
        }
        return page
    }

    /** Where it wants to be, or in the first gap that holds it. */
    private fun placed(item: Item, page: Page, where: String): Item? {
        if (page.fits(item)) return item
        fun Item.spot() = "x=$x y=$y w=$w h=$h"
        val hit = page.items.firstOrNull { it.overlaps(item) }
        problems += "$where: ${item.type} at ${item.spot()} " +
            if (hit != null) "overlaps the ${hit.type} at ${hit.spot()}" else "is outside the ${page.cols}x${page.rows} grid"
        return page.place(item)
    }

    /** Null if nothing can be made of it. */
    private fun item(o: JSONObject, page: Page, where: String): Item? {
        val type = o.optString("type")
        if (type !in Layout.TYPES) return wrong("$where.type", "\"$type\" is not one of ${Layout.TYPES.joinToString()}")
        val bare = Item(type, o.optInt("x"), o.optInt("y"), o.optInt("w", 1).coerceIn(1, page.cols), o.optInt("h", 1).coerceIn(1, page.rows))
        return filled(bare, o, where)?.copy(
            text = o.str("text")?.take(500),
            format = o.str("format")?.take(60)?.let { format(it, type, "$where.format") },
            show = choice(o, "show", SHOW, where),
            color = colour(o, "color", where),
            bg = colour(o, "bg", where),
            radius = o.optInt("radius", 16).coerceIn(0, 200),
            size = if (o.has("size")) o.optInt("size", 16).coerceIn(8, 200) else null,
            align = choice(o, "align", ALIGN, where) ?: "center",
        )
    }

    /** With what only its type has, and can't do without. */
    private fun filled(item: Item, o: JSONObject, where: String): Item? = when (item.type) {
        "app" -> app(o.optString("app"), "$where.app")?.let { item.copy(app = it) }
        "shortcut" -> app(o.optString("app"), "$where.app")?.let { app ->
            o.str("shortcut")?.let { item.copy(app = app, shortcut = it) } ?: wrong("$where.shortcut", "missing; shortcuts can only be moved, not made")
        }
        "folder", "list" -> apps(o.optJSONArray("apps"), "$where.apps").let { if (it.isEmpty()) wrong("$where.apps", "needs at least one installed app") else item.copy(apps = it) }
        "widget" -> o.optInt("widget").let {
            if (it <= 0 || it in widgets) wrong("$where.widget", "must be the number of a widget already on the screen, used once") else item.copy(widget = it)
        }
        "stack" -> o.optJSONArray("cards").strings().filter { it in Layout.CARDS }.distinct().let {
            if (it.size < 2) wrong("$where.cards", "needs at least two of ${Layout.CARDS.joinToString()}") else item.copy(cards = it)
        }
        else -> item
    }

    private fun gestures(g: JSONObject): Map<String, String> {
        val all = mutableMapOf("swipeUp" to "drawer", "swipeDown" to "ask", "doubleTap" to "none")
        for (k in Layout.GESTURES) {
            val v = g.str(k) ?: continue
            val does = when {
                v in DOES -> v
                v.startsWith("app:") -> app(v.removePrefix("app:"), "gestures.$k")?.let { "app:$it" }
                else -> wrong("gestures.$k", "\"$v\" is not ${DOES.joinToString()} or app:<id>")
            }
            if (does != null) all[k] = does
        }
        return all
    }

    // ---- single values

    private fun wrong(where: String, what: String): Nothing? {
        problems += "$where: $what"
        return null
    }

    private fun format(f: String, type: String, where: String): String? = when {
        type == "countdown" && !DATE.matches(f) -> wrong(where, "\"$f\" is not a date like 2027-03-31")
        type == "photo" && !Photos.FORMAT.matches(f) -> wrong(where, "\"$f\" is not a number up to 999, week or month, each with or without \" all\" after it")
        else -> f
    }

    private fun colour(o: JSONObject, key: String, where: String): String? {
        val v = o.str(key) ?: return null
        return if (COLOUR.matches(v)) v else wrong("$where.$key", "\"$v\" is not #RRGGBB or #AARRGGBB")
    }

    private fun choice(o: JSONObject, key: String, allowed: Set<String>, where: String): String? {
        val v = o.str(key) ?: return null
        return if (v in allowed) v else wrong("$where.$key", "\"$v\" is not one of ${allowed.joinToString()}")
    }

    private fun app(id: String, where: String): String? = if (known == null || id in known) id else wrong(where, "no installed app has the id \"$id\"")
    private fun apps(a: JSONArray?, where: String) = a.strings().mapIndexedNotNull { i, id -> app(id, "$where[$i]") }.distinct()

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
    private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    /** With the position of each, for saying where something is wrong. */
    private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).mapNotNull { i -> optJSONObject(i)?.let { i to it } }

    companion object {
        private val DATE = Regex("\\d{4}-\\d{1,2}-\\d{1,2}")
        private val COLOUR = Regex("#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
        private val SHOW = setOf("icon", "text", "both")
        private val ALIGN = setOf("left", "center", "right")
        private val DOES = listOf("drawer", "search", "ask", "notifications", "lock", "none")

        /** Pulls the layout out of a chat reply that may have prose or code fences around it. */
        fun find(reply: String): JSONObject? {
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
    }
}
