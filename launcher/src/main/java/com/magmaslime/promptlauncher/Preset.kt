package com.magmaslime.promptlauncher

/** The built-in home screen: three pages with one job each. */
object Preset {
    private val DOCK = listOf("com.facebook.orca", "com.brave.browser")

    /** On the second page if they are installed. */
    private val HOME = listOf(
        "jp.naver.line.android", "com.whatsapp", "com.anthropic.claude", "com.anthropic.aibo", "com.google.android.apps.bard",
        "com.ichi2.anki", "com.samsung.android.calendar", "app.revanced.android.youtube", "io.github.aedev.flow",
        "com.substack.app", "com.medium.reader", "com.sec.android.app.myfiles", "app.revanced.android.apps.youtube.music",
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

    /** A big clock, music when there is any, suggestions, and otherwise wallpaper. */
    private val QUIET = Page(4, 6, listOf(Item("hero", 0, 0, 4, 2), Item("music", 0, 2, 4, 1), Item("suggestions", 0, 5, 4, 1)))

    /** The weather for the week, two pairs side by side, and the buttons lowest, near the thumb. */
    private val WIDGETS = Page(4, 7, listOf(
        Item("weather", 0, 0, 4, 2),
        Item("screentime", 0, 2, 2, 2), Item("countdown", 2, 2, 2, 2),
        Item("analog", 0, 4, 2, 2), Item("breathe", 2, 4, 2, 2),
        Item("controls", 0, 6, 4, 1),
    ))

    /**
     * [apps] maps every installed app to its name, [phone] is the one that makes calls, and [ranked] has the most used first.
     * [favourites] are for phones without any of the apps named here.
     *
     * Between the quiet page and the widgets, the calendar is over the apps. The four used most lie loose. The rest share
     * a big folder, where they still open with one tap, and Japanese ones have another.
     */
    fun build(apps: Map<String, String>, phone: String?, favourites: List<String>, ranked: List<String>): Layout {
        val own = (listOfNotNull(phone) + DOCK).filter { it in apps }.distinct()
        val dock = if (own.size > 1) own else (own + favourites).distinct().take(4)
        val rank = ranked.withIndex().associate { it.value to it.index }
        val home = HOME.filter { it in apps }.ifEmpty { apps.keys.filter { it !in dock }.take(8) }
            .minus(dock.toSet()).sortedBy { rank[it] ?: Int.MAX_VALUE }
        val japanese = apps.filter { (id, name) -> id !in dock && id !in home && isJapanese(id, name) }.keys.toList()
        val folders = listOf("Everyday" to home.drop(4), "Japan" to japanese).filter { it.second.isNotEmpty() }
        val near = listOf(Item("calendar", 0, 0, 4, 2)) +
            home.take(4).mapIndexed { i, id -> Item("app", i, 2, 1, 1, app = id) } +
            folders.mapIndexed { i, (name, inside) -> Item("folder", i * 2, 3, 2, 2, text = name, apps = inside) }
        return Layout(
            Theme(background = "#00000000", text = "auto", accent = "#FF3B30", iconShape = "rounded", labels = false),
            listOf(QUIET, Page(4, 6, near), WIDGETS), dock,
            mapOf("swipeUp" to "drawer", "swipeDown" to "search", "doubleTap" to "ask"),
        )
    }
}
