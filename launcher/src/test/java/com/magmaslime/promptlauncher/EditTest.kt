package com.magmaslime.promptlauncher

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditTest {
    private fun app(id: String, x: Int, y: Int) = Item("app", x, y, 1, 1, app = id)
    private val start = Layout(
        Theme(),
        listOf(
            Page(4, 6, listOf(app("a", 0, 0), app("b", 1, 0), Item("folder", 2, 0, 1, 1, text = "F", apps = listOf("c", "d")), Item("analog", 0, 2, 2, 2))),
            Page(4, 6, listOf(app("e", 0, 0))),
        ),
        listOf("p", "q"), emptyMap(),
    )

    private fun Layout.at(page: Int, x: Int, y: Int) = pages[page].items.firstOrNull { it.x == x && it.y == y }

    @Test fun movesToGapAndSwaps() {
        assertEquals("a", Edit.toCell(start, Place.Cell(0, 0), app("a", 0, 0), 0, 3, 5)!!.at(0, 3, 5)!!.app)
        val swapped = Edit.toCell(start, Place.Cell(0, 0), app("a", 0, 0), 0, 1, 0)!!
        assertEquals("a", swapped.at(0, 1, 0)!!.app)
        assertEquals("b", swapped.at(0, 0, 0)!!.app)
    }

    @Test fun movesBetweenPagesAndDock() {
        val across = Edit.toCell(start, Place.Cell(0, 0), app("a", 0, 0), 1, 0, 0)!!
        assertEquals(3, across.pages[0].items.size)
        assertEquals(setOf("a", "e"), across.pages[1].items.map { it.app }.toSet())
        assertEquals(listOf("p", "a", "q"), Edit.toDock(start, Place.Cell(0, 0), "a", 1)!!.dock)
        assertEquals(listOf("q", "p"), Edit.toDock(start, Place.Dock(0), "p", 2)!!.dock)
        val out = Edit.toCell(start, Place.Dock(0), app("p", 0, 0), 0, 3, 3)!!
        assertEquals(listOf("q"), out.dock)
        val full = start.copy(dock = listOf("1", "2", "3", "4", "5"))
        assertNull(Edit.toDock(full, Place.Cell(0, 0), "a", 0))
    }

    @Test fun makesAndFillsFolders() {
        val made = Edit.onto(start, Place.Cell(0, 0), "a", 0, 1, "New")!!
        val f = made.at(0, 1, 0)!!
        assertEquals(listOf("b", "a"), f.apps)
        assertEquals("New", f.text)
        assertNull(made.at(0, 0, 0))
        assertEquals(listOf("c", "d", "a"), Edit.onto(start, Place.Cell(0, 0), "a", 0, 2, "")!!.at(0, 2, 0)!!.apps)
        assertNull("a widget can't join a folder with a clock", Edit.onto(start, Place.Cell(0, 0), "a", 0, 3, ""))
        assertNull(Edit.onto(start, Place.InFolder(0, 2, "c"), "c", 0, 2, ""))
    }

    @Test fun takesAppsOutOfFolders() {
        val one = Edit.toCell(start, Place.InFolder(0, 2, "c"), app("c", 0, 0), 0, 3, 0)!!
        assertEquals(listOf("d"), one.at(0, 2, 0)!!.apps)
        val none = Edit.remove(one, Place.InFolder(0, one.pages[0].items.indexOfFirst { it.type == "folder" }, "d"))
        assertTrue(none.pages[0].items.none { it.type == "folder" })
        assertEquals(listOf("d", "c"), Edit.fillFolder(start, Place.Cell(0, 2), listOf("d", "c")).at(0, 2, 0)!!.apps)
        val more = Edit.fillFolder(start, Place.Cell(0, 2), listOf("c", "d", "a", "e"))
        assertEquals(Edit.apps(start), Edit.apps(more))
        assertTrue(more.pages.none { p -> p.items.any { it.app == "a" || it.app == "e" } })
        assertNull(Edit.fillFolder(start, Place.Cell(0, 2), emptyList()).at(0, 2, 0))
    }

    @Test fun addsPagesWhenFullAndTidiesThem() {
        val full = start.copy(pages = listOf(Page(2, 3, (0 until 6).map { app("x$it", it % 2, it / 2) })))
        val more = Edit.add(full, app("new", 0, 0), 0)!!
        assertEquals("new", more.at(1, 0, 0)!!.app)
        assertEquals(1, Edit.tidy(Edit.newPage(full)).pages.size)
        assertNull(Edit.toCell(full, Place.New, app("n", 0, 0), 0, 0, 0))
    }

    @Test fun choosesSortsAndRegrids() {
        val chosen = Edit.choose(start, listOf("p", "b", "d", "e", "new"), 0)!!
        assertEquals(setOf("p", "b", "d", "e", "new"), Edit.apps(chosen))
        assertEquals("b", chosen.at(0, 1, 0)!!.app)
        val sorted = Edit.sort(start, listOf("e", "b"))
        assertEquals(listOf("e", "b", "a"), listOf(sorted.at(0, 0, 0)!!.app, sorted.at(0, 1, 0)!!.app, sorted.at(1, 0, 0)!!.app))
        for (c in 3..7) for (r in 4..10) {
            val g = Edit.regrid(start, c, r)!!
            assertEquals(Edit.apps(start), Edit.apps(g))
            g.pages.forEach(::assertSound)
        }
        // The other pages change by as much as the first. One with a row more keeps it, and what is in it.
        val tall = start.copy(pages = start.pages + Page(4, 7, listOf(Item("controls", 0, 6, 4, 1))))
        assertEquals(listOf(5 to 6, 5 to 6, 5 to 7), Edit.regrid(tall, 5, 6)!!.pages.map { it.cols to it.rows })
        assertEquals(listOf(Item("controls", 0, 6, 5, 1)), Edit.regrid(tall, 5, 6)!!.pages[2].items)
        assertEquals(listOf(Item("controls", 0, 7, 4, 1)), Edit.regrid(tall, 4, 7)!!.pages[2].items.map { it.copy(y = it.y + 1) })
        // What moves on to a new page with a smaller grid still fits into it.
        val wide = Layout(Theme(), listOf(Page(6, 4, listOf(Item("weather", 0, 0, 6, 4))), Page(3, 4, listOf(Item("photo", 0, 0, 3, 4)))), emptyList(), emptyMap())
        Edit.add(wide, Item("calendar", 0, 0, 6, 3), 0)!!.pages.forEach(::assertSound)
    }

    @Test fun suggestsFrequentRecentAndTimely() {
        val h = 3_600_000L
        val now = 100 * 24 * h + 9 * h
        val opens = List(3) { Opened("often", now - (it + 1) * 24 * h - 6 * h) } + Opened("once", now - 30 * h) +
            List(3) { Opened("morning", now - (it + 1) * 24 * h) } + List(9) { Opened("longAgo", now - 40 * 24 * h) }
        assertEquals(listOf("morning", "often", "once", "longAgo"), Usage.rank(opens, now))
    }

    /** Thousands of random moves must never lose an app or leave an overlap. */
    @Test fun randomMovesKeepEverything() {
        val r = Random(7)
        fun contents(l: Layout) = (l.dock + l.pages.flatMap { p -> p.items.flatMap { i -> if (i.type == "folder") i.apps else listOf(i.app ?: i.type) } }).sorted()
        var l = start
        repeat(5000) {
            val page = r.nextInt(l.pages.size)
            val items = l.pages[page].items
            val pick = r.nextInt(items.size + l.dock.size + 1)
            val (from, item) = when {
                pick < items.size && items[pick].type == "folder" && r.nextBoolean() ->
                    items[pick].apps.random(r).let { Place.InFolder(page, pick, it) to app(it, 0, 0) }
                pick < items.size -> Place.Cell(page, pick) to items[pick]
                pick < items.size + l.dock.size -> (pick - items.size).let { Place.Dock(it) to app(l.dock[it], 0, 0) }
                else -> return@repeat
            }
            val to = r.nextInt(l.pages.size)
            val new = when (r.nextInt(3)) {
                0 -> item.app?.let { a -> Edit.toDock(l, from, a, r.nextInt(6)) }
                1 -> item.app?.let { a -> if (l.pages[to].items.isEmpty()) null else Edit.onto(l, from, a, to, r.nextInt(l.pages[to].items.size), "n") }
                else -> Edit.toCell(l, from, item, to, r.nextInt(4), r.nextInt(6))
            } ?: return@repeat
            assertEquals(contents(l), contents(new))
            new.pages.forEach(::assertSound)
            l = new
        }
    }
}
