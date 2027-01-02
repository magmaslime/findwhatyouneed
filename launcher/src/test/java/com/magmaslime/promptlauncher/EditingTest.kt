package com.magmaslime.promptlauncher

import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Moving things about by hand, and folders. */
class EditingTest : HomeTest() {
    @Test fun moveWhileEditing() {
        edit()
        shot("5-edit")
        drag(icon("Chess"), cell(3, 5)) { shot("5-edit-drag") }
        val now = items().first { it.app == "app.chess" }
        assertEquals(3 to 5, now.x to now.y)
        press("Undo")
        assertEquals(3 to 2, items().first { it.app == "app.chess" }.let { it.x to it.y })
        press("Done")
        assertNull(text("Done"))
    }

    @Test fun holdShowsMenuAndMovingOnPicksUp() {
        val (x, y) = icon("Chess")
        touch(x, y, hold = 700)
        shot("5-menu")
        assertNotNull(described("Remove from Home Screen"))
        assertNull("menu should not start editing", text("Done"))
        touch(window.width * 0.1f, window.height * 0.9f) // outside closes it
        assertNull(described("Remove from Home Screen"))

        drag(icon("Chess"), cell(0, 5), hold = 700)
        assertEquals(0 to 5, items().first { it.app == "app.chess" }.let { it.x to it.y })
        assertNull(described("Remove from Home Screen"))
        assertNotNull(text("Done"))
    }

    @Test fun droppingOnAnAppMakesAFolder() {
        edit()
        val chess = icon("Chess")
        drag(chess, icon("Camera")) { shot("5-onto") }
        val folder = items().single { it.type == "folder" }
        assertEquals(listOf("app.camera", "app.chess"), folder.apps)

        // Another one in, then rename it.
        drag(icon("Mail"), icon(folder.text!!))
        assertEquals(3, items().single { it.type == "folder" }.apps.size)
        press(folder.text!!)
        val name = find { it is EditText } as EditText
        name.setText("Stuff")
        shot("5-folder")

        // Out again.
        val inside = find { it is FolderGrid }!!
        val mail = find(inside) { it.contentDescription == "Mail" }!!
        drag(centre(mail.tag as View), window.width / 2f to window.height * 0.12f, cell(0, 5), hold = 700, rest = 700)
        val after = items().single { it.type == "folder" }
        assertEquals("Stuff", after.text)
        assertEquals(listOf("app.camera", "app.chess"), after.apps)
        assertEquals(0 to 5, items().first { it.app == "app.mail" }.let { it.x to it.y })
    }

    @Test fun foldersCanBeEditedFromInside() {
        val all = names.map { "app.${it.lowercase()}" }
        store().save(Layout(Theme(iconShape = "rounded"), listOf(Page(4, 6, listOf(Item("folder", 0, 0, 1, 1, text = "Big", apps = all.drop(1)), Item("app", 1, 0, 1, 1, app = all[0])))), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        fun inside() = items().single { it.type == "folder" }.apps
        fun grid() = find { it is FolderGrid } as FolderGrid
        fun app(name: String) = centre(find(grid()) { it.contentDescription == name }!!.tag as View)
        press("Big")

        // Held between apps, the folder starts to wiggle and stays open.
        val o = IntArray(2).also { grid().getLocationInWindow(it) }
        touch(o[0] + grid().width * 0.9f, o[1] + grid().height * 0.9f, hold = 700)
        settle()
        shot("13-folder-edit")
        assertNotNull(described("Finish folder"))

        // Dragging reorders.
        val (x, y) = app("Chat")
        drag(x to y, app("Maps"), hold = 700, rest = 300) { shot("13-folder-drag") }
        assertEquals(listOf("app.browser", "app.camera", "app.maps", "app.chat"), inside().take(4))
        assertEquals(11, inside().size)

        // The minus takes an app out; the plus puts one in.
        val f = find(grid()) { it.contentDescription == "Camera" }!!.parent as FrameLayout
        val (bx, by) = f.badgeCentre()!!
        touch(bx, by)
        assertTrue("app.camera" !in inside())
        press("Undo in folder")
        assertTrue("app.camera" in inside())
        press("Add to folder")
        val list = find { it is TickList } as TickList
        list.setSelection(list.count - 1)
        settle()
        press("Phone, off")
        press("Save")
        assertEquals("app.phone", inside().last())
        assertTrue(items().none { it.app == "app.phone" })
        press("Finish folder")
        assertNull(described("Finish folder"))
        assertNotNull("the folder should stay open", find { it is FolderGrid })
        assertEquals(setOf("app.phone") + all, inside().toSet())

        // From an app's menu too.
        val (cx, cy) = app("Chess")
        touch(cx, cy, hold = 700)
        press("Edit Folder")
        assertNotNull(described("Finish folder"))
    }

    @Test fun anEmptiedFolderClosesAndLeavesTheNextOneAlone() {
        val folders = listOf(Item("folder", 0, 0, 1, 1, text = "One", apps = listOf("app.chess")), Item("folder", 1, 0, 1, 1, text = "Two", apps = listOf("app.mail", "app.maps")))
        store().save(Layout(Theme(iconShape = "rounded"), listOf(Page(4, 6, folders)), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
        keyboard(0)
        press("One")
        assertEquals("an open folder reaches under the bar at the bottom", (24 * root.unit).toInt(), find { it is OpenFolder }!!.paddingBottom)
        val grid = find { it is FolderGrid } as FolderGrid
        val o = grid.inWindow()
        touch(o.left + o.width() * 0.9f, o.top + o.height() * 0.9f, hold = 700)
        settle()
        val (x, y) = (find(grid) { it.contentDescription == "Chess" }!!.parent as FrameLayout).badgeCentre()!!
        touch(x, y)
        settle()
        assertNull("nothing is left to show", find { it is FolderGrid })
        assertEquals(folders.drop(1), items())
        press("Undo")
        assertEquals(folders, items())
    }

    @Test fun dragToDockAndToANewPage() {
        edit()
        val y = window.height - 60f * home.resources.displayMetrics.density
        drag(icon("Chess"), window.width / 2f to y)
        assertEquals(listOf("app.chess"), saved().dock)
        drag(icon("Mail"), window.width - 5f to window.height / 2f, window.width / 2f to window.height / 2f, rest = 800)
        assertEquals(2, saved().pages.size)
        assertEquals("app.mail", items(1).single().app)
        assertTrue(items(0).none { it.app == "app.mail" || it.app == "app.chess" })
        press("Done")
        shot("5-dock")
    }

    @Test fun badgesRemoveAndGalleryAdds() {
        edit()
        val frame = described("Chess")!!.parent as FrameLayout
        val (x, y) = frame.badgeCentre()!!
        touch(x, y)
        assertTrue(items().none { it.app == "app.chess" })
        press("Add")
        shot("5-gallery")
        press("Add Now playing")
        assertEquals(1, items().count { it.type == "music" })
        press("Add")
        press("Add Apps")
        shot("5-picker")
        val list = find { it is TickList } as TickList
        list.setSelection(list.count - 1)
        settle()
        press("Racer, off")
        list.setSelection(0)
        settle()
        press("Mail, on")
        press("Save")
        assertTrue(items().none { it.app == "app.mail" })
        assertEquals(1, items().count { it.app == "app.racer" })
    }

    @Test fun folderZoomsAndCloses() {
        use(night)
        val (x, y) = centre(described("Games")!!)
        touch(x, y)
        settle()
        shot("6-folder")
        assertNotNull("folder did not open", text("Racer"))
        @Suppress("DEPRECATION") home.onBackPressed()
        settle()
        assertNull(text("Racer"))
    }
}
