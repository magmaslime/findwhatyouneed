package com.magmaslime.findwhatyouneed

import android.content.Context
import java.util.zip.GZIPInputStream
import kotlin.math.cos

/**
 * Every konbini, liquor shop, tobacco shop, supermarket and bar in Japan and Mongolia,
 * shipped inside the app (built from OpenStreetMap by tools/make_shops.py). Finding the
 * nearest one needs no internet and takes a few milliseconds.
 */
object OfflineShops {

    /** Index = kind number in the data file. Must match KINDS in tools/make_shops.py. */
    val KIND_NAMES = arrayOf(
        "Konbini", "Liquor shop", "Drinks shop", "Wine shop", "Supermarket",
        "Tobacco shop", "Kiosk", "Pub", "Bar", "Beer garden"
    )

    const val CONVENIENCE = 0
    const val ALCOHOL = 1
    const val BEVERAGES = 2
    const val WINE = 3
    const val SUPERMARKET = 4
    const val TOBACCO = 5
    const val KIOSK = 6
    const val PUB = 7
    const val BAR = 8
    const val BIERGARTEN = 9

    private const val M_PER_MICRODEG = 0.111195 // metres per 1e-6 degree of latitude

    @Volatile
    var ready = false
        private set
    var count = 0
        private set
    var builtAtMs = 0L
        private set

    private var lat = IntArray(0)
    private var lon = IntArray(0)
    private var kind = ByteArray(0)
    private var textAt = IntArray(0)   // where the name starts in [data]; the hours follow it
    private var nameLen = IntArray(0)
    private var hoursLen = IntArray(0)
    private var data = ByteArray(0)

    /** Reads the bundled file. Safe to call more than once; does nothing if the file is missing. */
    @Synchronized
    fun load(context: Context) {
        if (ready) return
        try {
            val bytes = context.assets.open("shops.bin.gz").use { raw ->
                GZIPInputStream(raw, 1 shl 16).use { it.readBytes() }
            }
            if (bytes.size < 20 || String(bytes, 0, 4, Charsets.US_ASCII) != "SHP1") return
            val n = int32(bytes, 4)
            val built = (int32(bytes, 8).toLong() shl 32) or (int32(bytes, 12).toLong() and 0xFFFFFFFFL)
            val la = IntArray(n)
            val lo = IntArray(n)
            val k = ByteArray(n)
            val at = IntArray(n)
            val nl = IntArray(n)
            val hl = IntArray(n)
            var p = 20
            for (i in 0 until n) {
                la[i] = int32(bytes, p)
                lo[i] = int32(bytes, p + 4)
                k[i] = bytes[p + 8]
                nl[i] = uint16(bytes, p + 9)
                hl[i] = uint16(bytes, p + 11)
                at[i] = p + 13
                p += 13 + nl[i] + hl[i]
            }
            if (p != bytes.size) return
            lat = la
            lon = lo
            kind = k
            textAt = at
            nameLen = nl
            hoursLen = hl
            data = bytes
            count = n
            builtAtMs = built * 1000L
            ready = true
        } catch (e: Exception) {
            ready = false
        } catch (e: OutOfMemoryError) {
            ready = false
        }
    }

    /**
     * Nearest shops of the given kinds within [maxMeters], closest first, skipping ones
     * the map says are closed right now. Null when the bundled map isn't available.
     */
    fun nearest(latDeg: Double, lonDeg: Double, kinds: Set<Int>, maxMeters: Double, limit: Int): List<Place>? {
        if (!ready) return null
        var mask = 0
        for (k in kinds) mask = mask or (1 shl k)
        val lat0 = latDeg * 1e6
        val lon0 = lonDeg * 1e6
        val mx = M_PER_MICRODEG * cos(Math.toRadians(latDeg))
        val max2 = maxMeters * maxMeters

        var hits = IntArray(256)
        var dist = DoubleArray(256)
        var found = 0
        for (i in 0 until count) {
            if ((mask and (1 shl kind[i].toInt())) == 0) continue
            val dy = (lat[i] - lat0) * M_PER_MICRODEG
            if (dy * dy > max2) continue
            val dx = (lon[i] - lon0) * mx
            val d2 = dx * dx + dy * dy
            if (d2 > max2) continue
            if (found == hits.size) {
                hits = hits.copyOf(found * 2)
                dist = dist.copyOf(found * 2)
            }
            hits[found] = i
            dist[found] = d2
            found++
        }

        val order = (0 until found).sortedBy { dist[it] }
        val out = ArrayList<Place>(limit)
        for (j in order) {
            val place = placeAt(hits[j])
            if (place.openState() == OpeningHours.State.CLOSED) continue
            out.add(place)
            if (out.size >= limit) break
        }
        return out
    }

    /** True when the bundled map has any shop at all near here, i.e. this area is covered. */
    fun covers(latDeg: Double, lonDeg: Double, radiusMeters: Double): Boolean {
        if (!ready) return false
        val lat0 = latDeg * 1e6
        val lon0 = lonDeg * 1e6
        val mx = M_PER_MICRODEG * cos(Math.toRadians(latDeg))
        val max2 = radiusMeters * radiusMeters
        for (i in 0 until count) {
            val dy = (lat[i] - lat0) * M_PER_MICRODEG
            if (dy * dy > max2) continue
            val dx = (lon[i] - lon0) * mx
            if (dx * dx + dy * dy <= max2) return true
        }
        return false
    }

    private fun placeAt(i: Int): Place {
        val k = kind[i].toInt()
        val kindName = KIND_NAMES.getOrElse(k) { "Mystery shop" }
        val name = String(data, textAt[i], nameLen[i], Charsets.UTF_8).ifBlank { kindName }
        val hours = String(data, textAt[i] + nameLen[i], hoursLen[i], Charsets.UTF_8)
        return Place(name, kindName, lat[i] / 1e6, lon[i] / 1e6, hours)
    }

    private fun int32(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 0xFF) shl 24) or
            ((b[p + 1].toInt() and 0xFF) shl 16) or
            ((b[p + 2].toInt() and 0xFF) shl 8) or
            (b[p + 3].toInt() and 0xFF)

    private fun uint16(b: ByteArray, p: Int): Int =
        ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
}
