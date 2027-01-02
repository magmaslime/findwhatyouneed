package com.magmaslime.promptlauncher

import java.time.LocalDateTime
import org.json.JSONArray
import org.json.JSONObject

/** Other home screens for other parts of the day. Each is a whole layout of its own; the everyday one has the id "". */
object Focus {
    class Mode(val id: String, val name: String, val note: String, val icon: Int, val plan: Plan)

    /** When a mode comes on by itself. Times are minutes after midnight, days 1 (Monday) to 7. */
    data class Plan(val on: Boolean, val from: Int, val to: Int, val days: Set<Int>) {
        /** Minutes since this began, or null when it is not its time. The night of a day runs into the next morning. */
        fun running(now: LocalDateTime): Int? {
            if (!on) return null
            val t = now.hour * 60 + now.minute
            val today = now.dayOfWeek.value
            val yesterday = if (today == 1) 7 else today - 1
            val overnight = to <= from
            return when {
                today in days && t >= from && (overnight || t < to) -> t - from
                overnight && yesterday in days && t < to -> t + 1440 - from
                else -> null
            }
        }

        fun toJson(): JSONObject = JSONObject().put("on", on).put("from", from).put("to", to).put("days", JSONArray(days.sorted()))
    }

    val MODES = listOf(
        Mode("work", "Work", "A calendar and your work apps.", R.drawable.ic_work, Plan(false, 9 * 60, 17 * 60, (1..5).toSet())),
        Mode("night", "Night", "Dark and grey, with only a few apps.", R.drawable.ic_night, Plan(false, 22 * 60 + 30, 6 * 60 + 30, (1..7).toSet())),
    )

    /** Every screen there is, the everyday one first. */
    val IDS = listOf("") + MODES.map { it.id }

    fun mode(id: String) = MODES.firstOrNull { it.id == id }
    fun name(id: String) = mode(id)?.name ?: "Everyday"

    /** Anything missing or impossible in [o] falls back to the mode's own plan. */
    fun plans(o: JSONObject?): Map<String, Plan> = MODES.associate { m ->
        val p = o?.optJSONObject(m.id)
        val days = p?.optJSONArray("days")?.let { a -> (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 }.toSet() }
        m.id to if (p == null) m.plan else Plan(
            p.optBoolean("on"), p.optInt("from", m.plan.from).coerceIn(0, 1439), p.optInt("to", m.plan.to).coerceIn(0, 1439),
            days?.ifEmpty { null } ?: m.plan.days,
        )
    }

    /** The mode whose time it is; where two overlap, the one that began last. */
    fun due(plans: Map<String, Plan>, now: LocalDateTime): String =
        plans.mapNotNull { (id, p) -> p.running(now)?.let { id to it } }.minByOrNull { it.second }?.first ?: ""

    /** When that changes next, or null if it never does. */
    fun next(plans: Map<String, Plan>, now: LocalDateTime): LocalDateTime? {
        val times = plans.values.filter { it.on }.flatMap { listOf(it.from, it.to) }
        val today = now.toLocalDate().atStartOfDay()
        val was = due(plans, now)
        return (0L..7L).flatMap { d -> times.map { today.plusDays(d).plusMinutes(it.toLong()) } }.sorted().firstOrNull { it > now && due(plans, it) != was }
    }

    private val EVENING = listOf(
        "com.sec.android.app.clockpackage", "com.google.android.deskclock", "droom.sleepIfUCan", "com.spotify.music",
        "app.revanced.android.apps.youtube.music", "com.google.android.apps.youtube.music", "com.soundcloud.android",
        "com.amazon.kindle", "com.substack.app", "com.medium.reader",
    )

    /** What a mode looks like until it is changed. [names] maps every installed app to its name, [ranked] is the most used first. */
    fun first(id: String, everyday: Layout, names: Map<String, String>, ranked: List<String>): Layout {
        fun row(apps: List<String>, y: Int) = apps.mapIndexed { i, a -> Item("app", i % 4, y + i / 4, 1, 1, app = a) }
        return when (id) {
            "work" -> {
                val order = (ranked + names.keys).distinct().filter { it in names && it !in everyday.dock }
                val apps = order.filter { Categories.of(it, names.getValue(it), -1) == "Work & study" }.take(8)
                everyday.copy(pages = listOf(Page(4, 6, listOf(Item("calendar", 0, 0, 4, 2)) + row(apps, 2) + Item("controls", 0, 5, 4, 1))))
            }
            // Dark and grey, with little on it to get lost in.
            "night" -> everyday.copy(
                theme = everyday.theme.copy(background = "#F2000000", background2 = "#D90B0B24", text = "#FFFFFF", grayscale = true, tint = null),
                pages = listOf(Page(4, 6, listOf(Item("hero", 0, 0, 4, 2), Item("music", 0, 2, 4, 1)) + row(EVENING.filter { it in names }.take(4), 5))),
            )
            else -> everyday
        }
    }
}
