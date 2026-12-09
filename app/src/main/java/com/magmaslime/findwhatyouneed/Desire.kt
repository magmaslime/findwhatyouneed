package com.magmaslime.findwhatyouneed

import com.magmaslime.findwhatyouneed.OfflineShops.ALCOHOL
import com.magmaslime.findwhatyouneed.OfflineShops.BAR
import com.magmaslime.findwhatyouneed.OfflineShops.BEVERAGES
import com.magmaslime.findwhatyouneed.OfflineShops.BIERGARTEN
import com.magmaslime.findwhatyouneed.OfflineShops.CONVENIENCE
import com.magmaslime.findwhatyouneed.OfflineShops.KIOSK
import com.magmaslime.findwhatyouneed.OfflineShops.PUB
import com.magmaslime.findwhatyouneed.OfflineShops.SUPERMARKET
import com.magmaslime.findwhatyouneed.OfflineShops.TOBACCO
import com.magmaslime.findwhatyouneed.OfflineShops.WINE

/**
 * What the compass hunts for: shop kinds in the bundled map, plus the matching
 * OpenStreetMap (Overpass) tag filters for the online fallback.
 * In Japan a konbini sells both, so it counts for everything.
 */
enum class Desire(val label: String, val emoji: String, val kinds: Set<Int>, val filters: List<String>) {
    BOTH(
        "Beer + Ciggies", "🍺🚬",
        setOf(CONVENIENCE, ALCOHOL),
        listOf("[shop~\"^(convenience|alcohol)\$\"]")
    ),
    BEER(
        "Beer", "🍺",
        setOf(CONVENIENCE, ALCOHOL, BEVERAGES, WINE, SUPERMARKET, PUB, BAR, BIERGARTEN),
        listOf(
            "[shop~\"^(convenience|alcohol|beverages|wine|supermarket)\$\"]",
            "[amenity~\"^(pub|bar|biergarten)\$\"]"
        )
    ),
    CIGGIES(
        "Ciggies", "🚬",
        setOf(CONVENIENCE, TOBACCO, KIOSK),
        listOf("[shop~\"^(convenience|tobacco|kiosk)\$\"]")
    );

    fun next(): Desire = values()[(ordinal + 1) % values().size]
}
