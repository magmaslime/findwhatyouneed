package com.magmaslime.promptlauncher

/** The built-in iPhone-style home screen. Raise [VERSION] to give existing installs the new one (undo brings theirs back). */
object Preset {
    const val VERSION = 1

    private val DOCK = listOf("jp.naver.line.android", "com.whatsapp", "com.brave.browser", "com.anthropic.claude")
    private val HOME = listOf(
        "com.anthropic.aibo", "com.google.android.apps.bard", "com.ichi2.anki", "com.samsung.android.calendar",
        "app.revanced.android.youtube", "io.github.aedev.flow", "com.substack.app", "com.medium.reader",
        "com.sec.android.app.myfiles", "app.revanced.android.apps.youtube.music",
    )

    /** Suggested until there is enough use to go by. */
    val SUGGEST = listOf(
        "com.instagram.android", "com.facebook.orca", "com.facebook.katana", "com.supercell.clashroyale", "com.google.android.apps.maps",
        "com.sec.android.gallery3d", "com.sec.android.app.clockpackage", "com.sec.android.app.camera",
    )

    // Japanese services whose id and name don't give it away, and the reverse.
    private val ALSO_JAPANESE = setOf(
        "com.coke.cokeon", "com.dena.automotive.taxibell", "com.cpone.customer", "app.nerv", "com.fujifilm.fb.mcopy",
        "com.nifty.myhome.rent", "com.peace.NfcReader", "app.IDPhotoDL_2",
    )
    private val NOT_JAPANESE = setOf("jp.co.goodroid.hyper.busflow")
    private val KANA = Regex("[\\u3041-\\u30FA\\uFF66-\\uFF9D]")

    fun isJapanese(id: String, name: String) = id !in NOT_JAPANESE &&
        (id.startsWith("jp.") || ".jp." in id || id.startsWith("nhk.") || "docomo" in id || id in ALSO_JAPANESE || KANA.containsMatchIn(name))

    /** [apps] maps id to name. Missing favourites are skipped; [fallback] fills an empty dock. */
    fun build(apps: Map<String, String>, fallback: List<String>): Layout {
        val dock = DOCK.filter { it in apps }.ifEmpty { fallback.take(4) }
        val home = HOME.filter { it in apps && it !in dock }
            .ifEmpty { apps.keys.filter { it !in dock }.take(8) }
        val japanese = apps.filter { (id, name) -> id !in dock && id !in home && isJapanese(id, name) }.keys.toList()

        val items = mutableListOf(
            Item("calendar", 0, 0, 2, 2),
            Item("analog", 2, 0, 2, 2),
        )
        val cells = home.map { Item("app", 0, 0, 1, 1, app = it) } +
            if (japanese.isEmpty()) emptyList() else listOf(Item("folder", 0, 0, 1, 1, text = "Japan", apps = japanese))
        cells.forEachIndexed { i, c -> items += c.copy(x = i % 4, y = 2 + i / 4) }
        if (cells.size <= 12) items += Item("suggestions", 0, 5, 4, 1)
        return Layout(
            Theme(background = "#00000000", accent = "#FF3B30", iconShape = "rounded"),
            listOf(Page(4, 6, items)), dock,
            mapOf("swipeUp" to "drawer", "swipeDown" to "search", "doubleTap" to "ask"),
        )
    }

    /**
     * A quiet first page: big clock, music when there is any, suggestions, and otherwise wallpaper.
     * Everything else that was on [old] moves to the pages after it. Null if it doesn't all fit.
     */
    fun calm(old: Layout, apps: Set<String>, phone: String?): Layout? {
        val dock = listOfNotNull(phone, "com.facebook.orca", "com.brave.browser").filter { it in apps }.distinct().ifEmpty { old.dock.take(4) }
        val rest = old.pages.flatMap { p -> p.items.sortedWith(compareBy({ it.y }, { it.x })) }
        val foldered = rest.flatMap { it.apps }.toSet()
        val cells = old.dock.filter { it !in foldered }.map { Item("app", 0, 0, 1, 1, app = it) } + rest.filter { it.type in setOf("app", "folder", "widget", "shortcut") }
        val first = listOf(Item("hero", 0, 0, 4, 2), Item("music", 0, 2, 4, 1), Item("suggestions", 0, 5, 4, 1))
        val second = listOf(Item("weather", 0, 0, 2, 2), Item("rings", 2, 0, 2, 2))
        var new = old.copy(
            theme = old.theme.copy(background = "#00000000", background2 = null, text = "auto", labels = false),
            pages = listOf(Page(4, 6, first), Page(4, 6, second)), dock = dock,
        )
        for (c in cells.distinctBy { listOf(it.type, it.app, it.apps, it.widget, it.shortcut) }) {
            if (c.type == "app" && c.app in dock) continue
            new = Edit.add(new, c.copy(w = minOf(c.w, 4), h = minOf(c.h, 6)), 1) ?: return null
        }
        return new
    }

