package com.magmaslime.promptlauncher

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.TextView
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The phone's pictures, asked for with the same words as Android's own list of them. */
class Gallery : ContentProvider() {
    private lateinit var db: SQLiteDatabase

    /** False while the phone is still starting. */
    var ready = true

    override fun onCreate(): Boolean {
        db = SQLiteDatabase.create(null)
        db.execSQL("CREATE TABLE images (_id INTEGER PRIMARY KEY, datetaken INTEGER, date_modified INTEGER, relative_path TEXT, mime_type TEXT)")
        return true
    }

    /** Taken so many [hours] ago; [known] if the picture says so itself. */
    fun add(id: Int, hours: Int, folder: String = "DCIM/Camera/", kind: String = "image/jpeg", known: Boolean = true) {
        val at = System.currentTimeMillis() - hours * 3_600_000L
        db.execSQL("INSERT INTO images VALUES ($id, ${if (known) at else null}, ${at / 1000}, '$folder', '$kind')")
    }

    fun remove(id: Int) = db.execSQL("DELETE FROM images WHERE _id = $id")

    override fun query(uri: Uri, what: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        require(ready) { "Volume external not found" }
        return db.query("images", what, where, args, null, null, order)
    }

    /** Each picture has a colour of its own. */
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = File(context!!.cacheDir, "${uri.lastPathSegment}.png")
        val b = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(colour(uri)) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri) = "image/png"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

    companion object {
        fun colour(uri: Uri) = Color.HSVToColor(floatArrayOf(uri.lastPathSegment!!.toInt() * 47 % 360f, 0.8f, 0.9f))
    }
}

/** The photo widget: which photos it takes turns with, and when. */
class PhotosTest : HomeTest() {
    private val gallery: Gallery by lazy { Robolectric.buildContentProvider(Gallery::class.java).create("media").get() }
    private val tile get() = find { it is PhotoTile } as PhotoTile
    private val turn get() = tile.turn?.lastPathSegment?.toInt()

    @Before fun forget() {
        fun kept(from: Class<*>, name: String) = from.getDeclaredField(name).apply { isAccessible = true }.get(null)
        (kept(PhotoTile::class.java, "shots") as LruCache<*, *>).evictAll()
        (kept(Photos::class.java, "past") as MutableCollection<*>).clear()
    }

    /** A home screen with a photo widget and little else. */
    private fun photo(text: String? = null, format: String? = null) {
        store().save(Layout(Theme(), listOf(Page(4, 6, listOf(Item("photo", 0, 0, 2, 2, text = text, format = format)))), emptyList(), emptyMap()), null)
        controller.destroy()
        launch()
    }

    private fun allow(vararg what: String = Photos.NEEDED) = shadowOf(app).grantPermissions(*what)

