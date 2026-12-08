package com.magmaslime.findwhatyouneed

import kotlin.random.Random

object Quips {
    private fun any(vararg lines: String): String = lines[Random.nextInt(lines.size)]

    fun searching() = any(
        "Consulting your heart's deepest desire…",
        "Sniffing the wind for hops and smoke…",
        "The needle is thinking. Unlike you, later tonight."
    )

    fun found(d: Desire) = when (d) {
        Desire.BEER -> any(
            "The needle never lies. Your liver might.",
            "Thirst detected. Course plotted.",
            "Follow the red. Cold ones await."
        )
        Desire.CIGGIES -> any(
            "Smoke on the horizon, captain.",
            "Your lungs filed a complaint. Overruled.",
            "The needle points. Your doctor sighs."
        )
        Desire.BOTH -> any(
            "What you want most: both. Naturally.",
            "One stop for all your vices.",
            "A true pirate never chooses."
        )
    }

    fun nothing() = "Nothing within 15 km. The compass suggests: water."

    fun shaken() = any(
        "Don't shake the compass. It knows what it's doing.",
        "Oi. Hands off the needle.",
        "Spinning it won't make the shop closer."
    )

    fun revealed() = any(
        "Tap the name again to set sail (opens Maps).",
        "There it is. Tap again for directions."
    )

    fun patience() = "Patience. The compass is still deciding."

    fun next(n: Int) = if (n == 1) "Back to the closest one." else "Not that one? Option #$n it is."
}
