package com.magmaslime.promptlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.LruCache

// The photo widget: always the same photo, or one of the latest and another each time the screen has been off.

/** The pictures on this phone. They are only looked at, and never leave it. */
object Photos {
    /** What the "format" of a photo widget can be: how many of the latest take turns, or those of which time. Only the camera's own, unless it says " all". */
    val FORMAT = Regex("([1-9]\\d{0,2}|week|month)( all)?")
    const val USUAL = "20"

    /** What Android has to be asked for. From Android 14 on, the answer can also be a few photos only. */
    val NEEDED = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    private fun has(c: Context, permission: String) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun allowed(c: Context) = NEEDED.any { has(c, it) }

    /** Only a few that the user chose can be seen. */
    fun few(c: Context) = allowed(c) && !has(c, NEEDED[0])

    /** In milliseconds. Not every picture knows when it was taken. */
    private const val TAKEN = "ifnull(datetaken, date_modified * 1000)"

    /** The pictures that [from] stands for, the latest first. If there are none, it takes the next best. Null if the phone can't say. */
    fun find(c: Context, from: String): List<Uri>? {
        if (!allowed(c)) return emptyList()
        // Raw files take seconds to open, and the camera keeps an ordinary picture beside each.
        val any = "mime_type NOT LIKE 'image/x-%'"
        if (few(c)) return ask(c, any)
        val folder = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
        val taken = "$any AND $folder LIKE '%DCIM/%' AND $folder NOT LIKE '%Screenshot%'"
        val time = from.removeSuffix(" all")
        val which = if (time == from) taken else any
        val days = when (time) {
            "week" -> 7
            "month" -> 30
            else -> 0
        }
        val most = time.toIntOrNull() ?: USUAL.toInt()
        if (days > 0) ask(c, "$which AND $TAKEN > ${System.currentTimeMillis() - days * 86_400_000L}")?.let { if (it.isNotEmpty()) return it }
        return ask(c, which, most)?.ifEmpty { ask(c, any, most) }
    }

    /** False if a picture was deleted or is in the phone's bin. */
    fun there(c: Context, uri: Uri) = ask(c, "_id = ${ContentUris.parseId(uri)}")?.isNotEmpty() ?: true

    private fun ask(c: Context, where: String, most: Int = Int.MAX_VALUE): List<Uri>? = try {
        val all = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        c.contentResolver.query(all, arrayOf("_id"), where, null, "$TAKEN DESC")?.use { q ->
            generateSequence { if (q.moveToNext()) ContentUris.withAppendedId(all, q.getLong(0)) else null }.take(most).toList()
        }
    } catch (_: Exception) {
        null
    }

    // ---- taking turns

    /** What was shown, the latest last. Only used on the thread that loads them. */
    private val past = linkedSetOf<Uri>()

    /** A few in the order they should be tried: those that had no turn yet, then any that wasn't shown lately. Null if the phone can't say. */
    fun next(c: Context, from: String): List<Uri>? {
        val not = unwanted(c)
        val all = find(c, from)?.filter { it.lastPathSegment !in not } ?: return null
        val lately = past.toList().takeLast(all.size / 2).toSet()
        return all.filter { it !in lately }.shuffled().sortedBy { it in past }.take(3)
    }

    fun shown(uri: Uri) {
        past -= uri
        past += uri
        if (past.size > 500) past -= past.first()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** The numbers of those that never get a turn. */
    fun unwanted(c: Context): Set<String> = prefs(c).getStringSet("unwantedPhotos", null).orEmpty().toSet()
    fun never(c: Context, uri: Uri) = prefs(c).edit().putStringSet("unwantedPhotos", unwanted(c) + uri.lastPathSegment!!).apply()
    fun forgive(c: Context) = prefs(c).edit().remove("unwantedPhotos").apply()
}

/** Shows the picture at [one], or if there is none, takes turns with those that [from] stands for. [place] tells widgets that do the same apart. */
@SuppressLint("ViewConstructor")
class PhotoTile(context: Context, private val one: String?, private val from: String, place: Int) : Tile(context, 3_600_000) {
    /** A picture that is sharp enough for a widget whose longer side is [side]. */
    private class Shot(val uri: Uri, val picture: Bitmap, var side: Int) {
        var seen = false
    }

    private val key = one ?: "$place $from"
    private var shot = shots[key]

    /** What it fades from, and since when. */
    private var before: Shot? = null
    private var since = 0L
    private var busy = false

    /** Nothing was found to show. */
    private var none = false

    /** How often the phone couldn't say what there is. */
    private var tries = 0

    /** The picture that has its turn now. */
    val turn: Uri? get() = if (one == null) shot?.uri else null

    init {
        contentDescription = "Photo"
    }

    override fun onDraw(canvas: Canvas) {
        val now = shot
        val may = one != null || Photos.allowed(context)
        val dull = now != null && now.side < maxOf(width, height)
        if (may && (dull || now == null && !none)) load()
        val t = if (now == null) 0f else ((SystemClock.uptimeMillis() - since) / FADE).coerceIn(0f, 1f)
        if (t < 1f) before?.let { draw(canvas, it, 1f) } ?: card(canvas, 0xFF2C2C2E.toInt())
        if (now != null) {
            draw(canvas, now, t)
            now.seen = true
            if (t < 1f) postInvalidateOnAnimation() else before = null
        } else if (!may || none) {
            paint.lettering(minOf(width * 0.085f, 15 * unit), 0xB3FFFFFF.toInt(), align = Paint.Align.CENTER)
            canvas.drawText(if (!may) "Tap to show photos" else if (one != null) "Choose a photo" else "No photos yet", width / 2f, height / 2f, paint)
        }
    }

