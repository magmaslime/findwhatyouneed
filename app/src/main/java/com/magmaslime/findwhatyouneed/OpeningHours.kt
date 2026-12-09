package com.magmaslime.findwhatyouneed

import java.util.Calendar

/**
 * Small reader for OpenStreetMap opening_hours, enough for typical shops:
 * "24/7", "Mo-Fr 09:00-20:00; Sa,Su 10:00-18:00", "Su off", "18:00-02:00".
 * Anything fancier (holidays, months, comments) gives UNKNOWN, and unknown shops are kept.
 */
object OpeningHours {

    enum class State { OPEN, CLOSED, UNKNOWN }

    private val dayNames = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")
    private val spanRegex = Regex("""^(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})$""")
    private val ruleRegex = Regex("""^([A-Za-z][A-Za-z,\-\s]*?)\s+(\d.*|off|closed)$""", RegexOption.IGNORE_CASE)

    private class Rule(val days: BooleanArray, val spans: List<IntArray>, val off: Boolean)

    fun state(spec: String?, now: Calendar = Calendar.getInstance()): State {
        val s = spec?.trim().orEmpty()
        if (s.isEmpty()) return State.UNKNOWN
        if (s == "24/7") return State.OPEN
        val rules = parse(s) ?: return State.UNKNOWN
        return if (closingMinute(rules, now) != null) State.OPEN else State.CLOSED
    }

    /**
     * Minutes until the shop closes, when it is open now and the closing time is known.
     * Null for 24/7, unknown hours, or closed.
     */
    fun minutesUntilClose(spec: String?, now: Calendar = Calendar.getInstance()): Int? {
        val s = spec?.trim().orEmpty()
        if (s.isEmpty() || s == "24/7") return null
        val rules = parse(s) ?: return null
        val end = closingMinute(rules, now) ?: return null
        return end - minuteOfDay(now)
    }

    private fun minuteOfDay(now: Calendar) = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

    /**
     * If open now, the minute (counted from today's midnight, may run past 1440) when it
     * closes; null when closed now.
     */
    private fun closingMinute(rules: List<Rule>, now: Calendar): Int? {
        val today = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Monday = 0
        val yesterday = (today + 6) % 7
        val tomorrow = (today + 1) % 7
        val minute = minuteOfDay(now)
        for (span in spansFor(rules, today)) {
            if (minute >= span[0] && minute < span[1]) {
                // "…-24:00" followed by "00:00-…" tomorrow is one long opening
                if (span[1] == 1440) {
                    val next = spansFor(rules, tomorrow).firstOrNull { it[0] == 0 }
                    if (next != null) return 1440 + next[1]
                }
                return span[1]
            }
        }
        // yesterday's late-night opening running past midnight, e.g. 18:00-02:00
        for (span in spansFor(rules, yesterday)) {
            if (span[1] > 1440 && minute + 1440 < span[1]) return span[1] - 1440
        }
        return null
    }

    private fun parse(spec: String): List<Rule>? = try {
        val rules = spec.split(";", "||").map { it.trim() }.filter { it.isNotEmpty() }.map { parseRule(it) }
        if (rules.none { rule -> rule.days.any { it } }) null else rules
    } catch (e: Exception) {
        null
    }

    /** Later rules override earlier ones for the days they name. */
    private fun spansFor(rules: List<Rule>, day: Int): List<IntArray> {
        var spans: List<IntArray> = emptyList()
        for (rule in rules) {
            if (rule.days[day]) spans = if (rule.off) emptyList() else rule.spans
        }
        return spans
    }

    private fun parseRule(text: String): Rule {
        val lower = text.lowercase()
        if (lower == "off" || lower == "closed") return Rule(BooleanArray(7) { true }, emptyList(), true)
        val days: BooleanArray
        val timesText: String
        if (text[0].isDigit()) {
            days = BooleanArray(7) { true }
            timesText = text
        } else {
            val m = ruleRegex.matchEntire(text) ?: throw IllegalArgumentException(text)
            days = parseDays(m.groupValues[1])
            timesText = m.groupValues[2]
        }
        val t = timesText.trim().lowercase()
        if (t == "off" || t == "closed") return Rule(days, emptyList(), true)
        val spans = t.split(",").map { part ->
            val m = spanRegex.matchEntire(part.trim()) ?: throw IllegalArgumentException(part)
            val start = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
            var end = m.groupValues[3].toInt() * 60 + m.groupValues[4].toInt()
            if (end <= start) end += 1440
            intArrayOf(start, end)
        }
        return Rule(days, spans, false)
    }

    /** "Mo-Fr,Su" -> flags for Monday..Sunday. Holiday tokens (PH, SH) are skipped. */
    private fun parseDays(text: String): BooleanArray {
        val days = BooleanArray(7)
        for (raw in text.split(",")) {
            val part = raw.trim()
            if (part.isEmpty() || part == "PH" || part == "SH") continue
            val ends = part.split("-").map { it.trim() }
            if (ends.size > 2) throw IllegalArgumentException(part)
            val a = dayNames.indexOf(ends[0])
            val b = if (ends.size == 2) dayNames.indexOf(ends[1]) else a
            if (a < 0 || b < 0) throw IllegalArgumentException(part)
            var d = a
            while (true) {
                days[d] = true
                if (d == b) break
                d = (d + 1) % 7
            }
        }
        return days
    }
}
