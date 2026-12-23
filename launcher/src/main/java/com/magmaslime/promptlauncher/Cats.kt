package com.magmaslime.promptlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Brings a picture with a plain background to life. Everything big on it is taken for a cat and cut out; everything
 * small, such as lettering, stays a word beside it. Tails are the long thin parts, eyes the pair of bright spots.
 * Nothing here knows about Android's wallpapers: [Live] feeds it time and touches and draws the result.
 */
class Cats(picture: Bitmap, private val back: Int, private val random: Random = Random.Default) {
    val width = picture.width
    val height = picture.height

    /** One cell of the coarse map is this many pixels wide. */
    private val cell = max(2, Math.round(width / 270f))
    private val gw = ceil(width / cell.toFloat()).toInt()
    private val gh = ceil(height / cell.toFloat()).toInt()

    /** The picture without the parts that move. */
    private val still: Bitmap = picture.copy(Bitmap.Config.ARGB_8888, true)
    private val words = ArrayList<Word>()
    val cats: List<Cat>
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private fun apart(c: Int) = abs(Color.red(c) - Color.red(back)) + abs(Color.green(c) - Color.green(back)) + abs(Color.blue(c) - Color.blue(back))

    /** A value on a spring. */
    private class Pull(private val response: Float, private val damping: Float) {
        var at = 0f
        var speed = 0f
        var to = 0f
        val resting get() = abs(at - to) < 0.002f && abs(speed) < 0.01f
        fun step(dt: Float) {
            val o = (2 * PI / response).toFloat()
            val n = max(1, (dt * 480).toInt())
            repeat(n) {
                speed += (-o * o * (at - to) - 2 * damping * o * speed) * dt / n
                at += speed * dt / n
            }
            if (resting) { at = to; speed = 0f }
        }
    }

    /** A cut-out piece and where it belongs. */
    internal class Piece(val image: Bitmap, val left: Int, val top: Int)

    inner class Word internal constructor(private val piece: Piece) {
        val x = piece.left + piece.image.width / 2f
        val y = piece.top + piece.image.height / 2f
        private val swell = Pull(0.45f, 0.35f)
        internal val moving get() = !swell.resting
        internal fun bounce() { swell.speed = 5f }
        internal fun step(dt: Float) = swell.step(dt)
        internal fun draw(c: Canvas) {
            c.save()
            c.scale(1 + swell.at, 1 + swell.at, x, y)
            c.rotate(swell.at * 14, x, y)
            c.drawBitmap(piece.image, piece.left.toFloat(), piece.top.toFloat(), paint)
            c.restore()
        }
    }

    /** [lid] is a patch of fur, one and a half eyes wide, with soft edges. [turn] is how far the face is from upright, in degrees. */
    class Eye(val x: Float, val y: Float, val r: Float, val lid: Bitmap, val turn: Float)