    /** Fills the card with a picture, however faint. */
    private fun draw(canvas: Canvas, s: Shot, strength: Float) {
        val p = s.picture
        val scale = maxOf(width / p.width.toFloat(), height / p.height.toFloat())
        // Nobody chose how these are cut. Faces are more often near the top.
        val cut = if (one == null) 0.35f else 0.5f
        paint.shader = BitmapShader(p, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate((width - p.width * scale) / 2, (height - p.height * scale) * cut) })
        }
        card(canvas, Color.argb((255 * strength).toInt(), 255, 255, 255))
    }

    /** Goes on to another picture. */
    fun next() = load(another = true)

    private fun load(another: Boolean = false) {
        val side = maxOf(width, height)
        if (busy || side == 0) return
        busy = true
        val same = one?.let { Uri.parse(it) } ?: if (another) null else shot?.uri
        work.execute {
            val some = if (same != null) listOf(same) else Photos.next(context, from)
            val got = some?.firstNotNullOfOrNull { uri -> Fit.load(context, uri) { w, h -> minOf(w, h) / side }?.let { Shot(uri, it, side) } }
            if (got != null && one == null) Photos.shown(got.uri)
            post { loaded(got, side, over = some?.isEmpty() == true) }
        }
    }

    /** [over] if there's nothing left that could be shown. */
    private fun loaded(got: Shot?, side: Int, over: Boolean) {
        if (got != null) {
            // The same one, only sharper, just takes its place.
            if (got.uri != shot?.uri) {
                before = shot
                since = SystemClock.uptimeMillis()
            }
            shot = got
            shots.put(key, got)
        } else if (over) {
            shot = null
            before = null
            shots.remove(key)
        } else shot?.side = side
        none = shot == null && (over || tries > 1)
        // Photos can't be read yet in the first moments after the phone has started. So it asks again, less and less often.
        if (shot == null && !over && tries < 6) postDelayed({ busy = false; load() }, 2_000L shl tries++)
        else {
            busy = false
            tries = 0
        }
        invalidate()
    }

    /** The next one is laid out while nobody is looking, unless this one hasn't been seen yet. */
    private val asleep = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (shot?.seen != false && Photos.allowed(context)) next()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (one == null) context.registerReceiver(asleep, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onDetachedFromWindow() {
        if (one == null) context.unregisterReceiver(asleep)
        super.onDetachedFromWindow()
    }

    /** One that was deleted meanwhile, or may no longer be seen, doesn't stay. */
    override fun onVisibilityAggregated(visible: Boolean) {
        if (!busy) none = false
        super.onVisibilityAggregated(visible)
        val uri = turn ?: return
        if (visible) work.execute { if (!Photos.there(context, uri)) post { if (turn == uri) next() } }
    }

    private companion object {
        const val FADE = 400f

        /** Kept so that redrawing the home screen doesn't make them flicker. */
        val shots = LruCache<String, Shot>(4)
    }
}

// ---- its place in the launcher

fun HomeActivity.askForPhotos() = requestPermissions(Photos.NEEDED, Request.PHOTOS)

/** Which photos a widget shows. */
fun HomeActivity.photoSheet(item: Item) {
    val rows = Rows(this)
    var now = item
    lateinit var fill: () -> Unit
    fun use(from: String) {
        val new = now.copy(text = null, format = from)
        replace(now, new)
        now = new
    }
    fun takeTurns(from: String) {
        showing?.dismiss()
        use(from)
        if (!Photos.allowed(this)) askForPhotos()
    }
    fill = {
        rows.clear()
        val turns = now.text == null
        val from = now.format ?: Photos.USUAL
        val time = from.removeSuffix(" all")
        val all = from != time
        rows.section("A new one each time you unlock")
        if (Photos.few(this)) {
            rows.link("The photos you allowed", if (turns) "✓" else "") { takeTurns(from) }
            rows.link("Allow other photos, or all") { showing?.dismiss(); askForPhotos() }
        } else {
            val latest = time.toIntOrNull() ?: Photos.USUAL.toInt()
            for ((id, name) in listOf("$latest" to "Last $latest photos", "week" to "Last 7 days", "month" to "Last 30 days"))
                rows.link(name, if (turns && id == time) "✓" else "") { takeTurns(if (all) "$id all" else id) }
            if (turns) rows.toggle("Only photos you took", !all, "Leaves out screenshots, downloads and saved pictures.") { use(if (all) time else "$time all"); fill() }
        }
        val out = Photos.unwanted(this).size
        if (out > 0) rows.link("Show hidden photos again", "$out") { Photos.forgive(this); fill() }
        rows.section("Always the same one")
        rows.link("Choose a photo", if (turns) "" else "✓") { showing?.dismiss(); choosePhoto(now) }
    }
    fill()
    sheet("Photo", rows)
}
