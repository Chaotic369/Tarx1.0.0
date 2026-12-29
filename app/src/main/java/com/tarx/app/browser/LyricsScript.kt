package com.tarx.app.browser

/** Says whether a song is Hindi or Bhojpuri, so only those get the Hindi button. Plain Kotlin. */
object LyricsScript {
    private val HINDI = setOf("hai", "hain", "hoon", "mein", "mera", "meri", "mere", "tera", "teri", "tere", "tum", "tumhe", "tumse",
        "mujhe", "mujhko", "tujhe", "tujhko", "nahi", "nahin", "kya", "kyun", "kyu", "yeh", "woh", "hum", "dil", "pyaar", "pyar", "ishq",
        "bhi", "tha", "thi", "raha", "rahi", "rahe", "kaise", "aur", "koi", "jaane", "zindagi", "sapne", "aankhon",
        // Bhojpuri
        "tohar", "tohra", "tohke", "hamar", "hamra", "raua", "rauwa", "bate", "baate", "bhail", "gail", "kaile", "kahe", "lagelu", "karelu", "bada", "saiyan")
    private val PUNJABI = setOf("nu", "vich", "tenu", "mainu", "menu", "assi", "tussi", "kithe", "hunda", "karda", "kardi", "lagda", "lagdi", "sadda", "saadi", "naal", "ohde", "kudi", "munda")
    private val MARATHI_NEPALI = setOf("आहे", "नाही", "माझ्या", "माझा", "तुझ्या", "आणि", "छ", "तिमी", "मलाई", "हुन्छ")

    private fun deva(c: Char) = c in '\u0900'..'\u097F'

    fun mostlyDevanagari(text: String): Boolean {
        val letters = text.count { it.isLetter() }
        return letters > 10 && text.count { it.isLetter() && deva(it) } >= letters * 0.6
    }

    /** Hindi or Bhojpuri words in Devanagari, not Marathi or Nepali. */
    fun hindiScript(text: String): Boolean =
        mostlyDevanagari(text) && text.split(Regex("[^\\u0900-\\u097F]+")).count { it in MARATHI_NEPALI } < 3

    /** Hindi or Bhojpuri written in Latin letters. */
    fun hindiLatin(text: String): Boolean {
        val words = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val hits = words.filter { it in HINDI }
        if (words.count { it in PUNJABI } * 100 >= words.size * 3) return false
        return hits.toSet().size >= 4 && hits.size * 100 >= words.size * 10
    }

    /** The first answer in a Google Input Tools reply, or null. */
    fun firstAnswer(reply: String): String? {
        if (!reply.startsWith("[\"SUCCESS\"")) return null
        val m = Regex("\\[\"SUCCESS\",\\[\\[\"(?:[^\"\\\\]|\\\\.)*\",\\[\"((?:[^\"\\\\]|\\\\.)*)\"").find(reply) ?: return null
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
    }
}
