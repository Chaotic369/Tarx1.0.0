package com.tarx.app.assistant

import kotlin.math.*

/** Offline arithmetic with precedence, brackets, powers, roots, factorial, nCr and nPr. Null if it is not maths. */
object Maths {
    private val WORDS = listOf("to the power of" to "^", "square root of" to "r", "multiplied by" to "*", "divided by" to "/",
        "percent of" to "%*", "% of" to "%*", "plus" to "+", "minus" to "-", "times" to "*", "into" to "*",
        "squared" to "^2", "cubed" to "^3", "factorial" to "!", "choose" to "C", "ncr" to "C", "npr" to "P", "sqrt" to "r", "x" to "*")

    fun eval(text: String): Double? {
        var s = text.lowercase().trim().removePrefix("what is ").removePrefix("calculate ")
        for ((w, op) in WORDS) s = s.replace(Regex("(?<![a-z])" + Regex.escape(w) + "(?![a-z])"), op)
        s = s.replace(" ", "")
        if (s.length > 80 || s.none { it in "+-*/^!CPr%" }) return null
        return runCatching { Parser(s).run { sum().takeIf { i == s.length && it.isFinite() } } }.getOrNull()
    }

    private class Parser(val s: String) {
        var i = 0
        var depth = 0
        fun eat(c: Char) = (i < s.length && s[i] == c).also { if (it) i++ }
        fun sum(): Double { var v = product(); while (true) v = if (eat('+')) v + product() else if (eat('-')) v - product() else return v }
        fun product(): Double { var v = unary(); while (true) v = if (eat('*')) v * unary() else if (eat('/')) v / unary() else return v }
        fun unary(): Double { require(++depth < 40); val v = if (eat('-')) -unary() else if (eat('r')) sqrt(unary()) else power(); depth--; return v }
        fun power(): Double { val v = choose(); return if (eat('^')) v.pow(unary()) else v }
        fun choose(): Double {
            val n = postfix()
            val c = eat('C')
            if (!c && !eat('P')) return n
            val r = postfix()
            require(n % 1 == 0.0 && r % 1 == 0.0 && r in 0.0..n && n <= 1000)
            var v = 1.0
            for (k in 0 until r.toInt()) v *= if (c) (n - k) / (k + 1) else n - k
            return if (v < 1e15) round(v) else v
        }
        fun postfix(): Double {
            var v = if (eat('(')) sum().also { require(eat(')')) } else {
                val a = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
                s.substring(a, i).toDouble()
            }
            while (true) v = if (eat('!')) { require(v % 1 == 0.0 && v in 0.0..170.0); (2..v.toInt()).fold(1.0) { p, k -> p * k } } else if (eat('%')) v / 100 else return v
        }
    }
}
