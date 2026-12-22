package com.magmaslime.promptlauncher

/** The built-in iPhone-style home screen. Raise [VERSION] to give existing installs the new one (undo brings theirs back). */
object Preset {
    const val VERSION = 1

    private val DOCK = listOf("jp.naver.line.android", "com.whatsapp", "com.brave.browser", "com.anthropic.claude")
    private val HOME = listOf(
        "com.anthropic.aibo", "com.google.android.apps.bard", "com.ichi2.anki", "com.samsung.android.calendar",
        "app.revanced.android.youtube", "io.github.aedev.flow", "com.substack.app", "com.medium.reader",
        "com.sec.android.app.myfiles", "app.revanced.manager.flutter",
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
        return Layout(
            Theme(background = "#00000000", accent = "#FF3B30", iconShape = "rounded"),
            listOf(Page(4, 6, items)), dock,
            mapOf("swipeUp" to "drawer", "swipeDown" to "search", "doubleTap" to "ask"),
        )
    }
}