    /**
     * Three pages with one job each: the first stays as it is, the second has the calendar over the apps, the third
     * the small widgets. Only the four apps used most stay loose on the second; the rest share a big folder, where
     * they still open with one tap. [ranked] is the most used first. Widgets, shortcuts and photos picked by hand are kept.
     */
    fun arrange(l: Layout, ranked: List<String>): Layout {
        val items = l.pages.drop(1).flatMap { p -> p.items.sortedWith(compareBy({ it.y }, { it.x })) }
        val order = ranked.withIndex().associate { it.value to it.index }
        val loose = items.filter { it.type == "app" }.distinctBy { it.app }.sortedBy { order[it.app] ?: Int.MAX_VALUE }
        val group = loose.drop(4).mapNotNull { it.app }
        val folders = (if (group.size > 1) listOf(Item("folder", 0, 0, 1, 1, text = "Everyday", apps = group)) else emptyList()) +
            items.filter { it.type == "folder" }.sortedByDescending { it.w * it.h }

        var apps = Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2)))
        loose.take(4).forEachIndexed { i, a -> apps = apps.copy(items = apps.items + a.copy(x = i, y = 2, w = 1, h = 1)) }
        folders.take(2).forEachIndexed { i, f -> apps = apps.copy(items = apps.items + f.copy(x = i * 2, y = 3, w = 2, h = 2)) }

        var new = l.copy(pages = listOf(l.pages[0], apps, WIDGETS))
        val mine = items.filter { it.type !in BUILT_IN || (it.type == "photo" && it.text != null) || (it.type == "countdown" && it.format != null) }
        val more = folders.drop(2).map { it.copy(w = 1, h = 1) } + (if (group.size == 1) loose.drop(4) else emptyList())
        for (m in more) new = Edit.add(new, m, 1) ?: return l
        for (m in mine) new = Edit.add(new, m.copy(w = minOf(m.w, 4), h = minOf(m.h, 6)), 2) ?: return l
        return new
    }

    /** The third page: weather for the week, two pairs side by side, and the buttons lowest, near the thumb. */
    private val WIDGETS = Page(4, 7, listOf(
        Item("weather", 0, 0, 4, 2),
        Item("screentime", 0, 2, 2, 2), Item("countdown", 2, 2, 2, 2),
        Item("analog", 0, 4, 2, 2), Item("breathe", 2, 4, 2, 2),
        Item("controls", 0, 6, 4, 1),
    ))

    /** Fills the third page with widgets. Anything there that was picked by hand stays, with widgets in the gaps around it. */
    fun fill(l: Layout): Layout {
        if (l.pages.size < 3) return if (l.pages.size == 2) l.copy(pages = l.pages + WIDGETS) else l
        val old = l.pages[2]
        val dated = old.items.firstOrNull { it.type == "countdown" && it.format != null }
        val mine = old.items.any { it !== dated && (it.type !in BUILT_IN || it.type == "app" || it.type == "folder" || it.type == "photo") }
        val new = if (!mine) WIDGETS.copy(items = WIDGETS.items.map { if (it.type == "countdown" && dated != null) dated.copy(x = it.x, y = it.y, w = 2, h = 2) else it })
        else WIDGETS.items.fold(old) { p, w ->
            if (p.items.any { it.type == w.type || w.type in it.cards }) p else p.place(w)?.let { p.copy(items = p.items + it) } ?: p
        }
        return l.copy(pages = l.pages.mapIndexed { i, p -> if (i == 2) new else p })
    }

    private val BUILT_IN = setOf("app", "folder", "stack", "weather", "rings", "calendar", "analog", "brief", "controls", "screentime", "breathe", "countdown", "photo", "battery", "clock", "date", "suggestions")

    /** Gives a screen from before suggestions existed a row of them, if the first page has room. */
    fun upgrade(l: Layout, apps: Set<String>): Layout {
        val old = "app.revanced.manager.flutter"
        val music = "app.revanced.android.apps.youtube.music"
        // The first version picked the wrong one of two apps with the same icon.
        val swap = music in apps && l.pages.none { p -> p.items.any { it.app == music || music in it.apps } } && music !in l.dock
        val pages = l.pages.map { p -> p.copy(items = p.items.map { if (swap && it.type == "app" && it.app == old) it.copy(app = music) else it }) }
        val first = pages[0]
        if (pages.any { p -> p.items.any { it.type == "suggestions" } }) return l.copy(pages = pages)
        val w = minOf(4, first.cols)
        // As low as possible, within reach of a thumb.
        val spot = (first.rows - 1 downTo 0).map { Item("suggestions", 0, it, w, 1) }.firstOrNull { first.fits(it) }
        return l.copy(pages = if (spot == null) pages else listOf(first.copy(items = first.items + spot)) + pages.drop(1))
    }
}
