package com.magmaslime.promptlauncher

import android.content.pm.ApplicationInfo

/** Sorts apps by what they are for, like an App Library. */
object Categories {
    // Many apps don't say what they are, so words in their id or name help. The first match wins.
    private val WORDS = listOf(
        "Games" to "game|chess|clash|roblox|legends|supercell|techmino|hitblow|steam|riot|busflow|candy|solomatch",
        "Money" to "bank|pay|wallet|revolut|sec\\.ispeed|otp\\b|vandle|money|finance|tdb",
        "Social" to "instagram|facebook|messeng|whatsapp|line\\.android|discord|twitter|reddit|telegram|snapchat|linkedin|barcelona|trill|pinterest|tachyon|contacts|dialer|messaging|setlog",
        "Music & video" to "music|spotify|soundcloud|youtube|video(?!meet)|netflix|\\.fm |cinema|voicenote|pianomarvel|aedev\\.flow|karaoke|manekineko",
        "Photos" to "camera|photo(?!math)|gallery|picsart|sketchbook|galaxyraw|slidebox|lvoverseas|gopro|scanner",
        "Travel" to "maps|transit|jorudan|taxi|\\.ride|sride|ubbus|booking|agoda|trip|holafly|disney|translate|yomiwa|emongolia",
        "Health" to "health|fitness|strava|sleep",
        "Shopping" to "shop|amazon|\\.temu|einnovation|zzkko|taobao|mercari|vending|samsungapps|coke|jmty|gyomuca|raraapp|jihanpi|tsite|cpone|bushikaku",
        "Work & study" to "office|docs|teams|zoom|calendar|notes|reminder|anki|duolingo|calculat|photomath|\\.gm |outlook|adobe|jobsearch|recruit|taimee|sharefull|gakusei|print|mfc|mcopy|chromeremote|substack|medium|claude|anthropic|bard|openai|news|nhk|nerv",
        "Tools" to "settings|files|fileexplorer|swiftkey|nfcreader|clock|launcher|browser|chrome|duckduckgo|samsung|google|authenticator|duo|revanced|android\\.|smartthings",
    ).map { (name, words) -> name to Regex(words) }

    fun of(id: String, name: String, declared: Int): String {
        val text = "$id $name".lowercase()
        if (declared == ApplicationInfo.CATEGORY_GAME) return "Games"
        WORDS.dropLast(1).firstOrNull { it.second.containsMatchIn(text) }?.let { return it.first }
        return when (declared) {
            ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_VIDEO -> "Music & video"
            ApplicationInfo.CATEGORY_IMAGE -> "Photos"
            ApplicationInfo.CATEGORY_SOCIAL -> "Social"
            ApplicationInfo.CATEGORY_NEWS, ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Work & study"
            ApplicationInfo.CATEGORY_MAPS -> "Travel"
            else -> WORDS.last().let { if (it.second.containsMatchIn(text)) it.first else "Other" }
        }
    }

    val ORDER = WORDS.map { it.first } + "Other"
}
