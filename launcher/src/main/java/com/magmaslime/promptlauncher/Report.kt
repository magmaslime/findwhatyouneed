package com.magmaslime.promptlauncher

import android.content.Intent
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * What came of asking for chats, for whoever has to find out why one stayed shut. It goes nowhere unless someone copies it, and
 * doesn't tell who or what it is about: names and texts are left out, and every number stands as a letter and its length, which only shows where it comes up again.
 */
class Report(private val home: HomeActivity) {
    /** Someone asked for a chat, at this time by the clock on the wall and by one that only ever runs. */
    private class Ask(val who: String) {
        val at = System.currentTimeMillis()
        val zero = SystemClock.uptimeMillis()
        val time = LocalTime.now().truncatedTo(ChronoUnit.SECONDS)
        val lines = ArrayList<String>()
    }

    private val asks = ArrayDeque<Ask>()
    private val names = HashSet<String>()
    private val numbers = HashMap<String, String>()

    fun ask(q: Quick) {
        names += q.name
        asks += Ask(words(q.id))
        if (asks.size > 6) asks.removeFirst()
    }

    fun add(what: String) {
        asks.lastOrNull()?.run { lines += "+${SystemClock.uptimeMillis() - zero} $what" }
    }

    fun words(s: String): String {
        val anyone = names.sortedByDescending { it.length }.fold(s) { all, name -> Regex("(?<!\\p{L})${Regex.escape(name)}(?!\\p{L})").replace(all, "NAME") }
        return Regex("[\\p{L}\\d]*\\d[\\p{L}\\d]*").replace(anyone) { part ->
            if (part.value.length < 5) part.value
            else numbers.getOrPut(part.value) { "${'A' + numbers.size % 26}${part.value.length}" + if (part.value.all { it.isDigit() }) "" else "x" }
        }
    }

    fun words(i: Intent) = listOfNotNull(
        i.action?.let(::words), i.data?.let { code(it.toString()) ?: "${it.scheme}:…" }, i.component?.className, "0x" + Integer.toHexString(i.flags),
        i.extras?.let { all -> words(try { all.keySet() } catch (_: Exception) { emptySet() }) { @Suppress("DEPRECATION") all.get(it) } },
    ).joinToString(" ")

    /** Null for what someone could have written. What comes after an address can be just that, so there only its kind is told. */
    private fun code(s: String): String? {
        val u = Uri.parse(s)
        val asked = if (u.isHierarchical && u.query != null) u.queryParameterNames.joinToString("&", "?") else ""
        return words(Uri.decode(s.substringBefore('?'))).takeIf { Regex("[A-Za-z0-9_.:/=@-]*[0-9_:/][A-Za-z0-9_.:/=@-]*").matches(it) }?.plus(asked)
    }

    private fun words(keys: Set<String>, value: (String) -> Any?) = keys.joinToString(" ", "{", "}") { key ->
        val v = try { value(key) } catch (_: Exception) { null }
        words(key) + "=" + when (v) {
            is Number, is Boolean -> words(v.toString())
            is String -> code(v) ?: "text"
            else -> v?.javaClass?.simpleName
        }
    }

    private fun words(s: ShortcutInfo) = listOfNotNull(
        words(s.id), "dynamic".takeIf { s.isDynamic }, "pinned".takeIf { s.isPinned }, "cached".takeIf { Build.VERSION.SDK_INT >= 30 && s.isCached },
        "made ${(System.currentTimeMillis() - s.lastChangedTimestamp) / 60_000} min ago", s.activity?.className, s.categories?.joinToString(),
        s.extras?.let { all -> words(all.keySet()) { @Suppress("DEPRECATION") all.get(it) } },
    ).joinToString(" ")

    /** All there is to know about the chats of [app], and who takes [links] to them. */
    fun text(app: App, links: List<Intent>): String {
        val pkg = app.component.packageName
        val chats = home.apps.offers(app)
        names += chats.map { it.shortLabel.toString() }
        fun version(of: String) = try { home.packageManager.getPackageInfo(of, 0).versionName } catch (_: Exception) { "?" }
        return (listOf("$pkg ${version(pkg)}, launcher ${version(home.packageName)}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}") + chats.map(::words) +
            links.map { "${code(it.dataString!!)} is for ${home.packageManager.resolveActivity(it, 0)?.activityInfo?.name}" } +
            asks.flatMap { listOf("${it.time} ${it.who}") + it.lines + home.usage.screens(it.at, it.at + 10_000) }).joinToString("\n")
    }
}