    inner class Cat internal constructor(private val piece: Piece, private val inside: BooleanArray, private val gx: Int, private val gy: Int, private val iw: Int, tail: FloatArray?, private val swing: Pair<Float, Float>, val eyes: List<Eye>) {
        val hasTail = tail != null
        private val w = piece.image.width.toFloat()
        private val h = piece.image.height.toFloat()
        private val foot = piece.top + h
        val middle = piece.left + w / 2
        val top get() = piece.top.toFloat()
        internal var word: Word? = null

        private val cols = max(1, ceil(w / (cell * 3)).toInt())
        private val rows = max(1, ceil(h / (cell * 3)).toInt())
        private val verts = FloatArray((cols + 1) * (rows + 1) * 2)

        /** How far along the tail each point of the net is: 0 on the body, 1 at the tip. */
        private val along = FloatArray((cols + 1) * (rows + 1)).also { a ->
            if (tail != null) for (r in 0..rows) for (c in 0..cols) {
                val x = (c * w / cols / cell).toInt().coerceIn(0, iw - 1)
                val y = (r * h / rows / cell).toInt().coerceIn(0, tail.size / iw - 1)
                a[r * (cols + 1) + c] = tail[y * iw + x]
            }
        }

        private val lean = Pull(0.7f, 0.75f)
        private val look = Pull(0.35f, 1f)
        private val hop = Pull(0.38f, 0.32f)
        private var swish = 99f
        private var strong = 1f
        private var blink = 99f
        private var again = false
        private var calmIn = 0f
        internal var asleep = false
            set(v) { if (v != field) { field = v; changed = true } }
        private var changed = false
        internal var next = 0f

        internal val moving get() = changed || !lean.resting || !look.resting || !hop.resting || swish < SWISH || blink < BLINK || calmIn > 0

        internal fun holds(x: Float, y: Float): Boolean {
            val cx = (x / cell).toInt() - gx
            val cy = (y / cell).toInt() - gy
            // A finger is thicker than a tail.
            for (dy in -4..4 step 2) for (dx in -4..4 step 2) if (cx + dx in 0 until iw && cy + dy in 0 until inside.size / iw && inside[(cy + dy) * iw + cx + dx]) return true
            return false
        }

        /** How far a point is from the cat's outline box. */
        internal fun away(x: Float, y: Float) = hypot(max(0f, max(piece.left - x, x - piece.left - w)), max(0f, max(piece.top - y, y - foot)))

        internal fun swish(strength: Float = 1f) { if (hasTail && swish >= SWISH) { swish = 0f; strong = strength } }
        internal fun blink(twice: Boolean = false) { if (eyes.isNotEmpty() && blink >= BLINK) { blink = 0f; again = twice } }

        /** Turns towards a place, -1 to 1, for [time] seconds. */
        internal fun attend(side: Float, time: Float) {
            lean.to = side
            look.to = side
            calmIn = time
        }

        internal fun jump() {
            hop.speed = 9f
            blink(twice = true)
            swish(1.3f)
            word?.bounce()
        }

        internal fun step(dt: Float) {
            changed = false
            if (calmIn > 0) {
                calmIn -= dt
                if (calmIn <= 0) { lean.to = 0f; look.to = 0f }
            }
            lean.step(dt)
            look.step(dt)
            hop.step(dt)
            swish += dt
            blink += dt
            if (blink >= BLINK && again) { again = false; blink = 0f }
        }

        private val out = FloatArray(2)

        /** Where a point of the picture is now. [t] says how far along the tail it is. */
        private fun bend(x: Float, y: Float, t: Float) {
            // The higher up, the more it leans; the feet stay where they are.
            val up = ((foot - y) / h).coerceIn(0f, 1f)
            var nx = x + lean.at * up * up * w * 0.05f
            var ny = y - hop.at * h * 0.04f - (hop.speed * 0.002f).coerceIn(-0.02f, 0.02f) * up * h
            if (t > 0 && swish < SWISH) {
                val calm = sin(PI.toFloat() * swish / SWISH)
                val d = strong * calm * t * sin(swish * 5.2f - t * 1.9f) * min(w, h) * 0.085f
                nx += swing.first * d
                ny += swing.second * d
            }
            out[0] = nx
            out[1] = ny
        }

        internal fun draw(c: Canvas) {
            var i = 0
            for (r in 0..rows) for (col in 0..cols) {
                bend(piece.left + col * w / cols, piece.top + r * h / rows, along[r * (cols + 1) + col])
                verts[i++] = out[0]
                verts[i++] = out[1]
            }
            c.drawBitmapMesh(piece.image, cols, rows, verts, 0, null, 0, paint)
            val shut = if (asleep) 1f else if (blink < BLINK) sin(PI.toFloat() * blink / BLINK).let { min(1f, it * 1.35f) } else 0f
            for (e in eyes) {
                bend(e.x, e.y, 0f)
                val x = out[0]
                val y = out[1]
                val wide = e.r * LID
                if (abs(look.at) > 0.02f && shut < 1f) {
                    // The eye itself slides a little under its lids.
                    c.drawBitmap(e.lid, null, to.apply { set(x - wide, y - wide, x + wide, y + wide) }, paint)
                    c.save()
                    oval.rewind()
                    oval.addCircle(x, y, e.r * 1.12f, Path.Direction.CW)
                    c.clipPath(oval)
                    val d = look.at * e.r * 0.3f
                    c.translate(x + d - e.x, y - e.y)
                    c.drawBitmap(piece.image, piece.left.toFloat(), piece.top.toFloat(), paint)
                    c.restore()
                }
                if (shut > 0) {
                    c.save()
                    c.rotate(e.turn, x, y)
                    c.clipRect(x - wide, y - wide, x + wide, y - wide + 2 * wide * shut)
                    c.drawBitmap(e.lid, null, to.apply { set(x - wide, y - wide, x + wide, y + wide) }, paint)
                    c.restore()
                    // The line where the lids meet.
                    if (shut > 0.6f) {
                        line.strokeWidth = e.r * 0.16f
                        line.alpha = (150 * (shut - 0.6f) / 0.4f).toInt()
                        oval.rewind()
                        oval.moveTo(x - e.r * 0.85f, y + e.r * 0.05f)
                        oval.quadTo(x, y + e.r * 0.85f, x + e.r * 0.85f, y + e.r * 0.05f)
                        c.save()
                        c.rotate(e.turn, x, y)
                        c.drawPath(oval, line)
                        c.restore()
                    }
                }
            }
        }
    }

