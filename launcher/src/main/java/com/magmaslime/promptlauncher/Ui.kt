package com.magmaslime.promptlauncher

import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Collections
import java.util.Date
import java.util.WeakHashMap
import kotlin.math.roundToInt

// What every screen of the launcher is put together from.

/** Pixels in one dp. */
val Context.unit get() = resources.displayMetrics.density
val View.unit get() = resources.displayMetrics.density
fun Context.dp(v: Int) = (v * unit).toInt()
fun View.dp(v: Int) = (v * unit).toInt()

/** Colours on the sheets, the menus and the drawer, which are dark whatever the phone's own look is. */
object Dark {
    /** Words of second rank. */
    const val FAINT = 0x99FFFFFF.toInt()

    /** The boxes that rows stand in, and the lines between the rows. */
    const val PANEL = 0x1FFFFFFF
    const val LINE = 0x1AFFFFFF
    const val BLUE = 0xFF0A84FF.toInt()
    const val RED = 0xFFFF453A.toInt()
}

fun rounded(colour: Int, corner: Float) = GradientDrawable().apply { setColor(colour); cornerRadius = corner }

fun Context.words(words: String, size: Float, colour: Int = Color.WHITE, face: Typeface = Face.regular) = TextView(this).apply {
    text = words
    textSize = size
    typeface = face
    setTextColor(colour)
}

fun TextView.oneLine() = apply {
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
}

/** The small grey words above a box of rows. */
fun Context.heading(title: String) = words(title, 13f, Dark.FAINT).apply { setPadding(dp(16), dp(14), dp(16), dp(7)) }

/** Answers a touch the way rows in the phone's own settings do. */
fun View.ripple() {
    val found = TypedValue()
    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, found, true)
    setBackgroundResource(found.resourceId)
}

/** Where a view is on the screen, and how large it looks there. */
fun View.inWindow(): RectF {
    val p = IntArray(2)
    getLocationInWindow(p)
    return RectF(p[0].toFloat(), p[1].toFloat(), p[0] + width * scaleX, p[1] + height * scaleY)
}

/** What is seen where [front] covers [back]. */
fun over(front: Int, back: Int): Int {
    val a = Color.alpha(front) / 255f
    fun mix(part: (Int) -> Int) = (part(front) * a + part(back) * (1 - a)).roundToInt()
    return Color.rgb(mix(Color::red), mix(Color::green), mix(Color::blue))
}

/** Views that draw something which can change at any time. They don't have to say when they go. */
class Watchers {
    private val views: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    fun add(v: View) { views += v }
    fun redraw() = views.forEach { it.invalidate() }
}

// ---- lettering on a canvas

/** Everything that drawing words needs, set in one go. */
fun Paint.lettering(size: Float, colour: Int, face: Typeface = Face.medium, align: Paint.Align = Paint.Align.LEFT) = apply {
    textSize = size
    color = colour
    typeface = face
    textAlign = align
}

/** As much of [words] as there is [room] for. */
fun Paint.short(words: String, room: Float) =
    if (measureText(words) <= room) words else words.take(breakText(words, true, (room - measureText("…")).coerceAtLeast(0f), null)).trimEnd() + "…"

/** Makes the letters smaller, by up to a third, if that is what it takes to get [words] into [room]. */
fun Paint.snug(words: String, room: Float) = apply {
    val wide = measureText(words)
    if (wide > room) textSize *= maxOf(0.66f, 0.99f * room / wide)
}

/** Draws [words] left aligned, shortened to [room]. */
fun Canvas.fit(words: String, x: Float, y: Float, room: Float, paint: Paint) = drawText(paint.short(words, room), x, y, paint)

// ---- the phone

fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

/** A time the way the phone shows it, with 12 or 24 hours. */
fun Context.timeOfDay(t: LocalDateTime): String = DateFormat.getTimeFormat(this).format(Date.from(t.atZone(ZoneId.systemDefault()).toInstant()))

/** What opens from this grows out of it. */
fun View.growing(): Bundle? = growth()?.toBundle()

private fun View.growth() = if (isAttachedToWindow) ActivityOptions.makeScaleUpAnimation(this, 0, 0, width, height) else null

/**
 * Goes to a screen outside the launcher. It doesn't belong to home, so it stays open when someone goes there.
 * Only what is asked for the launcher itself is [ours]: Android shows some of that nowhere else. False if this phone has none for it.
 */
fun Context.startSafely(i: Intent, from: View? = null, ours: Boolean = false) = try {
    startActivity(if (ours) i else i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), from?.growing())
    true
} catch (_: Exception) {
    false
}

/** Goes where another app's [way] leads, and tells what was [seen] to be asked for there. False if it leads nowhere any more. */
fun Context.follow(way: PendingIntent, from: View?, seen: (Intent) -> Unit = {}): Boolean {
    val how = from?.growth() ?: ActivityOptions.makeBasic()
    // Android wants to hear that the other app may come to the front for this.
    if (Build.VERSION.SDK_INT >= 34) how.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    return try {
        way.send(this, 0, null, { _, what, _, _, _ -> what?.let(seen) }, Handler(Looper.getMainLooper()), null, how.toBundle())
        true
    } catch (_: PendingIntent.CanceledException) {
        false
    }
}

/** Opens whatever shows [address]: a web page, a day in the calendar, a place on the map. */
fun Context.visit(address: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(address)))

fun Context.openCalendar(at: Long = System.currentTimeMillis()) = visit("content://com.android.calendar/time/$at")

fun Context.openAppInfo() = startSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

fun Context.toClipboard(what: String, words: String) = getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(what, words))

/** Asks for a few words. [then] hears them without the spaces around them. */
fun Context.question(title: String, yes: String, note: String? = null, field: EditText.() -> Unit, then: (String) -> Unit) {
    val box = EditText(this).apply { isSingleLine = true; field() }
    AlertDialog.Builder(this).setTitle(title).setMessage(note)
        .setView(FrameLayout(this).apply { setPadding(dp(22), dp(8), dp(22), 0); addView(box) })
        .setPositiveButton(yes) { _, _ -> then(box.text.toString().trim()) }
        .setNegativeButton("Cancel", null).show()
}
