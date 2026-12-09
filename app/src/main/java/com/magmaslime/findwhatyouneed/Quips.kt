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

    fun nothing() = "Nothing open within 30 km. The compass suggests: water."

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

    // ---------------------------------------------------------------- sound modes

    fun soundAll() = "Sound effects and the pirate voice. Turn up the media volume."

    fun soundSfx() = "Sound effects only. The pirate keeps his mouth shut."

    fun soundMuted() = "Muted. Stealth mode for sneaking out."

    fun noVoice() = "No English text-to-speech voice on this phone, so the pirate can't talk. " +
        "Add one in Settings › Text-to-speech."

    // ---------------------------------------------------------------- home

    fun homeMode(hasHome: Boolean) =
        if (hasHome) "The needle points to your ship. Steady as she goes."
        else "No ship yet. Tap SET YOUR HOME (at home, or type the address)."

    fun homeSet(label: String) = "Ship moored at: $label"

    fun homeForgotten() = "Ship forgotten. A free pirate once more."

    fun homeArrived() = any("Welcome aboard, captain. Drink some water.", "Home sweet ship. Water, then bed.")

    fun homeNotFound() = "Couldn't find that. Try a fuller address, or coordinates like 40.51, 141.43."

    fun homeLooking() = "Looking that up…"

    fun needFix() = "Still getting a GPS fix. Try again in a few seconds."

    // ---------------------------------------------------------------- spin the bottle

    fun bottleIntro() = "Phone flat in the middle of the table. Tap SPIN or shake it."

    fun bottleSpinning() = any("Round and round she goes…", "Who's buying? Fate decides…", "No touching the table!")

    fun bottleStopped() = any(
        "The bottle has spoken. Red end pays!",
        "Red end buys the next round. No appeals.",
        "Destiny has chosen. Wallet out!"
    )

    // ---------------------------------------------------------------- last call

    fun lastCall(name: String, mins: Int) = "LAST CALL! $name closes in $mins min. RUN!"

    fun justClosed(name: String) = "$name just closed. Pointing to the next one."

    // ---------------------------------------------------------------- spoken by the pirate

    fun sayTarget(kind: String, dist: String, dir: String) = any(
        "Arr! A $kind, $dist $dir.",
        "Treasure spotted! $dist $dir, matey.",
        "Ahoy! $kind ahead. $dist $dir."
    ).replace(" .", ".")

    fun sayHome(dist: String, dir: String) = "The ship be $dist $dir. Steady now, captain.".replace(" .", ".")

    fun sayArrived() = any("Shiver me timbers, ye found the treasure!", "Treasure found! Now go get yer grog.")

    fun sayHomeArrived() = "Welcome aboard, captain. Drink some water, ye scallywag."

    fun sayLastCall(mins: Int) = "Last call! It closes in $mins minutes. Run, ye scallywag!"

    fun sayNothing() = "Nothing within thirty kilometres. Ye be stranded, matey."

    fun sayShaken() = any("Oi! Stop shakin' me!", "Avast! Hands off the compass!", "Arr, ye'll make me seasick!")

    fun sayBottle() = any("The bottle has spoken! That scallywag pays!", "Arr, there be yer sucker. Pay up, matey!")

    fun sayNoFix() = "Patience. The compass be thinkin'."

    fun sayNoHome() = "Ye have no ship, matey. Set yer home first."
}