    private val oval = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; color = 0xFF6E6A66.toInt() }
    private val to = RectF()

    init {
        val small = Bitmap.createScaledBitmap(picture, gw, gh, true)
        val px = IntArray(gw * gh).also { small.getPixels(it, 0, gw, 0, 0, gw, gh) }
        val dark = BooleanArray(px.size) { apart(px[it]) > 90 }
        val mark = IntArray(px.size) { -1 }
        val parts = ArrayList<IntArray>()
        for (s in dark.indices) if (dark[s] && mark[s] < 0) parts += flood(s, gw, gh) { dark[it] && mark[it] < 0 }.also { p -> p.forEach { mark[it] = parts.size } }

        val big = parts.withIndex().filter { it.value.size > gw * gh * 0.004f }.sortedByDescending { it.value.size }.take(8)
        val tiny = parts.withIndex().filter { p -> big.none { it.index == p.index } && p.value.size > 2 && bounds(p.value).let { max(it[2] - it[0], it[3] - it[1]) } < gw * 0.12f }
        val pieces = big.map { (n, part) -> n to part }
        // Letters that nearly touch make a word.
        val groups = ArrayList<Pair<IntArray, MutableList<Int>>>()
        for ((n, part) in tiny) {
            val b = bounds(part)
            val gap = max(4, max(b[3] - b[1], b[2] - b[0]))
            val near = groups.filter { (g, _) -> b[0] - gap < g[2] && b[2] + gap > g[0] && b[1] - gap < g[3] && b[3] + gap > g[1] }
            val all = near.flatMap { it.second }.toMutableList().also { it += n }
            val box = near.fold(b) { a, (g, _) -> intArrayOf(min(a[0], g[0]), min(a[1], g[1]), max(a[2], g[2]), max(a[3], g[3])) }
            groups.removeAll(near.toSet())
            groups += box to all
        }
        for ((_, all) in groups) if (all.size >= 3) words += Word(cut(picture, all.toSet(), mark, all.flatMap { parts[it].asIterable() }.toIntArray()).first)
        cats = pieces.map { (n, part) -> cat(picture, n, part, mark) }
        // The closest word and cat go together first.
        words.flatMap { w -> cats.map { Triple(it.away(w.x, w.y), it, w) } }.sortedBy { it.first }.forEach { (_, c, w) ->
            if (c.word == null && cats.none { it.word === w }) c.word = w
        }
        rest()
    }

    private fun bounds(p: IntArray): IntArray {
        val b = intArrayOf(gw, gh, 0, 0)
        for (i in p) { b[0] = min(b[0], i % gw); b[1] = min(b[1], i / gw); b[2] = max(b[2], i % gw + 1); b[3] = max(b[3], i / gw + 1) }
        return b
    }

    /** Every cell that can be reached from [start] over cells that pass [test]; asks [test] once a cell. */
    private fun flood(start: Int, w: Int, h: Int, test: (Int) -> Boolean): IntArray {
        val seen = HashSet<Int>()
        val list = ArrayList<Int>()
        seen += start
        list += start
        var i = 0
        while (i < list.size) {
            val at = list[i++]
            for (dy in -1..1) for (dx in -1..1) {
                val x = at % w + dx
                val y = at / w + dy
                if (x < 0 || y < 0 || x >= w || y >= h) continue
                val n = y * w + x
                if (n !in seen && test(n)) { seen += n; list += n }
            }
        }
        return list.toIntArray()
    }

    /** Lifts [part] out of the picture with soft edges, leaving plain background behind. Also gives its filled map. */
    private fun cut(picture: Bitmap, own: Set<Int>, mark: IntArray, part: IntArray): Pair<Piece, Grid> {
        val b = bounds(part)
        val x0 = max(0, b[0] - 2)
        val y0 = max(0, b[1] - 2)
        val iw = min(gw, b[2] + 2) - x0
        val ih = min(gh, b[3] + 2) - y0
        val solid = BooleanArray(iw * ih) { mark[(y0 + it / iw) * gw + x0 + it % iw] in own }
        // Whatever the outside can't reach is inside, eyes and white patches included.
        val outer = BooleanArray(iw * ih)
        for (s in solid.indices) {
            val rim = s % iw == 0 || s / iw == 0 || s % iw == iw - 1 || s / iw == ih - 1
            if (rim && !solid[s] && !outer[s]) flood(s, iw, ih) { !solid[it] && !outer[it] }.forEach { outer[it] = true }
        }
        val filled = BooleanArray(iw * ih) { !outer[it] }
        fun near(i: Int, want: Boolean): Boolean {
            for (dy in -1..1) for (dx in -1..1) {
                val x = i % iw + dx
                val y = i / iw + dy
                if (x in 0 until iw && y in 0 until ih && filled[y * iw + x] == want) return true
            }
            return false
        }
        val touches = BooleanArray(iw * ih) { near(it, true) }
        val deep = BooleanArray(iw * ih) { filled[it] && !near(it, false) }
        val left = x0 * cell
        val top = y0 * cell
        val w = min(width, (x0 + iw) * cell) - left
        val h = min(height, (y0 + ih) * cell) - top
        val px = IntArray(w * h).also { picture.getPixels(it, 0, w, left, top, w, h) }
        val behind = IntArray(w * h).also { still.getPixels(it, 0, w, left, top, w, h) }
        val full = part.map { apart(picture.getPixel(min(width - 1, it % gw * cell + cell / 2), min(height - 1, it / gw * cell + cell / 2))) }.sorted().let { it[it.size / 2] } * 0.75f
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val g = y / cell * iw + x / cell
            val other = mark[(y0 + y / cell) * gw + x0 + x / cell].let { it >= 0 && it !in own }
            if (!touches[g] || (other && !filled[g])) { px[i] = 0; continue }
            behind[i] = back
            if (deep[g]) continue
            // Edges are a mix of cat and background; this undoes the mixing.
            val c = px[i]
            val a = min(1f, apart(c) / full)
            if (a < 0.03f) { px[i] = 0; continue }
            fun part(v: Int, bg: Int) = ((v - (1 - a) * bg) / a).toInt().coerceIn(0, 255)
            px[i] = Color.argb((a * 255).toInt(), part(Color.red(c), Color.red(back)), part(Color.green(c), Color.green(back)), part(Color.blue(c), Color.blue(back)))
        }
        still.setPixels(behind, 0, w, left, top, w, h)
        val image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.setPixels(px, 0, w, 0, 0, w, h) }
        return Piece(image, left, top) to Grid(x0, y0, iw, ih, filled)
    }

    private class Grid(val x: Int, val y: Int, val w: Int, val h: Int, val filled: BooleanArray)

    private fun cat(picture: Bitmap, n: Int, part: IntArray, mark: IntArray): Cat {
        val (piece, g) = cut(picture, setOf(n), mark, part)
        val (tail, swing) = tail(g) ?: (null to (0f to 0f))
        return Cat(piece, g.filled, g.x, g.y, g.w, tail, swing, eyes(piece, g, tail))
    }

    /** Distance from each cell to the nearest one where [zero] is true. */
    private fun distance(w: Int, h: Int, zero: (Int) -> Boolean): FloatArray {
        val d = FloatArray(w * h) { if (zero(it)) 0f else 1e6f }
        fun take(i: Int, x: Int, y: Int, far: Float) { if (x in 0 until w && y in 0 until h) d[i] = min(d[i], d[y * w + x] + far) }
        for (i in d.indices) { val x = i % w; val y = i / w; take(i, x - 1, y, 1f); take(i, x, y - 1, 1f); take(i, x - 1, y - 1, 1.414f); take(i, x + 1, y - 1, 1.414f) }
        for (i in d.indices.reversed()) { val x = i % w; val y = i / w; take(i, x + 1, y, 1f); take(i, x, y + 1, 1f); take(i, x + 1, y + 1, 1.414f); take(i, x - 1, y + 1, 1.414f) }
        return d
    }

    /** The longest thin part: how far along it each cell is, and which way it swings. */
    private fun tail(g: Grid): Pair<FloatArray, Pair<Float, Float>>? {
        val thick = distance(g.w, g.h) { !g.filled[it] }
        val most = thick.max()
        val r = most * 0.42f
        val body = distance(g.w, g.h) { thick[it] > r }
        val thin = BooleanArray(g.w * g.h) { g.filled[it] && body[it] > r + 1.5f }
        val done = BooleanArray(thin.size)
        var best: IntArray? = null
        var bestFar: FloatArray? = null
        var length = 0f
        for (s in thin.indices) if (thin[s] && !done[s]) {
            val p = flood(s, g.w, g.h) { thin[it] && !done[it] }
            p.forEach { done[it] = true }
            if (p.size < 12) continue
            // Walks from where it leaves the body to its far end.
            val far = FloatArray(thin.size) { 1e6f }
            val set = p.toHashSet()
            val queue = ArrayDeque<Int>()
            val root = p.minOf { body[it] }
            p.filter { body[it] < root + 1.5f }.forEach { far[it] = 0f; queue += it }
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                for (dy in -1..1) for (dx in -1..1) {
                    val i = at + dy * g.w + dx
                    val f = far[at] + if (dx != 0 && dy != 0) 1.414f else 1f
                    if (i in set && f < far[i] - 0.01f) { far[i] = f; queue += i }
                }
            }
            val l = p.maxOf { far[it] }
            if (l > length) { length = l; best = p; bestFar = far }
        }
        val p = best ?: return null
        val far = bestFar!!
        if (length < most * 1.1f) return null
        val end = p.maxBy { far[it] }
        val start = p.minBy { far[it] }
        val dx = (end % g.w - start % g.w).toFloat()
        val dy = (end / g.w - start / g.w).toFloat()
        val l = hypot(dx, dy).coerceAtLeast(1f)
        val t = FloatArray(thin.size)
        for (i in p) (far[i] / length).let { t[i] = it * it * (3 - 2 * it) }
        // The soft edge just outside moves with the tail.
        repeat(4) {
            val old = t.copyOf()
            for (i in t.indices) if (!g.filled[i] && old[i] == 0f) {
                var m = 0f
                for (oy in -1..1) for (ox in -1..1) { val x = i % g.w + ox; val y = i / g.w + oy; if (x in 0 until g.w && y in 0 until g.h) m = max(m, old[y * g.w + x]) }
                t[i] = m
            }
        }
        return t to (-dy / l to dx / l)
    }

    /** Two bright, warm spots of the same size near each other, whichever way the head is turned. */
    private fun eyes(piece: Piece, g: Grid, tail: FloatArray?): List<Eye> {
        val b = piece.image
        val w = b.width
        val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val warm = BooleanArray(px.size) {
            val c = px[it]
            val i = it / w / cell * g.w + it % w / cell
            val top = max(Color.red(c), Color.green(c))
            Color.alpha(c) == 255 && (tail == null || tail[i] == 0f) && top > 85 && Color.green(c) > Color.blue(c) * 1.18f && Color.red(c) > Color.blue(c) * 1.12f
        }
        val seen = BooleanArray(px.size)
        class Spot(l: Int, t: Int, r: Int, low: Int, val n: Int) { val x: Float = (l + r) / 2f; val y: Float = (t + low) / 2f; val w: Int = r - l; val h: Int = low - t }
        val spots = ArrayList<Spot>()
        for (s in warm.indices) if (warm[s] && !seen[s]) {
            // A slit pupil splits an eye in two, so near pieces count as one.
            val p = ArrayList<Int>()
            val queue = ArrayDeque(listOf(s))
            seen[s] = true
            val reach = max(1, w / 130)
            while (queue.isNotEmpty()) {
                val at = queue.removeFirst()
                p += at
                for (dy in -reach..reach) for (dx in -reach..reach) {
                    val x = at % w + dx
                    val y = at / w + dy
                    if (x in 0 until w && y in 0 until h && warm[y * w + x] && !seen[y * w + x]) { seen[y * w + x] = true; queue += y * w + x }
                }
            }
            val k = Spot(p.minOf { it % w }, p.minOf { it / w }, p.maxOf { it % w } + 1, p.maxOf { it / w } + 1, p.size)
            if (k.w in max(3, w / 100)..w / 6 && k.h in max(3, w / 120)..w / 6 && k.w < k.h * 3.5f && k.h < k.w * 2.5f) spots += k
        }
        var best: Pair<Spot, Spot>? = null
        for (i in spots.indices) for (j in i + 1 until spots.size) {
            val (p, q) = spots[i] to spots[j]
            val far = hypot(p.x - q.x, p.y - q.y)
            val size = (p.w + q.w) / 2f
            if (max(p.n, q.n) > min(p.n, q.n) * 3 || far < size * 1.3f || far > size * 6) continue
            if (best == null || p.n + q.n > best.first.n + best.second.n) best = p to q
        }
        val (one, two) = best ?: return emptyList()
        fun light(c: Int) = if (Color.alpha(c) < 255) 0 else max(Color.red(c), Color.green(c))
        val reach = max(max(one.w, one.h), max(two.w, two.h)) * 1.1f
        // Warm colour only shows part of an eye. All that is much brighter than the fur close by shows the rest.
        val round = listOf(one, two).map { s ->
            val near = ArrayList<Pair<Int, Int>>()
            for (y in (s.y - reach).toInt()..(s.y + reach).toInt()) for (x in (s.x - reach).toInt()..(s.x + reach).toInt())
                if (x in 0 until w && y in 0 until h && hypot(x - s.x, y - s.y) <= reach) near += x to y
            val fur = near.map { (x, y) -> light(px[y * w + x]) }.sorted().let { it[it.size / 4] }
            val most = near.maxOf { (x, y) -> light(px[y * w + x]) }
            val bright = near.filter { (x, y) -> light(px[y * w + x]) > fur + (most - fur) * 0.42f }
            // Without the odd stray hair.
            fun edge(v: List<Int>, part: Float) = v.sorted()[(v.size * part).toInt().coerceIn(0, v.size - 1)]
            val l = edge(bright.map { it.first }, 0.03f)
            val r = edge(bright.map { it.first }, 0.97f)
            val t = edge(bright.map { it.second }, 0.03f)
            val b2 = edge(bright.map { it.second }, 0.97f)
            Triple((l + r + 1) / 2f, (t + b2 + 1) / 2f, max(r - l, b2 - t) / 2f + 1)
        }
        // A face has two eyes of one size.
        val r = round.maxOf { it.third } * 1.1f
        val turn = turn(round.map { it.first to it.second }, g)
        return round.map { (x, y, _) -> Eye(piece.left + x, piece.top + y, r, lid(px, w, h, x, y, r), turn) }
    }

    /** Which way up a face is, from the line through its eyes. For a head on its side, the ears tell: they reach further than the chin. */
    private fun turn(eyes: List<Pair<Float, Float>>, g: Grid): Float {
        val (a, b) = eyes.sortedBy { it.first }
        val angle = kotlin.math.atan2(b.second - a.second, b.first - a.first)
        val degrees = Math.toDegrees(angle.toDouble()).toFloat()
        if (abs(degrees) < 50) return degrees
        val mx = (a.first + b.first) / 2 / cell
        val my = (a.second + b.second) / 2 / cell
        val gap = hypot(b.first - a.first, b.second - a.second) / cell
        val (cos, sin) = kotlin.math.cos(angle) to sin(angle)
        var below = 0f
        var above = 0f
        for (i in g.filled.indices) if (g.filled[i]) {
            val dx = i % g.w - mx
            val dy = i / g.w - my
            if (abs(dx * cos + dy * sin) > gap * 1.6f) continue
            val down = dy * cos - dx * sin
            below = max(below, down)
            above = max(above, -down)
        }
        return if (above >= below) degrees else degrees + 180
    }

    /** Fur grown over an eye: every point is a mix of what lies just outside in all directions, the nearest most. */
    private fun lid(px: IntArray, w: Int, h: Int, x: Float, y: Float, r: Float): Bitmap {
        val ring = (0 until 32).mapNotNull { a ->
            val dx = kotlin.math.cos(a * PI / 16).toFloat() * r * 1.45f
            val dy = sin(a * PI / 16).toFloat() * r * 1.45f
            val c = px.getOrNull((y + dy).toInt().coerceIn(0, h - 1) * w + (x + dx).toInt().coerceIn(0, w - 1)) ?: 0
            if (Color.alpha(c) < 255) null else Triple(dx, dy, c)
        }.sortedBy { Color.red(it.third) + Color.green(it.third) + Color.blue(it.third) }.let { it.take(it.size * 4 / 5) }
        val side = max(8, (r * LID * 2).toInt())
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val grain = Random(7)
        for (py in 0 until side) for (qx in 0 until side) {
            val dx = (qx + 0.5f) / side * 2 * r * LID - r * LID
            val dy = (py + 0.5f) / side * 2 * r * LID - r * LID
            val a = ((LID - hypot(dx, dy) / r) / (LID - 1.12f)).coerceIn(0f, 1f)
            if (a == 0f || ring.isEmpty()) continue
            var sum = 0f
            var red = 0f
            var green = 0f
            var blue = 0f
            for ((ox, oy, c) in ring) {
                val f = 1 / (0.05f + ((ox - dx) * (ox - dx) + (oy - dy) * (oy - dy)) / (r * r)).let { it * it }
                sum += f
                red += Color.red(c) * f
                green += Color.green(c) * f
                blue += Color.blue(c) * f
            }
            val n = grain.nextInt(7) - 3
            fun v(t: Float) = (t / sum + n).toInt().coerceIn(0, 255)
            out.setPixel(qx, py, Color.argb((a * 255).toInt(), v(red), v(green), v(blue)))
        }
        return out
    }

    // ---- what they do

    private class Pop(val x: Float, val y: Float, val size: Float, var age: Float = 0f)

    private val pops = ArrayList<Pop>()
    private var idle = 0f

    /** Cats sleep with their eyes shut until someone taps one. */
    var night = false
        set(v) { field = v; cats.forEach { it.asleep = v && awake <= 0 } }
    private var awake = 0f

    val moving get() = pops.isNotEmpty() || cats.any { it.moving } || words.any { it.moving }

    /** Seconds until something happens by itself. */
    val quiet: Float get() = cats.minOfOrNull { it.next }?.coerceAtLeast(0f) ?: Float.MAX_VALUE

    /** The longer nobody touches the screen, the less they do. */
    private fun pause() = (3f + random.nextFloat() * 4f) * max(1f, cats.size * 0.8f) * (1 + min(idle, 60f) / 20f) * (if (night) 3f else 1f)

    private fun rest() = cats.forEach { it.next = pause() * (0.3f + random.nextFloat()) }

    /** The screen came on, or the home screen came back. */
    fun hello() {
        idle = 0f
        rest()
        cats.forEachIndexed { i, c -> c.next = 0.15f + i * 0.22f }
    }

    fun touch(x: Float, y: Float) {
        idle = 0f
        for (c in cats) {
            val far = hypot(x - c.middle, y - c.top) / width
            c.attend(((x - c.middle) / (width * 0.35f)).coerceIn(-1f, 1f) * exp(-far * 0.8f), 1.2f)
        }
    }

    /** True if there was a cat. */
    fun tap(x: Float, y: Float): Boolean {
        val c = cats.firstOrNull { it.holds(x, y) } ?: return false
        awake = 25f
        cats.forEach { it.asleep = false }
        c.jump()
        if (c.word == null) pops += Pop(c.middle, c.top, width * 0.05f)
        return true
    }

    fun step(dt: Float) {
        idle += dt
        if (awake > 0) {
            awake -= dt
            if (awake <= 0) night = night
        }
        for (c in cats) {
            c.next -= dt
            if (c.next <= 0) {
                c.next = pause()
                val what = random.nextInt(12)
                when {
                    what < 5 || idle < 1.5f -> { c.swish(0.7f + random.nextFloat() * 0.5f); if (!night) c.blink() }
                    what < 9 -> if (night) c.swish(0.5f) else c.blink(random.nextInt(4) == 0)
                    what < 11 -> if (!night) c.attend(random.nextFloat() * 1.4f - 0.7f, 1.6f)
                    else -> c.word?.bounce()
                }
            }
            c.step(dt)
        }
        words.forEach { it.step(dt) }
        pops.forEach { it.age += dt }
        pops.removeAll { it.age > 1.3f }
    }

    /** Lets time pass without looking, up to the next thing that happens. */
    fun skip(seconds: Float) {
        idle += seconds
        if (awake > 0) awake = max(0.01f, awake - seconds)
        cats.forEach { it.next -= seconds }
    }

    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SERIF; textAlign = Paint.Align.CENTER }

    fun draw(c: Canvas) {
        c.drawBitmap(still, 0f, 0f, paint)
        words.forEach { it.draw(c) }
        cats.forEach { it.draw(c) }
        for (p in pops) {
            val t = p.age / 1.3f
            letters.textSize = p.size * min(1f, 0.6f + t * 3)
            val light = Color.red(back) * 0.3f + Color.green(back) * 0.59f + Color.blue(back) * 0.11f > 110
            letters.color = if (light) Color.BLACK else Color.WHITE
            letters.alpha = (255 * min(1f, (1 - t) * 2.5f)).toInt()
            c.drawText("( MEOW )", p.x, p.y - p.size * (0.4f + t * 1.6f), letters)
        }
    }

    companion object {
        private const val SWISH = 2.6f
        private const val BLINK = 0.26f
        private const val LID = 1.5f

        const val GREY = 0xFFBFBFBF.toInt()

        /** Three cats drawn by hand, for before a picture is chosen. */
        fun drawing(w: Int, h: Int): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(GREY)
            val fur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF111113.toInt() }
            val line = Paint(fur).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
            val gold = Paint(fur).apply { color = 0xFFD9B93C.toInt() }
            fun cat(x: Float, foot: Float, s: Float, side: Float) {
                c.save()
                c.translate(x, foot)
                c.scale(side * s, s)
                val p = Path().apply {
                    moveTo(-0.3f, 0f)
                    cubicTo(-0.46f, -0.3f, -0.26f, -0.62f, -0.17f, -0.72f)
                    lineTo(0.17f, -0.72f)
                    cubicTo(0.26f, -0.6f, 0.4f, -0.3f, 0.3f, 0f)
                    close()
                    addOval(-0.22f, -1.02f, 0.22f, -0.64f, Path.Direction.CW)
                }
                c.drawPath(p, fur)
                for (k in listOf(-1f, 1f)) c.drawPath(Path().apply { moveTo(k * 0.21f, -0.86f); lineTo(k * 0.2f, -1.16f); lineTo(k * 0.04f, -1f); close() }, fur)
                line.strokeWidth = 0.085f
                c.drawPath(Path().apply { moveTo(0.24f, -0.05f); cubicTo(0.5f, 0.02f, 0.72f, -0.1f, 0.66f, -0.36f); cubicTo(0.62f, -0.52f, 0.74f, -0.62f, 0.84f, -0.6f) }, line)
                for (k in listOf(-1f, 1f)) {
                    c.drawOval(k * 0.09f - 0.045f, -0.89f, k * 0.09f + 0.045f, -0.82f, gold)
                    c.drawOval(k * 0.09f - 0.012f, -0.885f, k * 0.09f + 0.012f, -0.825f, fur)
                }
                c.restore()
            }
            cat(w * 0.5f, h * 0.72f, w * 0.34f, 1f)
            cat(w * 0.2f, h * 0.55f, w * 0.2f, 1f)
            cat(w * 0.82f, h * 0.57f, w * 0.18f, -1f)
            return b
        }
    }
}
