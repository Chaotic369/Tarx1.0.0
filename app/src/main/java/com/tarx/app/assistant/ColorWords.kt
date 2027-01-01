package com.tarx.app.assistant

import kotlin.math.abs
import kotlin.math.roundToInt

/** Turns spoken colour requests into #RRGGBB: a name, a hex code, or a change to the current colour. No Android imports. */
object ColorWords {
    private val NAMES = mapOf(
        "purple" to "#E879F9", "blue" to "#5B8CFF", "cyan" to "#22D3EE", "teal" to "#2DD4BF", "green" to "#4ADE80",
        "gold" to "#FBBF24", "yellow" to "#FACC15", "orange" to "#FB923C", "red" to "#F87171", "pink" to "#F472B6",
        "violet" to "#8B5CF6", "indigo" to "#6366F1", "sky" to "#38BDF8", "lime" to "#A3E635", "magenta" to "#D946EF",
        "crimson" to "#DC143C", "maroon" to "#8B1E3F", "brown" to "#A0622D", "lavender" to "#C4B5FD", "mint" to "#6EE7B7",
        "aqua" to "#22D3EE", "turquoise" to "#2DD4BF", "navy" to "#27408B", "coral" to "#FF7F6B", "peach" to "#FDBA74",
        "salmon" to "#FA8072", "rose" to "#FB7185", "amber" to "#F59E0B", "silver" to "#CBD5E1", "olive" to "#808000",
        "beige" to "#D9C8A0", "tan" to "#C8A27A", "plum" to "#8E4585", "chocolate" to "#7B3F00", "mustard" to "#D4A017",
        "white" to "#FFFFFF", "black" to "#000000", "gray" to "#9CA3AF", "grey" to "#9CA3AF",
        "default" to "#71717A", "reset" to "#71717A",
    )
    /** "redder", "browner", "reddish": the colour a comparative leans towards. */
    private val LEAN = mapOf(
        "redder" to "red", "reddish" to "red", "bluer" to "blue", "bluish" to "blue", "greener" to "green", "greenish" to "green",
        "browner" to "brown", "brownish" to "brown", "pinker" to "pink", "pinkish" to "pink", "yellower" to "yellow", "yellowish" to "yellow",
        "purpler" to "purple", "purplish" to "purple", "whiter" to "white", "blacker" to "black", "greyer" to "grey", "grayer" to "grey",
        "golden" to "gold", "warmer" to "orange", "cooler" to "blue",
    )
    private val HEX = Regex("(?:#|\\bhex(?: code)?\\s*#?\\s*)((?:[0-9a-f]\\s?){5}[0-9a-f]\\b|[0-9a-f]{3}\\b)")
    private val BARE_HEX = Regex("\\b(?=[0-9a-f]*\\d)[0-9a-f]{6}\\b")
    private val ADJUST = Regex(
        "^(?:(?:make|turn) (?:it|the orb|the colou?r|orb|colou?r) )?(?:(?:a )?(?:bit|little) |slightly |much |very |even |more |less )*" +
            "(?:${(LEAN.keys + NAMES.keys - setOf("default", "reset", "white", "black") + listOf("dark", "darker", "bright", "brighter", "light", "lighter", "saturated", "saturation", "vivid", "vibrant", "dull", "duller", "faded", "pale", "paler", "deeper")).joinToString("|")})$"
    )

    /** A short follow-up such as "make it more red" or "darker": it can only be about the colour. */
    fun isAdjust(said: String) = said.lowercase().trim().trimEnd('.', '!').let {
        ADJUST.matches(it) && (it.startsWith("make") || it.startsWith("turn") || it.startsWith("more ") || it.startsWith("less ") || it.endsWith("er"))
    }

