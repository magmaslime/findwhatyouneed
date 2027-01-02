package com.magmaslime.promptlauncher

/** Where something being moved comes from. Page and index refer to the layout before the move. */
sealed interface Place {
    data class Cell(val page: Int, val index: Int) : Place
    data class Dock(val index: Int) : Place
    data class InFolder(val page: Int, val index: Int, val app: String) : Place

    /** Not on the home screen yet: from the app list or the gallery. */
    object New : Place
}

/** What is at [at], if anything still is. */
operator fun Layout.get(at: Place.Cell): Item? = pages.getOrNull(at.page)?.items?.getOrNull(at.index)

/** Every change made by hand. Each returns the new layout, or null if it can't be done. */
object Edit {
    const val DOCK_SIZE = 5

    /** A layout with gaps, so indexes stay valid until the change is finished. */
    private class Draft(private val l: Layout) {
        val pages = l.pages.map { it.items.toMutableList<Item?>() }
        val dock = l.dock.toMutableList<String?>()

        fun take(from: Place) {
            when (from) {
                is Place.Cell -> pages[from.page][from.index] = null
                is Place.Dock -> dock[from.index] = null
                is Place.InFolder -> {
                    val f = pages[from.page][from.index] ?: return
                    val left = f.apps - from.app
                    pages[from.page][from.index] = if (left.isEmpty()) null else f.copy(apps = left)
                }
                Place.New -> Unit
            }
        }

        fun done() = l.copy(
            pages = l.pages.mapIndexed { i, p -> p.copy(items = pages[i].filterNotNull()) },
            dock = dock.filterNotNull(),
        )
    }

    fun remove(l: Layout, from: Place): Layout = Draft(l).apply { take(from) }.done()

    /**
     * Puts [item] with its top left at [x],[y]. Whatever was there moves to where the item came from,
     * or to the nearest gap. If there is none it can't be done, unless things may [spill] over onto the next page.
     */
    fun toCell(l: Layout, from: Place, item: Item, page: Int, x: Int, y: Int, spill: Boolean = false): Layout? {
        val grid = l.pages[page].copy(items = emptyList())
        if (item.w > grid.cols || item.h > grid.rows) return null
        val put = item.copy(x = x.coerceIn(0, grid.cols - item.w), y = y.coerceIn(0, grid.rows - item.h))
        val d = Draft(l)
        val old = (from as? Place.Cell)?.takeIf { it.page == page }?.let { l.pages[page].items[it.index] }
        d.take(from)
        val items = d.pages[page]
        val pushed = items.indices.filter { items[it]?.overlaps(put) == true }
        val moving = pushed.map { items[it]!! }
        pushed.forEach { items[it] = null }
        items += put
        val left = mutableListOf<Item>()
        for (m in moving) {
            val now = grid.copy(items = items.filterNotNull())
            val spot = old?.let { m.copy(x = it.x, y = it.y) }?.takeIf { now.fits(it) } ?: nearest(now, m)
            if (spot != null) items += spot else if (spill) left += m else return null
        }
        return left.fold(d.done()) { new: Layout?, m -> new?.let { add(it, m, page + 1) } }
    }

    private fun nearest(p: Page, item: Item): Item? {
        var best: Item? = null
        var least = Int.MAX_VALUE
        for (y in 0..p.rows - item.h) for (x in 0..p.cols - item.w) {
            val far = (x - item.x) * (x - item.x) + (y - item.y) * (y - item.y)
            val spot = item.copy(x = x, y = y)
            if (far < least && p.fits(spot)) {
                best = spot
                least = far
            }
        }
        return best
    }

    /** Drops an app on the item at [index]: two apps become a folder called [name]; a folder takes it in. */
    fun onto(l: Layout, from: Place, app: String, page: Int, index: Int, name: String): Layout? {
        if (from == Place.Cell(page, index)) return null
        if (from is Place.InFolder && from.page == page && from.index == index) return null
        val target = l.pages[page].items[index]
        val new = when (target.type) {
            "app" -> if (target.app == app) return null else Item("folder", target.x, target.y, target.w, target.h, text = name, apps = listOf(target.app!!, app))
            "folder" -> target.copy(apps = (target.apps - app) + app)
            else -> return null
        }
        return Draft(l).apply { take(from); pages[page][index] = new }.done()
    }

    fun toDock(l: Layout, from: Place, app: String, index: Int): Layout? {
        val d = Draft(l)
        d.take(from)
        if (from !is Place.Dock && app in l.dock) return null
        d.dock.add(index.coerceIn(0, d.dock.size), app)
        return if (d.dock.count { it != null } > DOCK_SIZE) null else d.done()
    }

    /**
     * Makes a folder hold exactly [apps]. Ones added are taken from wherever else they were on the pages.
     * An emptied folder disappears.
     */
    fun fillFolder(l: Layout, at: Place.Cell, apps: List<String>): Layout {
        val added = apps - l.pages[at.page].items[at.index].apps.toSet()
        return l.copy(pages = l.pages.mapIndexed { p, page ->
            page.copy(items = page.items.mapIndexedNotNull { i, item ->
                when {
                    p == at.page && i == at.index -> item.copy(apps = apps).takeIf { apps.isNotEmpty() }
                    item.type == "app" -> item.takeIf { it.app !in added }
                    item.type == "folder" -> item.copy(apps = item.apps - added.toSet()).takeIf { it.apps.isNotEmpty() }
                    else -> item
                }
            })
        })
    }

