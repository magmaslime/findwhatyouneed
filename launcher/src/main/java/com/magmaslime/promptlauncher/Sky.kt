package com.magmaslime.promptlauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Random
import kotlin.math.cos
import kotlin.math.sin

/** Weather symbols, put together from simple shapes: in colour on cards, or in one ink straight on the wallpaper. */
object Sky {
    private class Sign(vararg val parts: Pair<Path, Int>) {
        val box = RectF()

        init {
            val one = RectF()
            for ((p, _) in parts) {
                @Suppress("DEPRECATION") p.computeBounds(one, true)
                box.union(one)
            }
        }
    }

    private const val SUN = 0xFFFFD60A.toInt()
    private const val MOON = 0xFFFFF3C4.toInt()
    private const val DROP = 0xFF7FD3FF.toInt()
    private const val MIST = 0xFFD5DDE5.toInt()

    private val made = HashMap<String, Sign>()

    /** Fits the symbol for [code] into [size], around [x] and [y], or with its left edge at [x]. Gives its width. */
    fun draw(canvas: Canvas, code: Int, day: Boolean, x: Float, y: Float, size: Float, ink: Int? = null, fromLeft: Boolean = false): Float {
        val kind = when (code) {
            0, 1, 2 -> "$code$day"
            45, 48 -> "fog"
            in 51..57 -> "drizzle"
            65, 67, 82 -> "pour"
            in 61..67, in 80..82 -> "rain"
            in 71..77, 85, 86 -> "snow"
            in 95..99 -> "storm"
            else -> "cloud"
        }
        val sign = made.getOrPut(kind) { sign(kind) }
        val k = size / 100
        canvas.save()
        canvas.translate(if (fromLeft) x - sign.box.left * k else x - sign.box.centerX() * k, y - sign.box.centerY() * k)
        canvas.scale(k, k)
        for ((path, colour) in sign.parts) {
            fill.color = ink ?: colour
            canvas.drawPath(path, fill)
        }
        canvas.restore()
        return sign.box.width() * k
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun sign(kind: String): Sign = when (kind) {
        "0true" -> Sign(sun(24f, 35f, 46f, 8.5f, 0..7) to SUN)
        "0false" -> Sign(moon(40f) to MOON)
        "1true", "1false" -> {
            val cloud = cloud().moved(2f, 46f, 0.62f)
            if (kind == "1true") Sign(sun(24f, 35f, 46f, 8.5f, 0..7).moved(56f, 40f).behind(cloud) to SUN, cloud to Color.WHITE)
            else Sign(moon(36f).moved(58f, 36f).behind(cloud) to MOON, cloud to Color.WHITE)
        }
        "2true", "2false" -> {
            val cloud = cloud().moved(0f, 30f, 0.86f)
            // Only the rays that the cloud leaves whole.
            if (kind == "2true") Sign(sun(19f, 28f, 36.5f, 7f, 5..9).moved(70f, 26f).behind(cloud) to SUN, cloud to Color.WHITE)
            else Sign(moon(27f).moved(71f, 22f).behind(cloud) to MOON, cloud to Color.WHITE)
        }
        "fog" -> Sign(cloud() to Color.WHITE, lines(7f, 12f, 76f, 88f, 76f, 26f, 92f, 74f, 92f) to MIST)
        "drizzle" -> Sign(cloud() to Color.WHITE, lines(7f, 28f, 73f, 25.5f, 79f, 53f, 73f, 50.5f, 85f, 78f, 73f, 75.5f, 79f) to DROP)
        "rain" -> Sign(cloud() to Color.WHITE, lines(7f, 30f, 72f, 23f, 89f, 55f, 72f, 48f, 89f, 80f, 72f, 73f, 89f) to DROP)
        "pour" -> Sign(cloud() to Color.WHITE, lines(7f, 23f, 72f, 16f, 89f, 44f, 72f, 37f, 89f, 65f, 72f, 58f, 89f, 86f, 72f, 79f, 89f) to DROP)
        "snow" -> Sign(cloud() to Color.WHITE, Path().apply { for ((x, y) in listOf(25f to 80f, 51f to 89f, 77f to 80f)) op(flake(x, y), Path.Op.UNION) } to Color.WHITE)
        "storm" -> {
            val bolt = Path().apply {
                moveTo(57f, 48f); lineTo(33f, 77f); lineTo(48f, 77f); lineTo(41f, 101f); lineTo(68f, 69f); lineTo(53f, 69f); lineTo(62f, 48f)
                close()
            }.grown(2f)
            Sign(cloud().behind(bolt, 5f) to Color.WHITE, bolt to SUN)
        }
        else -> Sign(cloud() to Color.WHITE)
    }

    /** A hundred wide, standing on 62. */
    private fun cloud() = Path().apply {
        addRoundRect(0f, 26f, 100f, 62f, 18f, 18f, Path.Direction.CW)
        for ((x, y, r) in listOf(Triple(24f, 40f, 20f), Triple(48f, 26f, 26f), Triple(75f, 38f, 20f))) op(Path().apply { addCircle(x, y, r, Path.Direction.CW) }, Path.Op.UNION)
    }

    private fun sun(r: Float, from: Float, to: Float, thick: Float, rays: IntRange) = Path().apply {
        addCircle(0f, 0f, r, Path.Direction.CW)
        for (i in rays) {
            val x = cos(i * Math.PI / 4).toFloat()
            val y = sin(i * Math.PI / 4).toFloat()
            op(lines(thick, from * x, from * y, to * x, to * y), Path.Op.UNION)
        }
    }

    private fun moon(r: Float) = Path().apply {
        addCircle(0f, 0f, r, Path.Direction.CW)
        op(Path().apply { addCircle(r * 0.48f, -r * 0.36f, r * 0.84f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
    }

    private fun flake(x: Float, y: Float) = Path().apply {
        for (a in listOf(90, 30, 150)) {
            val dx = 7.5f * cos(Math.toRadians(a.toDouble())).toFloat()
            val dy = 7.5f * sin(Math.toRadians(a.toDouble())).toFloat()
            op(lines(3.6f, x - dx, y - dy, x + dx, y + dy), Path.Op.UNION)
        }
    }

    /** Round-ended lines, four numbers for each. */
    private fun lines(thick: Float, vararg at: Float) = Path().also { all ->
        for (i in at.indices step 4) {
            val line = Path().apply { moveTo(at[i], at[i + 1]); lineTo(at[i + 2], at[i + 3]) }
            pen.strokeWidth = thick
            all.op(Path().also { pen.getFillPath(line, it) }, Path.Op.UNION)
        }
    }

    private fun Path.grown(by: Float) = Path().also { out ->
        pen.strokeWidth = 2 * by
        pen.getFillPath(this, out)
        out.op(this, Path.Op.UNION)
    }

    /** Leaves a gap around what is in front, so the two stay apart in one colour too. */
    private fun Path.behind(front: Path, gap: Float = 6f) = apply { op(front.grown(gap), Path.Op.DIFFERENCE) }

    private fun Path.moved(x: Float, y: Float, scale: Float = 1f) = apply {
        transform(Matrix().apply { setScale(scale, scale); postTranslate(x, y) })
    }

    // ---- the sky behind a card

    /** From top to bottom. */
    fun colours(n: Weather.Now?) = when {
        n == null -> 0xFF3A3A3F.toInt() to 0xFF1C1C1E.toInt()
        !n.day -> 0xFF070B1F.toInt() to 0xFF34407C.toInt()
        n.code >= 3 -> 0xFF465668.toInt() to 0xFF8C9DAE.toInt()
        else -> 0xFF1F6FE0.toInt() to 0xFF7CC7FB.toInt()
    }

    /** What hangs in the sky behind the words: sunlight, stars, or drifting cloud. */
    fun air(canvas: Canvas, paint: Paint, w: Float, h: Float, n: Weather.Now) {
        fun glow(x: Float, y: Float, r: Float, colour: Int) {
            paint.shader = RadialGradient(x, y, r, colour, colour and 0xFFFFFF, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, paint)
            paint.shader = null
        }
        paint.color = Color.WHITE
        if (n.code < 3 && n.day) {
            glow(w * 0.9f, 0f, maxOf(w * 0.5f, h * 0.9f), 0x8CFFE9A8.toInt())
        } else if (n.code < 3) {
            val chance = Random(7)
            repeat(34) {
                paint.color = Color.WHITE
                paint.alpha = 50 + chance.nextInt(150)
                canvas.drawCircle(w * chance.nextFloat(), h * 0.75f * chance.nextFloat(), h * (0.003f + 0.005f * chance.nextFloat()), paint)
            }
        } else {
            glow(w * 0.92f, h * 0.02f, h * 0.75f, 0x40FFFFFF)
            glow(w * 0.55f, -h * 0.12f, h * 0.7f, 0x33FFFFFF)
            glow(w * 0.12f, h * 1.05f, h * 0.7f, 0x26FFFFFF)
        }
    }

    /** The arrow that means: where you are. Its tip points up and right. */
    fun arrow(canvas: Canvas, x: Float, y: Float, size: Float, ink: Int) {
        fill.color = ink
        canvas.save()
        canvas.translate(x - size / 2, y - size / 2)
        canvas.scale(size / 100, size / 100)
        canvas.drawPath(arrow, fill)
        canvas.restore()
    }

    private val arrow by lazy { Path().apply { moveTo(93f, 7f); lineTo(9f, 45f); lineTo(48f, 52f); lineTo(55f, 91f); close() }.grown(5f) }
}
