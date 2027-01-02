package com.magmaslime.promptlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.text.format.DateFormat
import android.view.View
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.concurrent.thread

data class Event(val title: String, val place: String, val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean, val color: Int) {
    /** An event ending at midnight doesn't belong to the day that starts then. */
    private val last: LocalDate get() = maxOf(start.toLocalDate(), end.minusNanos(1).toLocalDate())

    fun on(d: LocalDate) = d >= start.toLocalDate() && d <= last
}

/** This month's events and the coming week's, from the phone's own calendar. They never leave the phone. */
object Agenda {
    var events: List<Event> = emptyList()
        private set
    var loaded = false
        private set
    private var at = 0L
    private val views = Watchers()

    fun attach(v: View) = views.add(v)

    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Makes the next drawing read the calendar again. */
    fun forget() {
        at = 0
        views.redraw()
    }

    @Volatile private var changed = false
    private var watching: Context? = null

    /** On coming home: reads the calendar again only if it changed, or it has been a while. */
    fun wake() {
        if (watching == null || changed || System.currentTimeMillis() - at !in 0..1_800_000) forget()
    }

    private fun watch(app: Context) {
        if (watching === app) return
        try {
            app.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, object : ContentObserver(null) {
                override fun onChange(self: Boolean) { changed = true }
            })
            watching = app
        } catch (_: Exception) {
            // Then it is simply read every time.
        }
    }

    fun refresh(c: Context) {
        val now = System.currentTimeMillis()
        if (!allowed(c) || now - at in 0..60_000) return
        at = now
        val app = c.applicationContext
        watch(app)
        changed = false
        thread {
            val got = try { read(app) } catch (_: Exception) { null }
            Handler(Looper.getMainLooper()).post {
                if (got != null) {
                    events = got
                    loaded = true
                    views.redraw()
                }
            }
        }
    }

    private fun read(c: Context): List<Event> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val from = ms(today.withDayOfMonth(1).minusDays(1))
        val to = ms(maxOf(today.withDayOfMonth(1).plusMonths(1), today.plusDays(8)).plusDays(1))
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().appendPath("$from").appendPath("$to").build()
        val what = with(CalendarContract.Instances.TITLE) {
            arrayOf(this, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR)
        }
        return c.contentResolver.query(uri, what, "visible=1", null, "begin ASC")!!.use { q ->
            generateSequence { if (q.moveToNext()) q else null }.map {
                val allDay = it.getInt(4) == 1
                // All-day events are stored as midnight in Greenwich wherever the phone is.
                val z = if (allDay) ZoneOffset.UTC else zone
                fun time(i: Int) = LocalDateTime.ofInstant(Instant.ofEpochMilli(it.getLong(i)), z)
                Event(it.getString(0).orEmpty().ifBlank { "Event" }, it.getString(1).orEmpty(), time(2), time(3), allDay, it.getInt(5) or Color.BLACK)
            }.toList()
        }
    }

    /** What is still to come today and in the next seven days, each event once, under the day it is first of interest. */
    fun coming(events: List<Event>, now: LocalDateTime): List<Pair<LocalDate, Event>> {
        val seen = HashSet<Event>()
        return (0L..7L).map { now.toLocalDate().plusDays(it) }.flatMap { d ->
            events.filter { it.on(d) && (it.allDay || it.end > now) }.sortedWith(compareBy({ !it.allDay }, { it.start })).filter { seen.add(it) }.map { d to it }
        }
    }

    private fun day(d: LocalDate): String = when (ChronoUnit.DAYS.between(LocalDate.now(), d)) {
        0L -> ""
        1L -> "Tomorrow"
        else -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }

    /** Such as "10:00 – 11:30", "Tomorrow 9:00" or "Fri, all day". */
    fun time(c: Context, d: LocalDate, e: Event, now: LocalDateTime): String {
        val name = day(d)
        return when {
            e.allDay -> if (name.isEmpty()) "All day" else "$name, all day"
            name.isNotEmpty() -> "$name ${c.timeOfDay(e.start)}"
            e.start <= now -> "Now, until ${c.timeOfDay(e.end)}"
            else -> "${c.timeOfDay(e.start)} – ${c.timeOfDay(e.end)}"
        }
    }
}

/**
 * Shows more the bigger it is: as small as an icon just the date, a square what's next as well,
 * a wide one the month too, and a tall one gives both more room.
 */
@SuppressLint("ViewConstructor")
class CalendarTile(context: Context, private val colour: Int) : Tile(context, 60_000) {
    init {
        Agenda.attach(this)
    }

