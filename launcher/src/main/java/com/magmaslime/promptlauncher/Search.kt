package com.magmaslime.promptlauncher

import java.math.BigDecimal
import java.math.MathContext
import java.text.Normalizer
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs

/** Finds apps by name, initials, Japanese spelled in Latin letters, purpose, or a name that is slightly wrong. */
object Search {
    /** An app prepared for searching. */
    class Entry(val id: String, label: String) {
        val name = plain(label)
        private val spaced = name.split(BETWEEN).filter { it.isNotEmpty() }

        // CamelCase names, such as AnkiDroid, have words inside.
        val words = spaced + label.split(INSIDE).drop(1).map { plain(it) }.filter { it.isNotEmpty() }
        val initials = spaced.joinToString("") { it.take(1) }
        val sound = romaji(name)
        val parts = id.lowercase().substringBefore('/').split('.', '_').filter { it.length > 2 && it !in COMMON }
    }

    private val BETWEEN = Regex("[^\\p{L}\\p{N}]+")
    private val INSIDE = Regex("(?<=[a-z])(?=[A-Z])|[^\\p{L}\\p{N}]+")

    /** Accents, once they are characters of their own. */
    private val MARKS = Regex("[\\u0300-\\u036F]")
    private val COMMON = setOf("com", "android", "app", "apps", "net", "org", "mobile", "client", "main", "air", "sec")

    /** What people call things that apps don't mention in their names. Matched against ids and names. */
    private val PURPOSES = listOf(
        "train|transit|railway" to "jorudan|transit|norikae|\\.maps", "taxi|cab" to "taxi|sride|uber|\\.go\\.", "map|directions|navigate" to "\\.maps|waze|jorudan",
        "bank|money|balance" to "bank|revolut|paypal|tdb|vandle|wallet", "pay|payment" to "pay|wallet", "stocks|invest" to "ispeed|sec\\.|stock",
        "chat|text|message|sms" to "messag|line\\.android|whatsapp|orca|discord|telegram", "call|dial" to "dialer|tachyon|contacts", "email|inbox" to "\\.gm$|outlook|mail",
        "browser|internet|web" to "browser|chrome|firefox|duckduckgo", "photo|picture|image" to "photos|gallery|camera|picsart|slidebox", "movie|cinema|film|tickets" to "cinema|netflix|video",
        "music|song|listen" to "music|spotify|soundcloud", "video|watch" to "youtube|netflix|aedev\\.flow|tiktok|trill", "alarm|wake" to "clock|sleepifucan", "timer|stopwatch" to "clock",
        "game|play" to "game|chess|clash|roblox|legends|techmino|hitblow|riot|steam", "job|work|shift" to "jobsearch|recruit|taimee|sharefull|baito", "translate|dictionary|kanji" to "translate|yomiwa|dict",
        "flashcards|study|learn" to "anki|duolingo|quizlet", "shopping|buy|store" to "shop|amazon|mercari|temu|zzkko|taobao|vending|gyomuca", "hotel|travel|flight" to "booking|agoda|trip|holafly",
        "print|printer|scan" to "print|mfc|mcopy", "news|read" to "news|nhk|medium|substack", "health|steps|run|workout" to "health|fitness|strava", "files|download" to "files|filemanager|docs$",
        "ai|assistant" to "anthropic|bard|openai|copilot", "karaoke" to "manekineko|karaoke|spnavi", "drinks|vending machine" to "cokeon|jihanpi", "earthquake|disaster" to "nerv|nhk",
        "settings|options" to "\\.settings$", "calculator|sum" to "calculat", "notes|write" to "notes|keep|word", "calendar|events" to "calendar", "password|codes" to "authenticator|otp|pass",
        "flat|apartment|rent" to "rent|suumo", "dating" to "tinder|bumble|pairs",
    ).map { (words, ids) -> words.split('|') to Regex(ids) }

    /** How names and what is typed are compared: without accents, capitals or the width of Japanese letters. */
    fun plain(s: String): String {
        val open = Normalizer.normalize(Normalizer.normalize(s, Normalizer.Form.NFKC), Normalizer.Form.NFD).replace(MARKS, "")
        return buildString {
            // Hiragana and katakana count as the same.
            for (c in Normalizer.normalize(open, Normalizer.Form.NFC).lowercase()) append(if (c in '\u3041'..'\u3096') c + 0x60 else c)
        }.trim()
    }

