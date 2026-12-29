package com.magmaslime.promptlauncher

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.view.View
import java.util.Calendar
import java.util.Locale

// The menus of the home screen, and the small questions they ask.

/** What can be done with something that is held. */
fun HomeActivity.itemMenu(h: Held) {
    val item = h.item
    val from = h.from
    val app = item.app?.let { apps[it] }
    val list = mutableListOf<Choice>()
    fun offer(text: String, icon: Int, danger: Boolean = false, action: () -> Unit) { list += Choice(text, icon, danger, action) }
    if (app != null) {
        apps.shortcuts(app).forEach { (name, start) -> offer(name, R.drawable.ic_apps, action = start) }
        if (from is Place.Cell) offer("Rename", R.drawable.ic_edit) { rename(item) }
        if (from == Place.New) {
            offer("Add to Home Screen", R.drawable.ic_plus) { allApps.close(); add(item) }
            if (h.suggested) offer("Don’t Suggest", R.drawable.ic_hide) { store.unsuggested += app.id; blocks.refresh() }
            else offer("Hide App", R.drawable.ic_hide) {
                store.hidden += app.id
                allApps.changed()
                blocks.refresh()
                toast("Hidden. Bring it back in Settings.")
            }
        }
        offer("App Info", R.drawable.ic_info) { apps.details(app) }
    }
    if (from is Place.Cell) {
        when (item.type) {
            "folder" -> {
                offer("Rename Folder", R.drawable.ic_edit) {
                    views.getOrNull(from.page)?.let { openFolder(item, it.frame(from.index).anchor) }
                    folder?.rename()
                }
                if (item.w >= 2 && item.h >= 2) offer("Small Folder", R.drawable.ic_apps) { sizeFolder(from, 1) }
                else offer("Big Folder", R.drawable.ic_widgets) { sizeFolder(from, 2) }
            }
            "stack" -> offer("Edit Stack", R.drawable.ic_edit) { editStack(item) }
            "photo" -> {
                fun tile() = views.getOrNull(from.page)?.frame(from.index)?.anchor as? PhotoTile
                tile()?.turn?.let { uri ->
                    offer("Next Photo", R.drawable.ic_shuffle) { tile()?.next() }
                    offer("Never Show This One", R.drawable.ic_hide) { Photos.never(this, uri); tile()?.next() }
                }
                offer("Choose Photos", R.drawable.ic_edit) { photoSheet(item) }
            }
            "countdown" -> offer("Change Date", R.drawable.ic_edit) { touched(item) }
        }
        if (app == null && item.type != "folder" && item.type != "shortcut") {
            fun size(name: String, icon: Int, w: Int, h: Int) = Edit.resize(screen, from, item.w + w, item.h + h)?.let { offer(name, icon) { apply(it) } }
            size("Wider", R.drawable.ic_wide, 1, 0)
            size("Narrower", R.drawable.ic_wide, -1, 0)
            size("Taller", R.drawable.ic_tall, 0, 1)
            size("Shorter", R.drawable.ic_tall, 0, -1)
        }
    }
    if (from != Place.New) {
        val inside = from is Place.InFolder
        if (!editing) offer(if (inside) "Edit Folder" else "Edit Home Screen", R.drawable.ic_apps) { edit(true) }
        offer(if (inside) "Remove from Folder" else "Remove from Home Screen", R.drawable.ic_remove, danger = true) { remove(from) }
    }
    if (app != null && apps.removable(app)) offer("Uninstall", R.drawable.ic_trash, danger = true) { apps.uninstall(app) }
    pop(h.rect, h.picture, list)
}

/** What the ••• of edit mode offers. */
fun HomeActivity.moreMenu(from: View) = pop(
    from.inWindow(), null,
    listOf(
        Choice("Ask Claude", R.drawable.ic_ask) { ask() },
        Choice("Focus", R.drawable.ic_night) { focusSheet() },
        Choice("Fit Wallpaper", R.drawable.ic_image) { paper.choose() },
        Choice("Live Wallpaper", R.drawable.ic_live) { paper.choose(live = true) },
        Choice("Change Wallpaper", R.drawable.ic_image) { startSafely(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) },
        Choice("Paste a Layout", R.drawable.ic_paste) { paste() },
        Choice("Settings", R.drawable.ic_settings) { settings() },
    ),
)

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