    override fun onDraw(canvas: Canvas) {
        Agenda.refresh(context)
        val p = Palette.of(context)
        // Darker on white, where a bright accent is hard to read.
        val accent = if (p.night) colour else FloatArray(3).also { Color.colorToHSV(colour, it) }.let { it[2] = minOf(it[2], 0.68f); Color.HSVToColor(it) }
        card(canvas, p.card, p.low)
        val w = width.toFloat()
        val h = height.toFloat()
        val wide = w > h * 1.4f && h > 130 * unit
        // Text keeps its size however big the card is; only small previews shrink it.
        val u = unit * minOf(1f, w / ((if (wide) 330 else 150) * unit), h / (58 * unit))
        val pad = 16 * u
        val now = LocalDateTime.now()
        val today = now.toLocalDate()
        val coming = Agenda.coming(Agenda.events, now)

        fun text(words: String, x: Float, y: Float, size: Float, colour: Int, room: Float, face: Typeface = Face.medium) =
            canvas.fit(words, x, y, room, paint.lettering(size * u, colour, face))

        /** Rather smaller than without its end, which is the day. */
        fun title(words: String, y: Float, size: Float) =
            canvas.fit(words, pad, y, w - 2 * pad, paint.lettering(size * u, p.text).snug(words, w - 2 * pad))

        /** Events from [y] down to [bottom], as many as fit. Returns how many that was. */
        fun list(x: Float, y: Float, room: Float, bottom: Float): Int {
            if (y + 32 * u > bottom) return 0
            val empty = when {
                !Agenda.allowed(context) -> "Tap to show" to "your events"
                !Agenda.loaded -> "" to ""
                coming.isEmpty() -> "Nothing planned" to "for the next week"
                else -> null
            }
            if (empty != null) {
                text(empty.first, x, y + 13 * u, 14f, p.text, room)
                text(empty.second, x, y + 30 * u, 12f, p.faint, room, Face.regular)
                return 0
            }
            var top = y
            var shown = 0
            for ((d, e) in coming) {
                if (top + 32 * u > bottom) break
                paint.color = e.color
                canvas.drawRoundRect(x, top, x + 3.5f * u, top + 31 * u, 2 * u, 2 * u, paint)
                text(e.title, x + 10 * u, top + 12.5f * u, 14f, p.text, room - 10 * u)
                val more = if (e.place.isNotEmpty() && w > 260 * unit) " · " + e.place else ""
                text(Agenda.time(context, d, e, now) + more, x + 10 * u, top + 28 * u, 12f, p.faint, room - 10 * u, Face.regular)
                top += 39 * u
                shown++
            }
            return shown
        }

        val week = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        val first = today.withDayOfMonth(1)
        val lead = ((first.dayOfWeek.value - week.value) + 7) % 7
        val rows = (lead + today.lengthOfMonth() + 6) / 7

        /** The whole month, with today filled in and a dot under days that have events. */
        fun month(x: Float, y: Float, across: Float, bottom: Float) {
            val col = across / 7
            val row = (bottom - y) / (rows + 1)
            paint.lettering(11 * u, p.faint, align = Paint.Align.CENTER)
            for (i in 0L..6L) canvas.drawText(week.plus(i).getDisplayName(TextStyle.NARROW, Locale.getDefault()), x + col * (i + 0.5f), y + row * 0.5f + 4 * u, paint)
            for (d in 1..today.lengthOfMonth()) {
                val at = lead + d - 1
                val cx = x + col * (at % 7 + 0.5f)
                val cy = y + row * (at / 7 + 1.5f)
                val date = first.withDayOfMonth(d)
                if (date == today) {
                    paint.color = accent
                    canvas.drawCircle(cx, cy, minOf(row, col) * 0.5f, paint)
                }
                paint.color = if (date == today) Color.WHITE else if (date < today) p.faint else p.text
                canvas.drawText("$d", cx, cy + 4 * u, paint)
                if (date != today && Agenda.events.any { it.on(date) }) {
                    paint.color = accent
                    canvas.drawCircle(cx, cy + 7.2f * u, 1.4f * u, paint)
                }
            }
        }

        val weekday = today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        val named = today.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMMd")
        val date = today.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
        when {
            w < 110 * unit -> {
                val short = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
                val s = minOf(w, h)
                val y = (h - s) / 2
                canvas.drawText(short, w / 2, y + s * 0.27f, paint.lettering(s * 0.17f, accent, align = Paint.Align.CENTER))
                canvas.drawText("${today.dayOfMonth}", w / 2, y + s * 0.78f, paint.lettering(s * 0.52f, p.text, Face.regular, Paint.Align.CENTER))
            }
            wide -> {
                val grid = (w - 2 * pad) * 0.46f
                text(named, pad + 5 * u, pad + 11 * u, 14f, accent, grid)
                month(pad, pad + 17 * u, grid, h - pad * 0.7f)
                val x = pad + grid + 18 * u
                val room = w - pad - x
                text("$weekday ${today.dayOfMonth}", x, pad + 11 * u, 14f, p.text, room)
                list(x, pad + 25 * u, room, h - pad * 0.8f)
            }
            // Too low for the month: today on the left, what's next beside it.
            w > h * 1.4f && w > 250 * unit -> {
                val left = 80 * u
                text(weekday, pad, h / 2 - 15 * u, 13f, accent, left)
                text("${today.dayOfMonth}", pad, h / 2 + 22 * u, 38f, p.text, left, Face.regular)
                val fit = minOf(maxOf(1, coming.size), ((h - 6 * u) / (39 * u)).toInt())
                list(pad + left, (h - (39 * fit - 8) * u) / 2, w - 2 * pad - left, h)
            }
            h > w * 1.4f || w > 260 * unit -> {
                text(weekday, pad, pad + 11 * u, 14f, accent, w - 2 * pad)
                title(date, pad + 37 * u, 24f)
                // Some months take six weeks. Rather no events than lines that run into each other.
                val half = maxOf(pad + 50 * u + (h - 2 * pad - 50 * u) * 0.52f, minOf(pad + 48 * u + 14 * u * (rows + 1), h - pad * 0.7f))
                month(pad, pad + 48 * u, w - 2 * pad, half)
                list(pad, half + 12 * u, w - 2 * pad, h - pad * 0.8f)
            }
            else -> {
                text(weekday, pad, pad + 11 * u, 13f, accent, w - 2 * pad)
                title(date, pad + 36 * u, 22f)
                val shown = list(pad, pad + 52 * u, w - 2 * pad, h - pad * 0.7f)
                val rest = coming.size - shown
                if (shown > 0 && rest > 0) canvas.drawText("+$rest", w - pad, pad + 11 * u, paint.lettering(11 * u, p.faint, align = Paint.Align.RIGHT))
            }
        }
        contentDescription = "$weekday, $date" + coming.take(3).joinToString("") { (d, e) -> ". ${e.title}, ${Agenda.time(context, d, e, now)}" }
    }
}
