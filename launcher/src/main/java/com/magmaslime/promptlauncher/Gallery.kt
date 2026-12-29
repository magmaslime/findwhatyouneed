package com.magmaslime.promptlauncher

import android.appwidget.AppWidgetProviderInfo
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.concurrent.thread

// Adding things to the home screen.

/** Everything that can be added, shown as it will look. */
fun HomeActivity.gallery() {
    val look = Blocks(this, apps, screen.theme.copy(text = "#FFFFFF", labels = false), this, editing = true)
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun row(vararg cards: View) = list.addView(LinearLayout(this).apply {
        cards.forEach { addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).also { l -> l.setMargins(dp(6), 0, dp(6), 0) }) }
    })
    fun card(name: String, shown: View, high: Int, action: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(Preview(context).apply {
            background = rounded(Dark.PANEL, 22 * unit)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            contentDescription = "Add $name"
            addView(shown, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setOnClickListener { showing?.dismiss(); action() }
        }, LinearLayout.LayoutParams(MATCH_PARENT, dp(high)))
        addView(words(name, 13f, 0xB3FFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(14))
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    fun open(name: String, icon: Int, action: () -> Unit) = card(name, ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(Color.WHITE)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }, 72, action)
    fun block(name: String, item: Item, high: Int) = card(name, look.build(item), high) { add(item.copy(w = minOf(item.w, screen.pages[page].cols))) }
    fun wide(name: String, type: String, high: Int, rows: Int = 1) = row(block(name, Item(type, 0, 0, 4, rows), high))
    fun small(name: String, type: String) = block(name, Item(type, 0, 0, 2, 2), 150)

    row(
        open("Apps", R.drawable.ic_apps) { chooseApps() },
        open("Widgets", R.drawable.ic_widgets) { chooseWidget() },
        open("Page", R.drawable.ic_plus) {
            if (screen.pages.size >= Layout.PAGES) toast("That’s the most pages there can be") else {
                apply(Edit.newPage(screen))
                goTo(views.lastIndex)
            }
        },
    )
    wide("Suggestions", "suggestions", 104)
    wide("Big clock", "hero", 170, rows = 2)
    wide("Now playing", "music", 108)
    wide("Weather this week", "weather", 190, rows = 2)
    row(small("Weather", "weather"), small("Rings", "rings"))
    val stack = Item("stack", 0, 0, 2, 2, cards = listOf("weather", "calendar", "rings", "screentime"))
    row(block("Stack: swipe up and down", stack, 150), small("Photo", "photo"))
    wide("Brief", "brief", 170, rows = 2)
    wide("Controls", "controls", 108)
    row(small("Screen time", "screentime"), small("Countdown", "countdown"))
    row(small("Breathe", "breathe"), View(this))
    wide("Calendar and month", "calendar", 190, rows = 2)
    row(small("Calendar", "calendar"), small("Clock", "analog"))
    row(block("Time", Item("clock", 0, 0, 4, 1), 84), block("Date", Item("date", 0, 0, 4, 1), 84))
    row(block("Battery", Item("battery", 0, 0, 2, 1), 84), card("Text", look.build(Item("text", 0, 0, 4, 1, text = "Abc")), 84) { askText() })
    wide("Search bar", "search", 84)
    wide("Ask Claude", "ask", 84)
    sheet("Add to Home Screen", list)
}

/** Ticks for everything on the home screen, with the apps used most next. */
private fun HomeActivity.chooseApps() {
    val before = Edit.apps(screen).filter { it in apps.ids }.toSet()
    val suggestions = wanted().filter { it.id !in before }.take(10)
    val above = before + suggestions.map { it.id } + store.hidden
    val often = ranked.take(10).toSet()
    val known = ranked.toSet()
    fun note(app: App) = if (app.id in often) "Often used" else if (known.size >= 15 && app.id !in known) "Rarely used" else null
    fun title(n: Int) = if (n == 1) "1 app selected" else "$n apps selected"
    val groups = listOf("On your home screen" to apps.all.filter { it.id in before }, "Suggestions" to suggestions, "All apps" to apps.all.filter { it.id !in above })
    lateinit var s: Sheet
    val list = TickList(this, groups, before, ::icon, ::note) { s.heading.text = title(it.size) }
    s = sheet(title(before.size), list) {
        // In the order they are used, so the best ones get the first gaps.
        val order = (ranked + apps.all.map { it.id }).distinct()
        val new = Edit.choose(screen, order.filter { it in list.ticked }, page)
        if (new == null) toast("There isn’t room for that many") else if (new != screen) apply(new)
    }
}

/** Other apps' widgets. */
private fun HomeActivity.chooseWidget() {
    val grid = screen.pages[page]
    val cellW = views[page].width / grid.cols.toFloat()
    val cellH = views[page].height / grid.rows.toFloat()
    val previews = mutableListOf<Pair<AppWidgetProviderInfo, ImageView>>()
    fun name(pkg: String) = apps[pkg]?.label ?: try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }
    fun row(info: AppWidgetProviderInfo) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(Dark.PANEL, 20 * unit)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        val (w, h) = widgets.cells(info, cellW, cellH, grid.cols, grid.rows)
        val title = info.loadLabel(packageManager)
        contentDescription = title
        addView(ImageView(context).also { previews += info to it }, LinearLayout.LayoutParams(dp(96), dp(72)).also { it.marginEnd = dp(14) })
        addView(words(title, 16f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(words("$w × $h", 14f, Dark.FAINT))
        setOnClickListener { showing?.dismiss(); widgets.add(info, cellW, cellH, grid.cols, grid.rows) }
    }
    val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    for ((app, list) in widgets.all().groupBy { name(it.provider.packageName) }.toSortedMap(String.CASE_INSENSITIVE_ORDER)) {
        rows.addView(heading(app))
        for (info in list) rows.addView(row(info), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).also { it.bottomMargin = dp(8) })
    }
    if (previews.isEmpty()) rows.addView(words("No installed app offers a widget.", 14f).apply { setPadding(dp(16), dp(14), 0, 0) })
    sheet("Widgets", rows)
    // Pictures can be slow to load, so they appear as they are ready.
    thread {
        for ((info, view) in previews) {
            val d = try {
                info.loadPreviewImage(this, 0) ?: info.loadIcon(this, 0)
            } catch (_: Exception) {
                null
            }
            main.post { view.setImageDrawable(d) }
        }
    }
}

private fun HomeActivity.askText() = question("Add text", "Add", field = { hint = "Your text"; isSingleLine = false }) {
    if (it.isNotEmpty()) add(Item("text", 0, 0, minOf(4, screen.pages[page].cols), 1, text = it))
}
