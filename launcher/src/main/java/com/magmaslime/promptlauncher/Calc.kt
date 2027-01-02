package com.magmaslime.promptlauncher

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.pow

/** Sums typed into the search box. */
object Calc {
    private val ALLOWED = Regex("[0-9.+\\-*/^%()]+")
    private val SUM = Regex("[0-9.)%][+\\-*/^%]")

    /** The answer, or null if [s] isn't a complete sum. */
    fun solve(s: String): String? {
        val t = s.replace('×', '*').replace('÷', '/').replace('−', '-').replace(",", "").replace(" ", "").removeSuffix("=")
        if (t.length > 200 || !t.matches(ALLOWED) || !t.contains(SUM)) return null
        return try {
            val p = Parser(t)
            val v = p.sum()
            if (!p.done || v.isNaN() || v.isInfinite()) null
            else BigDecimal(v).round(MathContext(12)).stripTrailingZeros().toPlainString()
        } catch (_: RuntimeException) {
            null
        }
    }

    private class Parser(private val s: String) {
        private var i = 0
        val done get() = i == s.length
        private fun eat(c: Char) = (i < s.length && s[i] == c).also { if (it) i++ }

        fun sum(): Double {
            var v = product()
            while (true) v = if (eat('+')) v + product() else if (eat('-')) v - product() else return v
        }

        private fun product(): Double {
            var v = sign()
            while (true) v = if (eat('*')) v * sign() else if (eat('/')) v / sign() else return v
        }

        private fun sign(): Double = if (eat('-')) -sign() else power()

        private fun power(): Double {
            var v = atom()
            while (eat('%')) v /= 100
            return if (eat('^')) v.pow(sign()) else v
        }

        private fun atom(): Double {
            if (eat('(')) return sum().also { require(eat(')')) }
            val from = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(from, i).toDouble()
        }
    }
}
