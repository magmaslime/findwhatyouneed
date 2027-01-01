package com.magmaslime.promptlauncher

import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowToast

/** Making things larger and smaller by their corner. */
class StretchTest : HomeTest() {
    private fun page() = home.views[home.page]
    private fun at(type: String) = items().indexOfFirst { it.type == type }
    private fun frame(type: String) = page().frame(at(type))
    private fun grip(type: String) = frame(type).gripCentre()!!

    /** How far it is from one cell to the next. */
    private fun cells(across: Float, down: Float) = page().run { width / page.cols * across to height / page.rows * down }

    /** Pulls the corner of the [type] by so many cells. */
    private fun pull(type: String, across: Float, down: Float, before: () -> Unit = {}) {
        val from = grip(type)
        val (x, y) = cells(across, down)
        drag(from, from.first + x to from.second + y, before = before)
    }

    private fun size(type: String) = items().single { it.type == type }.run { listOf(x, y, w, h) }

    @Test fun pullingACornerChangesTheSize() {
        tidy()
        edit()
        val before = saved()
        shot("24-grips")
        // At the right edge the corner to pull is the left one.
        assertTrue(grip("photo").first < centre(frame("photo")).first)
        assertTrue(grip("music").first > centre(frame("music")).first)
        val maps = items().indexOfFirst { it.app == "app.maps" }
        val folder = at("folder")
        pull("photo", -1.1f, 0.9f) {
            shot("24-stretch")
            assertEquals("nothing is final yet", before, saved())
            assertTrue("what is in the way makes room", page().frame(maps).run { translationX != 0f || translationY != 0f })
            assertEquals("what isn’t stays", 0f, page().frame(folder).translationX, 0f)
        }
        assertEquals(listOf(1, 3, 3, 3), size("photo"))
        saved().pages.forEach(::assertSound)
        assertEquals(Edit.apps(before), Edit.apps(saved()))
        assertEquals("only one of it is left", 1, count { it is PhotoTile })
        assertEquals(1f, frame("photo").alpha, 0f)
        shot("24-stretched")

        pull("photo", 1f, -2.2f)
        assertEquals(listOf(2, 3, 2, 1), size("photo"))
        press("Undo")
        press("Undo")
        assertEquals("each was one step", before, saved())
    }

    private fun count(v: View = window, test: (View) -> Boolean): Int =
        (if (test(v)) 1 else 0) + if (v is android.view.ViewGroup) (0 until v.childCount).sumOf { count(v.getChildAt(it), test) } else 0

    @Test fun aFolderIsSmallOrLarge() {
        tidy()
        edit()
        pull("folder", 0.9f, 0.9f) {
            shot("24-folder")
            // Its apps can be opened from there once it is large, so they show while it is pulled already.
            assertNotNull(described("Notes"))
        }
        assertEquals(listOf(2, 2), size("folder").drop(2))
        pull("folder", 3f, 2f)
        assertEquals("larger than that there is none", listOf(2, 2), size("folder").drop(2))
        pull("folder", -1f, -1f)
        assertEquals(listOf(1, 1), size("folder").drop(2))
    }

    @Test fun nothingGetsTooSmallToReadOrLargerThanItCanUse() {
        tidy()
        edit()
        pull("music", -3.5f, 1.5f)
        assertEquals("a bar stays one", listOf(0, 2, 2, 1), size("music"))
        pull("hero", -3.5f, 0f)
        assertEquals(listOf(0, 0, 2, 2), size("hero"))
        pull("photo", 1.5f, -1.5f)
        assertEquals(listOf(3, 3, 1, 1), size("photo"))
    }

    @Test fun whatDoesNotFitGoesToTheNextPage() {
        val apps = (0..7).map { Item("app", it % 4, 1 + it / 4, 1, 1, app = ids[it]) }
        store().save(Layout(Theme(), listOf(Page(4, 3, listOf(Item("calendar", 0, 0, 3, 1), Item("battery", 3, 0, 1, 1)) + apps)), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        home.edit(true)
        settle()
        val before = saved()
        pull("calendar", 0f, 1f) { shot("24-over") }
        assertEquals(listOf(0, 0, 3, 2), size("calendar"))
        assertEquals("What didn’t fit is on another page now", ShadowToast.getTextOfLatestToast())
        assertEquals(Edit.apps(before), Edit.apps(saved()))
        assertEquals(2, saved().pages.size)
        saved().pages.forEach(::assertSound)
        press("Undo")
        assertEquals(before, saved())
    }

    @Test fun lettingGoWhereItWasOrBeingInterruptedChangesNothing() {
        tidy()
        edit()
        val before = saved()
        pull("photo", -0.3f, 0.2f)
        assertEquals(before, saved())
        val (x, y) = grip("photo")
        val (dx, dy) = cells(-1f, 1f)
        fun send(what: Int, x: Float, y: Float) = window.dispatchTouchEvent(MotionEvent.obtain(0, 200, what, x, y, 0))
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, x + dx / 2, y + dy / 2)
        send(MotionEvent.ACTION_MOVE, x + dx, y + dy)
        assertTrue(home.stretch.on)
        send(MotionEvent.ACTION_CANCEL, x + dx, y + dy)
        settle()
        assertEquals(before, saved())
        assertEquals(1, count { it is PhotoTile })
        assertEquals(View.VISIBLE, frame("photo").visibility)
        // And when the screen goes off in the middle of it.
        send(MotionEvent.ACTION_DOWN, x, y)
        send(MotionEvent.ACTION_MOVE, x + dx, y + dy)
        controller.pause().stop().start().resume()
        settle()
        assertEquals(before, saved())
        assertEquals(1, count { it is PhotoTile })
    }

    @Test fun theMenuShowsWhere() {
        tidy()
        val (x, y) = centre(described("Photo")!!)
        touch(x, y, hold = 700)
        settle()
        press("Resize")
        assertNull(home.showing)
        assertEquals("Drag the corner to change the size", ShadowToast.getTextOfLatestToast())
        assertNotNull(text("Done"))
        // Touching the corner without pulling it does what touching the thing does.
        val (gx, gy) = grip("photo")
        touch(gx, gy)
        settle()
        assertNotNull("still editing", text("Done"))
        assertNotNull(described("Remove from Home Screen"))
        back()
        assertNull("an app has one size", page().frame(items().indexOfFirst { it.type == "app" }).gripCentre())
    }
}
