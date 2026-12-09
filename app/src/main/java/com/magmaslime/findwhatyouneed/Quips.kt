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

    fun fromMemory() = "Pointing at the spots it remembers while it checks for fresh ones…"

    fun locating() = "Getting a fix on your position…"

    fun soundOn() = "Sound on. Turn up the media volume, captain."

    fun soundOff() = "Sound off. Stealth mode for sneaking out."

    fun fromSavedSpot() = "Starting from where you were last. GPS is catching up…"

    fun arrived(d: Desire) = when (d) {
        Desire.BEER -> any("TREASURE FOUND. Go get that cold one.", "You made it. Kanpai!")
        Desire.CIGGIES -> any("TREASURE FOUND. Smoke 'em if you got 'em. Now you can.", "You made it. Don't forget a lighter.")
        Desire.BOTH -> any("TREASURE FOUND. All your vices, one door.", "You made it, captain. Both await inside.")
    }

    fun drunkOn() = "Drunk mode on. The needle drinks as the night goes on."

    fun drunkOff() = "Drunk mode off. The needle sobers up instantly. Unlike you."
}