    fun replace(l: Layout, at: Place.Cell, new: Item) = l.copy(
        pages = l.pages.mapIndexed { i, p -> if (i != at.page) p else p.copy(items = p.items.mapIndexed { j, o -> if (j == at.index) new else o }) },
    )

    /** Where [item] is by now. Things can move while something about them is still being chosen. */
    fun find(l: Layout, item: Item): Place.Cell? {
        l.pages.forEachIndexed { i, p -> p.items.indexOf(item).let { if (it >= 0) return Place.Cell(i, it) } }
        return null
    }

    /** Gives an item another size. Its upper left corner stays where it is, or with [right] its upper right one. */
    fun resize(l: Layout, at: Place.Cell, w: Int, h: Int, right: Boolean = false, spill: Boolean = false): Layout? {
        val item = l.pages[at.page].items[at.index]
        return toCell(l, at, item.copy(w = w, h = h), at.page, if (right) item.x + item.w - w else item.x, item.y, spill)
    }

    /** Makes a folder [side] wide and high where it is, or moves it to where that fits. */
    fun sizeFolder(l: Layout, at: Place.Cell, side: Int): Layout? =
        resize(l, at, side, side) ?: add(remove(l, at), l.pages[at.page].items[at.index].copy(w = side, h = side), at.page)

    /** Adds to the first gap from [page] on, making a new page if everything is full. Null once no page can be added. */
    fun add(l: Layout, item: Item, page: Int): Layout? {
        for (i in page until l.pages.size) {
            val spot = l.pages[i].place(item) ?: continue
            return l.copy(pages = l.pages.mapIndexed { j, p -> if (j == i) p.copy(items = p.items + spot) else p })
        }
        if (l.pages.size >= Layout.PAGES) return null
        val last = l.pages.last()
        return l.copy(pages = l.pages + last.copy(items = listOf(item.copy(x = 0, y = 0, w = minOf(item.w, last.cols), h = minOf(item.h, last.rows)))))
    }

    /** Everything directly on the home screen, in the dock or in a folder. */
    fun apps(l: Layout): Set<String> = (l.dock + l.pages.flatMap { p -> p.items.flatMap { if (it.type == "app") listOf(it.app!!) else if (it.type == "folder") it.apps else emptyList() } }).toSet()

    /** Makes the apps on the screen exactly [wanted], leaving the ones already there in place. Null if they don't fit. */
    fun choose(l: Layout, wanted: List<String>, page: Int): Layout? {
        val keep = wanted.toSet()
        var new: Layout = l.copy(
            dock = l.dock.filter { it in keep },
            pages = l.pages.map { p ->
                p.copy(items = p.items.mapNotNull { i ->
                    when (i.type) {
                        "app" -> i.takeIf { it.app in keep }
                        "folder" -> i.copy(apps = i.apps.filter { it in keep }).takeIf { it.apps.isNotEmpty() }
                        else -> i
                    }
                })
            },
        )
        for (id in wanted - apps(l)) new = add(new, Item.app(id), page) ?: return null
        return new
    }

    /** Rearranges the single apps so the most used come first. Folders, widgets and the dock stay. */
    fun sort(l: Layout, order: List<String>): Layout {
        val rank = order.withIndex().associate { it.value to it.index }
        fun small(i: Item) = i.type == "app" && i.w == 1 && i.h == 1
        val sorted = l.pages.flatMap { it.items.filter(::small) }.sortedBy { rank[it.app] ?: Int.MAX_VALUE }.iterator()
        return l.copy(pages = l.pages.map { p ->
            val spots = p.items.filter(::small).sortedWith(compareBy({ it.y }, { it.x })).associateWith { s -> sorted.next().copy(x = s.x, y = s.y) }
            p.copy(items = p.items.map { spots[it] ?: it })
        })
    }

    /**
     * Gives the first page a new grid and changes the others by as much, so one with a row more keeps it.
     * What no longer fits moves to the nearest gap, or on to later pages.
     */
    fun regrid(l: Layout, cols: Int, rows: Int): Layout? {
        val (oldCols, oldRows) = l.pages[0]
        if (cols == oldCols && rows == oldRows) return l
        val left = mutableListOf<Pair<Int, Item>>()
        val pages = l.pages.mapIndexed { n, p ->
            var now = Page((p.cols + cols - oldCols).coerceIn(Layout.COLS), (p.rows + rows - oldRows).coerceIn(Layout.ROWS), emptyList())
            // Big things first; they are hardest to place.
            for (i in p.items.sortedByDescending { it.w * it.h }) {
                val w = if (i.w == p.cols && i.type != "app") now.cols else minOf(i.w, now.cols)
                val h = minOf(i.h, now.rows)
                val fit = i.copy(w = w, h = h, x = i.x.coerceIn(0, now.cols - w), y = i.y.coerceIn(0, now.rows - h))
                val spot = nearest(now, fit)
                if (spot == null) left += n to fit else now = now.copy(items = now.items + spot)
            }
            now
        }
        var new = l.copy(pages = pages)
        for ((n, i) in left) new = add(new, i, n) ?: return null
        return new
    }

    fun newPage(l: Layout) = l.copy(pages = l.pages + l.pages.last().copy(items = emptyList()))

    /** Pages left empty after editing disappear. */
    fun tidy(l: Layout) = l.copy(pages = l.pages.filter { it.items.isNotEmpty() }.ifEmpty { l.pages.take(1) })
}
