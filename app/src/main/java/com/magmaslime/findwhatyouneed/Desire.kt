package com.magmaslime.findwhatyouneed

/**
 * What the compass hunts for. Each filter is an OpenStreetMap (Overpass) tag filter.
 * In Japan a konbini sells both, so it counts for everything.
 */
enum class Desire(val label: String, val emoji: String, val filters: List<String>) {
    BOTH(
        "Beer + Ciggies", "🍺🚬",
        listOf("[shop~\"^(convenience|alcohol)\$\"]")
    ),
    BEER(
        "Beer", "🍺",
        listOf(
            "[shop~\"^(convenience|alcohol|beverages|wine|supermarket)\$\"]",
            "[amenity~\"^(pub|bar|biergarten)\$\"]"
        )
    ),
    CIGGIES(
        "Ciggies", "🚬",
        listOf("[shop~\"^(convenience|tobacco|kiosk)\$\"]")
    );

    fun next(): Desire = values()[(ordinal + 1) % values().size]
}
