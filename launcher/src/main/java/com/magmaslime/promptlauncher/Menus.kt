package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.view.View
import java.util.Calendar
import java.util.Locale

// The menus of the home screen, and the small questions they ask.

/** What waits in something that is held, and what can be done with it. */
fun HomeActivity.itemMenu(h: Held) {
    val item = h.item
    val from = h.from
    val app = item.app?.let { apps[it] }
    val rows = mutableListOf<Choice>()
    val tools = mutableListOf<Choice>()
    fun row(text: String, icon: Int, action: () -> Unit) { rows += Choice(text, icon, action = action) }
    fun tool(text: String, short: String, icon: Int, danger: Boolean = false, action: () -> Unit) { tools += Choice(text, icon, short, danger, action = action) }
    if (app != null) {
        if (from == Place.New) {
            tool("Add to Home Screen", "Add", R.drawable.ic_plus) { allApps.close(); add(item) }
            if (h.suggested) tool("Don’t Suggest", "Don’t suggest", R.drawable.ic_hide) { store.unsuggested += app.id; blocks.refresh() }
            else tool("Hide App", "Hide", R.drawable.ic_hide) {
                store.hidden += app.id
                allApps.changed()
                blocks.refresh()
                toast("Hidden. Bring it back in Settings.")
            }
        }
        tool("App Info", "Info", R.drawable.ic_info) { apps.details(app) }
        if (from is Place.Cell) tool("Rename", "Rename", R.drawable.ic_edit) { rename(item) }
    }
    if (from is Place.Cell) {
        when (item.type) {
            "folder" -> {
                tool("Rename Folder", "Rename", R.drawable.ic_edit) { unfold(from); folder?.rename() }
                if (item.w >= 2 && item.h >= 2) tool("Small Folder", "Smaller", R.drawable.ic_resize) { sizeFolder(from, 1) }
                else tool("Big Folder", "Bigger", R.drawable.ic_resize) { sizeFolder(from, 2) }
            }
            "stack" -> row("Edit Stack", R.drawable.ic_widgets) { editStack(item) }
            "photo" -> {
                fun tile() = views.getOrNull(from.page)?.frame(from.index)?.anchor as? PhotoTile
                tile()?.turn?.let { uri ->
                    row("Next Photo", R.drawable.ic_shuffle) { tile()?.next() }
                    row("Never Show This One", R.drawable.ic_hide) { Photos.never(this, uri); tile()?.next() }
                }
                row("Choose Photos", R.drawable.ic_image) { photoSheet(item) }
            }
            "countdown" -> row("Change Date", R.drawable.ic_day) { touched(item) }
        }
        if (Stretch.can(item) && item.type != "folder") tool("Resize", "Resize", R.drawable.ic_resize) { stretch.hint(item) }
    }
    if (from != Place.New) {
        val inside = from is Place.InFolder
        if (!editing) tool(if (inside) "Edit Folder" else "Edit Home Screen", "Edit", R.drawable.ic_apps) { edit(true) }
        tool(if (inside) "Remove from Folder" else "Remove from Home Screen", "Remove", R.drawable.ic_remove) { remove(from) }
    }
    if (app != null && apps.removable(app)) tool("Uninstall", "Uninstall", R.drawable.ic_trash, danger = true) { apps.uninstall(app) }

    if (app != null && !editing && door.trouble(app)) row("Didn’t Open? Copy a Report", R.drawable.ic_paste) { door.report(app) }

    val within = if (item.type == "folder") item.apps.mapNotNull { apps[it] } else listOfNotNull(app)
    val messages = if (editing) emptyList() else Badges.messages(within.map { it.component.packageName }.distinct())
    val quick = if (editing || app == null) emptyList() else apps.shortcuts(app)
    // Whatever opens in front of the home screen is dark, so there the menu is as well.
    val panes = Panes(this, if (folder == null && allApps.spring.target == 0f) glass else Glass.DARK)
    val inbox = if (messages.isEmpty()) null else panes.inbox(messages, mixed = within.size > 1)
    pop(h.rect, h.picture, panes.glass, listOfNotNull(
        inbox,
        if (app == null || quick.isEmpty()) null else panes.quick(quick, app, inbox),
        if (rows.isEmpty()) null else panes.rows(rows),
        panes.tools(tools),
    ))
}

/** What menus on the home screen are made of. */
private val HomeActivity.glass get() = if (paper.darkInk) Glass.LIGHT else Glass.DARK

private fun HomeActivity.unfold(at: Place.Cell) {
    val item = screen[at] ?: return
    views.getOrNull(at.page)?.let { openFolder(item, it.frame(at.index).anchor) }
}

/** What the ••• of edit mode offers. */
fun HomeActivity.moreMenu(from: View) = Panes(this, glass).let { panes ->
    pop(from.inWindow(), null, panes.glass, listOf(
        panes.rows(listOf(
            Choice("Ask Claude", R.drawable.ic_ask) { ask() },
            Choice("Focus", R.drawable.ic_night) { focusSheet() },
        )),
        panes.rows(listOf(
            Choice("Fit Wallpaper", R.drawable.ic_image) { paper.choose() },
            Choice("Live Wallpaper", R.drawable.ic_live) { paper.choose(live = true) },
            Choice("Change Wallpaper", R.drawable.ic_shuffle) { startSafely(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
        )),
        panes.rows(listOf(
            Choice("Paste a Layout", R.drawable.ic_paste) { paste() },
            Choice("Settings", R.drawable.ic_settings) { settings() },
        )),
    ))
}

private fun HomeActivity.rename(item: Item) = question("Rename", "Save", field = { setText(item.text ?: apps[item.app!!]?.label); selectAll() }) {
    replace(item, item.copy(text = it.ifEmpty { null }))
}

private fun HomeActivity.sizeFolder(at: Place.Cell, side: Int) {
    val new = Edit.sizeFolder(screen, at, side) ?: return toast("There isn’t room")
    val item = screen[at]!!
    apply(new)
    val to = new.pages.indexOfFirst { p -> p.items.any { it.type == "folder" && it.apps == item.apps } }
    if (to >= 0 && to != page) goTo(to)
}

private fun HomeActivity.editStack(item: Item) {
    val names = mapOf("weather" to "Weather", "calendar" to "Calendar", "analog" to "Clock", "rings" to "Rings", "screentime" to "Screen time", "breathe" to "Breathe", "countdown" to "New Year countdown", "brief" to "Brief")
    val on = Layout.CARDS.map { it in item.cards }.toBooleanArray()
    AlertDialog.Builder(this).setTitle("Widgets in this stack")
        .setMultiChoiceItems(Layout.CARDS.map { names[it] }.toTypedArray(), on) { _, i, yes -> on[i] = yes }
        .setPositiveButton("Save") { _, _ ->
            val chosen = Layout.CARDS.filterIndexed { i, _ -> on[i] }
            val cards = item.cards.filter { it in chosen } + chosen.filter { it !in item.cards }
            if (cards.size < 2) toast("A stack needs at least two") else replace(item, item.copy(cards = cards))
        }
        .setNegativeButton("Cancel", null).show()
}

/** What a countdown counts down to. */
fun HomeActivity.chooseDate(item: Item) = question("Count down to", "Choose date", field = { hint = "Name, like Holiday"; setText(item.text.orEmpty()) }) { name ->
    val now = Calendar.getInstance()
    DatePickerDialog(this, { _, y, m, d ->
        replace(item, item.copy(text = name.ifEmpty { "The day" }, format = "%04d-%02d-%02d".format(Locale.US, y, m + 1, d)))
    }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show()
}
