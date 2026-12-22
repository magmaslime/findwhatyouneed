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

    /** Turns the plain weather and rings tiles into stacks and adds a page of new widgets. */
    fun today(l: Layout): Layout {
        val stacks = mapOf("weather" to listOf("weather", "calendar", "countdown"), "rings" to listOf("rings", "screentime", "breathe"))
        val pages = l.pages.map { p -> p.copy(items = p.items.map { i -> stacks[i.type]?.let { i.copy(type = "stack", cards = it) } ?: i }) }
        val page = Page(4, 6, listOf(Item("brief", 0, 0, 4, 2), Item("controls", 0, 2, 4, 1), Item("photo", 0, 3, 2, 2), Item("screentime", 2, 3, 2, 2)))
        val had = pages.any { p -> p.items.any { it.type == "brief" } }
        return l.copy(pages = if (had || pages.size >= Edit.PAGES) pages else pages + page)
    }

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