    /** What the phone does by itself all the time. */
    private fun look(): Bitmap = Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888).also { tile.draw(Canvas(it)) }

    private fun showsOne() {
        settle()
        until("a photo") { look(); turn != null }
    }

    private fun sleep() {
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        settle()
    }

    private fun find(from: String) = Photos.find(app, from)!!.map { it.lastPathSegment!!.toInt() }

    @Test fun takesTurnsWithTheLatestPhotos() {
        for (i in 1..30) gallery.add(i, hours = i)
        gallery.add(100, hours = 0, folder = "DCIM/Screenshots/")
        gallery.add(101, hours = 0, folder = "Download/")
        gallery.add(102, hours = 0, folder = "DCIM/Expert RAW/", kind = "image/x-adobe-dng")
        photo()
        look()
        assertNull("looked without being allowed to", turn)
        shot("23-photo-ask")

        // Asks when it is tapped, and not before.
        assertNull(shadowOf(home).lastRequestedPermission)
        press("Photo")
        assertArrayEquals(Photos.NEEDED, shadowOf(home).lastRequestedPermission.requestedPermissions)
        allow()
        home.onRequestPermissionsResult(Request.PHOTOS, Photos.NEEDED, IntArray(2) { PackageManager.PERMISSION_GRANTED })
        showsOne()
        settle()
        assertEquals(Gallery.colour(tile.turn!!), look().let { it.getPixel(it.width / 2, it.height / 2) })
        shot("23-photo")

        // Another one each time the screen has been off: each of the last twenty before one comes back, and none again soon.
        val seen = mutableListOf(turn!!)
        repeat(35) {
            val was = turn
            sleep()
            until("another photo") { turn != was }
            look()
            seen += turn!!
        }
        assertEquals((1..20).toSet(), seen.take(20).toSet())
        assertEquals((1..20).toSet(), seen.toSet())
        for (part in seen.windowed(10)) assertEquals("one came back too soon: $part", part.size, part.toSet().size)

        // One that nobody has seen yet keeps its turn, and so does the one that is showing when the home screen is redrawn.
        sleep()
        until("another photo") { turn != seen.last() }
        val fresh = turn
        repeat(3) { sleep(); Thread.sleep(50); settle() }
        assertEquals(fresh, turn)
        home.render()
        settle()
        assertEquals(fresh, turn)

        // A tap shows it whole.
        shadowOf(home).clearNextStartedActivities()
        press("Photo")
        val opened = shadowOf(home).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(tile.turn, opened.data)
        assertEquals("image/*", opened.type)
    }

    @Test fun findsWhatIsMeant() {
        for (i in 1..30) gallery.add(i, hours = i * 12)
        gallery.add(40, hours = 24 * 20)
        gallery.add(41, hours = 24 * 40)
        gallery.add(50, hours = 1, folder = "DCIM/Screenshots/")
        gallery.add(51, hours = 2, folder = "Pictures/Messenger/", known = false)
        gallery.add(52, hours = 24 * 9, folder = "Download/")
        assertEquals("found without being allowed to", emptyList<Int>(), find("20"))
        allow()
        assertEquals((1..20).toList(), find("20"))
        assertEquals(listOf(1, 2, 3), find("3"))
        assertEquals((1..13).toList(), find("week"))
        assertEquals((1..30).toList() + 40, find("month"))
        assertEquals(listOf(50, 51, 1, 2), find("4 all"))
        assertEquals(listOf(50, 51) + (1..13), find("week all"))
        assertTrue(52 in find("month all"))
        assertFalse(41 in find("month all"))

        // Nothing from this week: rather the latest. Nothing from the camera: rather something else.
        for (i in 1..13) gallery.remove(i)
        assertEquals((14..30).toList() + listOf(40, 41), find("week"))
        for (i in 14..41) gallery.remove(i)
        assertEquals(listOf(50, 51, 52), find("week"))
    }

    @Test fun aFewAllowedPhotosAreAllMeant() {
        // Android shows only those that were chosen.
        for (i in 1..3) gallery.add(i, hours = 24 * 100 * i, folder = if (i == 2) "DCIM/Screenshots/" else "DCIM/Camera/")
        allow(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(listOf(1, 2, 3), find("week"))
        photo(format = "week")
        showsOne()
        touchAndHold()
        press("Choose Photos")
        assertNotNull(text("The photos you allowed"))
        assertNull(text("Last 7 days"))
        press("Allow other photos, or all")
        assertArrayEquals(Photos.NEEDED, shadowOf(home).lastRequestedPermission.requestedPermissions)
    }

    private fun touchAndHold() = centre(tile).let { (x, y) -> touch(x, y, hold = 700) }

    @Test fun whichPhotosCanBeChosen() {
        for (i in 1..30) gallery.add(i, hours = i * 12)
        // One that was picked before the widget could take turns stays until something else is chosen.
        photo(text = "content://media/picker/0/7")
        assertNull(tile.turn)
        press("Photo")
        assertEquals("✓", beside("Choose a photo"))
        assertNull("only means something for turns", text("Only photos you took"))
        shot("23-photo-sheet-one")
        press("Last 7 days")
        assertEquals(null to "week", items()[0].let { it.text to it.format })
        assertArrayEquals(Photos.NEEDED, shadowOf(home).lastRequestedPermission.requestedPermissions)
        allow()
        home.onRequestPermissionsResult(Request.PHOTOS, Photos.NEEDED, IntArray(2) { PackageManager.PERMISSION_GRANTED })
        showsOne()
        assertTrue(turn!! in 1..13)

        touchAndHold()
        shot("23-photo-menu")
        press("Choose Photos")
        assertEquals("✓", beside("Last 7 days"))
        shot("23-photo-sheet")
        press("Only photos you took")
        assertEquals("week all", items()[0].format)
        press("Last 30 days")
        assertEquals("month all", items()[0].format)
        assertNull(home.showing)

        touchAndHold()
        press("Choose Photos")
        press("Choose a photo")
        assertEquals("android.provider.action.PICK_IMAGES", shadowOf(home).nextStartedActivityForResult.intent.action)
        settle()
        repeat(4) { home.undo(); settle() }
        assertEquals("content://media/picker/0/7", items()[0].text)
    }

    /** What stands at the end of a row. */
    private fun beside(row: String) = everything(described(row)!!).filterIsInstance<TextView>().map { it.text.toString() }.last()

    @Test fun aPhotoCanBeSkippedAndNeverComeBack() {
        for (i in 1..3) gallery.add(i, hours = i)
        allow()
        photo()
        showsOne()
        val first = turn
        touchAndHold()
        press("Next Photo")
        until("the next photo") { turn != first }
        val second = turn!!
        touchAndHold()
        press("Never Show This One")
        until("another instead") { turn != second }
        repeat(6) {
            look()
            val was = turn
            sleep()
            until("another photo") { turn != was }
            assertNotEquals(second, turn)
        }

        touchAndHold()
        press("Choose Photos")
        assertEquals("1", beside("Show hidden photos again"))
        press("Show hidden photos again")
        assertNull(text("Show hidden photos again"))
        assertEquals(emptySet<String>(), Photos.unwanted(app))
    }

    @Test fun waitsForAPhoneThatIsStillStarting() {
        gallery.add(1, hours = 1)
        gallery.ready = false
        allow()
        photo()
        settle()
        val blank = look()
        repeat(4) { Thread.sleep(30); settle() }
        assertTrue("says there are none before it can know", blank.sameAs(look()))
        until("a word about it") { !blank.sameAs(look()) }
        gallery.ready = true
        until("a photo") { turn == 1 }
    }

    @Test fun aDeletedPhotoIsGoneAtOnce() {
        for (i in 1..2) gallery.add(i, hours = i)
        allow()
        photo()
        showsOne()
        val first = turn!!
        gallery.remove(first)
        // Seen again, after another app was in front.
        controller.pause().stop().visible().start().resume()
        tile.onVisibilityAggregated(true)
        until("the other photo") { turn == 3 - first }
        gallery.remove(3 - first)
        tile.onVisibilityAggregated(true)
        until("no photo") { turn == null }
        assertEquals("the deleted photo can still be seen", 0xFF2C2C2E.toInt(), look().let { it.getPixel(it.width / 2, it.height / 4) })
        shot("23-photo-none")
        // It looks again by itself.
        gallery.add(9, hours = 0)
        sleep()
        until("a new photo") { turn == 9 }
    }
}