    private val KANA: Map<Char, String> = (
        "アaイiウuエeオoカkaキkiクkuケkeコkoガgaギgiグguゲgeゴgoサsaシshiスsuセseソsoザzaジjiズzuゼzeゾzoタtaチchiツtsuテteトtoダdaヂjiヅzuデdeドdo" +
            "ナnaニniヌnuネneノnoハhaヒhiフfuヘheホhoバbaビbiブbuベbeボboパpaピpiプpuペpeポpoマmaミmiムmuメmeモmoヤyaユyuヨyoラraリriルruレreロroワwaヲoンnヴvu"
        ).let { t -> Regex("([ァ-ヶ])([a-z]+)").findAll(t).associate { it.groupValues[1][0] to it.groupValues[2] } }

    /** How the kana in [s] sound; everything else stays. [s] must be [plain]. */
    fun romaji(s: String): String {
        val out = StringBuilder()
        var twice = false
        for (c in s) {
            val small = "ャュョァィゥェォ".indexOf(c)
            when {
                small >= 0 && out.isNotEmpty() -> {
                    val before = out.last()
                    if (before in "aiueo") out.setLength(out.length - 1)
                    // キャ is kya, but シャ is sha.
                    val y = small < 3 && !(out.endsWith("sh") || out.endsWith("ch") || out.endsWith("j"))
                    out.append(if (y) "y" else "").append("auoaiueo"[small])
                }
                c == 'ッ' -> twice = true
                c == 'ー' -> Unit
                else -> {
                    val k = KANA[c]
                    if (k == null) out.append(c) else {
                        if (twice) out.append(k[0])
                        out.append(k)
                    }
                    twice = false
                }
            }
        }
        return out.toString()
    }