    fun resolve(request: String, current: String): String? {
        val t = request.lowercase().trim().trimEnd('.', '!', '?')
        hex(t)?.let { return it }
        val words = t.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val name = words.lastOrNull { it in NAMES }
        val lean = words.firstNotNullOfOrNull { LEAN[it] }
        val less = "less" in words
        val step = when {
            words.any { it == "much" || it == "very" || it == "lot" } -> 2.0
            words.any { it == "bit" || it == "little" || it == "slightly" } -> 0.5
            else -> 1.0
        }
        fun any(vararg w: String) = words.any { it in w }
        val darker = any("darker", "deeper") || (any("dark", "deep") && (name != null || "more" in words || less))
        val lighter = any("brighter", "lighter", "paler") || (any("light", "bright", "pale") && (name != null || "more" in words || less))
        val richer = any("saturated", "saturation", "vivid", "vibrant")
        val duller = any("dull", "duller", "faded", "desaturate", "desaturated", "muted")
        val relative = lean != null || "more" in words || less || darker || lighter || richer || duller

        // A plain name ("white", "change colour to red") or "dark" / "light" on their own.
        if (!relative) {
            if (name != null) return NAMES[name]
            return when { any("dark") -> NAMES["black"]; any("light") -> NAMES["white"]; else -> null }
        }
        val base = rgb(current) ?: rgb(NAMES.getValue("default"))!!
        var c = base
        val toward = lean ?: name?.takeIf { "more" in words || less }
        if (toward != null) {
            var aim = rgb(NAMES.getValue(toward))!!
            if (less) aim = IntArray(3) { 255 - aim[it] }   // less of a colour leans to its opposite
            c = mix(c, aim, (0.35 * step).coerceAtMost(0.8))
        } else if (name != null) c = rgb(NAMES.getValue(name))!!   // "dark red", "light blue"
        val flip = if (less) -1 else 1
        var (h, s, l) = hsl(c)
        if (darker) l -= (if (name != null && "more" !in words) 0.22 else 0.13) * step * flip
        if (lighter) l += 0.13 * step * flip
        val percent = words.firstNotNullOfOrNull { it.toIntOrNull() }?.takeIf { richer && it in 0..100 }
        if (percent != null) s = percent / 100.0
        else if (richer) s += 0.2 * step * flip
        if (duller) s -= 0.25 * step * flip
        // Adjusting never lands on pure black or white: the orb would vanish into its theme.
        if (darker || lighter) l = l.coerceIn(0.18, 0.85)
        return hex(fromHsl(h, s.coerceIn(0.0, 1.0), l.coerceIn(0.0, 1.0)))
    }

    private fun hex(t: String): String? {
        val raw = HEX.find(t)?.groupValues?.get(1)?.replace(" ", "") ?: BARE_HEX.find(t)?.value ?: return null
        val six = if (raw.length == 3) raw.map { "$it$it" }.joinToString("") else raw
        return "#" + six.uppercase()
    }

    private fun rgb(hex: String): IntArray? = if (!Regex("#[0-9A-Fa-f]{6}").matches(hex)) null
        else IntArray(3) { hex.substring(1 + it * 2, 3 + it * 2).toInt(16) }
    private fun hex(c: IntArray) = "#%02X%02X%02X".format(c[0], c[1], c[2])
    private fun mix(a: IntArray, b: IntArray, t: Double) = IntArray(3) { (a[it] + (b[it] - a[it]) * t).roundToInt().coerceIn(0, 255) }

    private fun hsl(c: IntArray): Triple<Double, Double, Double> {
        val r = c[0] / 255.0; val g = c[1] / 255.0; val b = c[2] / 255.0
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
        val l = (max + min) / 2
        if (d == 0.0) return Triple(0.0, 0.0, l)
        val h = 60 * when (max) { r -> ((g - b) / d + 6) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
        return Triple(h, d / (1 - abs(2 * l - 1)), l)
    }

    private fun fromHsl(h: Double, s: Double, l: Double): IntArray {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60) % 2 - 1))
        val (r, g, b) = when ((h / 60).toInt() % 6) {
            0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
        }
        val m = l - c / 2
        return intArrayOf(((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt())
    }
}