    /** Single-letter mistakes between [a] and [b]: wrong, missing, extra or swapped letters. Gives up above [most]. */
    fun mistakes(a: String, b: String, most: Int): Int {
        if (abs(a.length - b.length) > most) return most + 1
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    private fun close(e: Entry, q: String): Boolean {
        val most = if (q.length < 4) return false else if (q.length < 7) 1 else 2
        return (e.words + e.name.replace(" ", "") + e.sound).any { w ->
            // The end may not have been typed yet.
            w.length >= q.length - most && (q.length - most..q.length + most).any { n -> n in 1..w.length && w[0] == q[0] && mistakes(w.take(n), q, most) <= most }
        }
    }

    /** Ids, best first. [often] is each app's place among the most used; [picks] is what was opened for earlier searches. */
    fun rank(query: String, all: List<Entry>, often: Map<String, Int>, picks: Map<String, String>): List<String> {
        val q = plain(query)
        if (q.isEmpty()) return emptyList()
        val tight = q.replace(" ", "")
        val chosen = picks.entries.filter { it.key.startsWith(q) || (it.key.length > 1 && q.startsWith(it.key)) }.map { it.value }.toSet()
        val purpose = if (q.length < 2) emptyList() else PURPOSES.filter { (words, _) -> words.any { it == q || (q.length > 2 && it.startsWith(q)) } }.map { it.second }
        fun tier(e: Entry): Int? = when {
            e.name.startsWith(q) || e.name.replace(" ", "").startsWith(tight) -> 1
            e.words.any { it.startsWith(q) } || q.split(' ').let { t -> t.size > 1 && t.all { p -> e.words.any { it.startsWith(p) } } } -> 2
            q.length in 2..5 && e.initials.startsWith(q) -> 3
            q.length > 1 && (e.name.contains(q) || e.sound.startsWith(tight)) -> 4
            q.length > 2 && (e.sound.contains(tight) || e.parts.any { it.startsWith(tight) }) -> 5
            purpose.any { it.containsMatchIn(e.id.lowercase()) || it.containsMatchIn(e.name) } -> 6
            else -> null
        }
        var found = all.mapNotNull { e -> tier(e)?.let { e to it } }
        if (found.none { it.second < 6 }) found = found + all.filter { e -> found.none { it.first === e } && close(e, tight) }.map { it to 7 }
        return found.sortedWith(compareBy({ if (it.first.id in chosen) 0 else it.second }, { often[it.first.id] ?: Int.MAX_VALUE }, { it.first.name })).map { it.first.id }
    }

    // ---- answers

    /** [note] says what [text] is; [text] is what a tap copies. */
    class Answer(val text: String, val note: String)

    fun answer(q: String, now: ZonedDateTime = ZonedDateTime.now()): Answer? =
        Calc.solve(q.trim())?.let { Answer(it, "$q =".trim()) } ?: convert(q) ?: time(q, now)

    /** kind, how many base units one is, and what it turns into when nothing else is asked for. */
    private class Measure(val kind: Char, val size: Double, val sign: String, val into: String)

    private val MEASURES = mapOf(
        "km" to Measure('l', 1000.0, "km", "mi"), "mi" to Measure('l', 1609.344, "mi", "km"), "m" to Measure('l', 1.0, "m", "ft"), "ft" to Measure('l', 0.3048, "ft", "m"),
        "cm" to Measure('l', 0.01, "cm", "in"), "mm" to Measure('l', 0.001, "mm", "in"), "in" to Measure('l', 0.0254, "in", "cm"), "yd" to Measure('l', 0.9144, "yd", "m"),
        "kg" to Measure('m', 1000.0, "kg", "lb"), "lb" to Measure('m', 453.59237, "lb", "kg"), "g" to Measure('m', 1.0, "g", "oz"), "oz" to Measure('m', 28.349523, "oz", "g"),
        "l" to Measure('v', 1.0, "l", "gal"), "ml" to Measure('v', 0.001, "ml", "cup"), "gal" to Measure('v', 3.785412, "gal", "l"), "cup" to Measure('v', 0.236588, "cups", "ml"),
        "kmh" to Measure('s', 1.0, "km/h", "mph"), "mph" to Measure('s', 1.609344, "mph", "kmh"),
        "c" to Measure('t', 0.0, "°C", "f"), "f" to Measure('t', 0.0, "°F", "c"),
    )
    private val ALSO = mapOf(
        "miles" to "mi", "mile" to "mi", "kilometers" to "km", "kilometres" to "km", "meters" to "m", "metres" to "m", "feet" to "ft", "foot" to "ft", "inches" to "in", "inch" to "in", "yards" to "yd",
        "lbs" to "lb", "pounds" to "lb", "pound" to "lb", "kilos" to "kg", "kilo" to "kg", "grams" to "g", "ounces" to "oz", "liters" to "l", "litres" to "l", "gallons" to "gal", "cups" to "cup",
        "km/h" to "kmh", "kph" to "kmh", "°c" to "c", "celsius" to "c", "°f" to "f", "fahrenheit" to "f",
    )
    private val ASK = Regex("(-?[\\d.,]+)\\s*([a-z°/]+)(?:\\s+(?:in|to|into)\\s+([a-z°/]+))?")

    private fun convert(q: String): Answer? {
        val (n, a, b) = ASK.matchEntire(q.trim().lowercase())?.destructured ?: return null
        val v = n.replace(",", "").toDoubleOrNull() ?: return null
        val from = MEASURES[ALSO[a] ?: a] ?: return null
        val to = MEASURES[if (b.isEmpty()) from.into else ALSO[b] ?: b] ?: return null
        if (from.kind != to.kind) return null
        val r = when {
            from.kind != 't' -> v * from.size / to.size
            from === to -> v
            to.sign == "°F" -> v * 9 / 5 + 32
            else -> (v - 32) * 5 / 9
        }
        fun show(d: Double, m: Measure) = BigDecimal(d).round(MathContext(if (abs(d) < 1000) 4 else 7)).stripTrailingZeros().toPlainString() + (if (m.kind == 't') "" else " ") + m.sign
        return Answer(show(r, to), "${show(v, from)} is")
    }

    private val LANDS = mapOf(
        "mongolia" to "Asia/Ulaanbaatar", "japan" to "Asia/Tokyo", "korea" to "Asia/Seoul", "china" to "Asia/Shanghai", "beijing" to "Asia/Shanghai", "osaka" to "Asia/Tokyo", "uk" to "Europe/London", "england" to "Europe/London",
        "france" to "Europe/Paris", "germany" to "Europe/Berlin", "india" to "Asia/Kolkata", "california" to "America/Los_Angeles", "san francisco" to "America/Los_Angeles", "washington" to "America/New_York", "hawaii" to "Pacific/Honolulu",
    )

    private val WHEN = Regex("time (?:in|at) (.{2,})|(.{2,}) time")

    private fun time(q: String, now: ZonedDateTime): Answer? {
        val place = WHEN.matchEntire(q.trim().lowercase())?.groupValues?.drop(1)?.first { it.isNotEmpty() }?.trim() ?: return null
        val zone = LANDS[place] ?: ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc") && !it.startsWith("System") }
            .firstOrNull { it.substringAfterLast('/').replace('_', ' ').equals(place, true) } ?: return null
        val there = now.withZoneSameInstant(ZoneId.of(zone))
        val day = there.toLocalDate().compareTo(now.toLocalDate())
        val clock = there.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()))
        return Answer(clock, "In ${place.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }}" + if (day > 0) ", tomorrow" else if (day < 0) ", yesterday" else "")
    }

    // ---- places in the phone's settings

    class Setting(val name: String, val words: String, val action: String)

    val SETTINGS = listOf(
        Setting("Wi-Fi", "wifi internet network wireless", "android.settings.WIFI_SETTINGS"),
        Setting("Bluetooth", "headphones earbuds pair", "android.settings.BLUETOOTH_SETTINGS"),
        Setting("Mobile network", "data sim roaming 5g lte cellular esim", "android.settings.NETWORK_OPERATOR_SETTINGS"),
        Setting("Data use", "usage mobile limit", "android.settings.DATA_USAGE_SETTINGS"),
        Setting("Aeroplane mode", "airplane flight", "android.settings.AIRPLANE_MODE_SETTINGS"),
        Setting("Display", "brightness dark mode screen refresh rate motion smoothness hz timeout", "android.settings.DISPLAY_SETTINGS"),
        Setting("Sound", "volume ringtone vibrate silent mute", "android.settings.SOUND_SETTINGS"),
        Setting("Do not disturb", "dnd silence quiet", "android.settings.ZEN_MODE_SETTINGS"),
        Setting("Notifications", "alerts", "android.settings.NOTIFICATION_SETTINGS"),
        Setting("Battery", "power usage charge", "android.intent.action.POWER_USAGE_SUMMARY"),
        Setting("Power saving", "battery saver low", "android.settings.BATTERY_SAVER_SETTINGS"),
        Setting("Storage", "space memory full", "android.settings.INTERNAL_STORAGE_SETTINGS"),
        Setting("Apps", "manage uninstall applications", "android.settings.MANAGE_APPLICATIONS_SETTINGS"),
        Setting("Default apps", "browser phone home", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS"),
        Setting("Location", "gps", "android.settings.LOCATION_SOURCE_SETTINGS"),
        Setting("Security", "lock screen fingerprint face pin password biometrics", "android.settings.SECURITY_SETTINGS"),
        Setting("Privacy", "permissions camera microphone", "android.settings.PRIVACY_SETTINGS"),
        Setting("Accounts", "google sync", "android.settings.SYNC_SETTINGS"),
        Setting("Accessibility", "font size magnify", "android.settings.ACCESSIBILITY_SETTINGS"),
        Setting("Language", "locale region", "android.settings.LOCALE_SETTINGS"),
        Setting("Keyboard", "input typing", "android.settings.INPUT_METHOD_SETTINGS"),
        Setting("Date and time", "timezone clock", "android.settings.DATE_SETTINGS"),
        Setting("NFC", "contactless tap pay suica", "android.settings.NFC_SETTINGS"),
        Setting("VPN", "proxy", "android.settings.VPN_SETTINGS"),
        Setting("Cast", "screen mirror tv", "android.settings.CAST_SETTINGS"),
        Setting("Developer options", "debug usb adb", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS"),
        Setting("About phone", "model software imei", "android.settings.DEVICE_INFO_SETTINGS"),
        Setting("Software update", "upgrade system android", "android.settings.SYSTEM_UPDATE_SETTINGS"),
    )

    /** True if every word of [q] begins a word of [name] or [more]. */
    fun fits(q: String, name: String, more: String = ""): Boolean {
        val words = plain("$name $more").split(' ', '-') + plain(name).replace("-", "")
        return plain(q).split(' ', '-').filter { it.isNotEmpty() }.let { t -> t.isNotEmpty() && t.all { p -> words.any { it.startsWith(p) } } }
    }
}
