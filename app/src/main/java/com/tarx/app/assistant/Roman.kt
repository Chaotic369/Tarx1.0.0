package com.tarx.app.assistant

import android.os.Build

/** Devanagari to plain Latin letters. ICU transliteration needs Android 10+; older phones keep the text as it is. */
object Roman {
    private val DEVA = Regex("[\\u0900-\\u097F]")
    private val DEVA_WORD = Regex("[\\u0900-\\u0963\\u0971-\\u097F]+")   // the danda is punctuation, not part of a word

    private fun nfc(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFC)

    // Command words as people say them. ICU would give "kroma kholo" for "Chrome kholo", which matches no command.
    private val WORDS = mapOf(
        "प्ले" to "play", "प्लै" to "play", "सॉन्ग" to "song", "सांग" to "song", "गाना" to "gaana", "बजाओ" to "bajao",
        "चलाओ" to "chalao", "करो" to "karo", "कर" to "kar", "करके" to "karke", "दो" to "do", "दे" to "de",
        "ऑन" to "on", "ऑफ" to "off", "ओपन" to "open", "खोलो" to "kholo", "खोल" to "khol", "बंद" to "band",
        "चालू" to "chalu", "जलाओ" to "jalao", "बढ़ाओ" to "badhao", "घटाओ" to "ghatao", "कम" to "kam", "आवाज़" to "awaaz",
        "आवाज" to "awaaz", "वॉल्यूम" to "volume", "पर" to "par", "पे" to "pe", "में" to "mein", "को" to "ko",
        "और" to "aur", "फिर" to "phir", "सर्च" to "search", "गूगल" to "google", "क्रोम" to "chrome", "ब्रेव" to "brave",
        "यूट्यूब" to "youtube", "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "अमेज़न" to "amazon", "अमेज़ॉन" to "amazon", "अमेजन" to "amazon",
        "फ्लिपकार्ट" to "flipkart", "स्पॉटिफाई" to "spotify", "मैप" to "maps", "मैप्स" to "maps", "सेटिंग" to "settings",
        "सेटिंग्स" to "settings", "कैमरा" to "camera", "टॉर्च" to "torch", "वाईफाई" to "wifi", "ब्लूटूथ" to "bluetooth", "स्क्रॉल" to "scroll",
        "नीचे" to "neeche", "ऊपर" to "upar", "होम" to "home", "बैक" to "back", "जाओ" to "jao", "टैप" to "tap",
        "क्लिक" to "click", "दबाओ" to "dabao", "भेज" to "send", "भेजो" to "send", "भेजना" to "send", "सेंड" to "send",
        "मैसेज" to "message", "लिखो" to "write", "टाइप" to "type", "बोलो" to "say", "कहो" to "say", "बताओ" to "tell",
        "मत" to "mat", "नहीं" to "nahi", "टैब" to "tab", "नया" to "naya",
    ).mapKeys { nfc(it.key) }

    fun of(s: String): String {
        if (!DEVA.containsMatchIn(s)) return s
        val known = DEVA_WORD.replace(nfc(s)) { WORDS[it.value] ?: it.value }
        if (Build.VERSION.SDK_INT < 29 || !DEVA.containsMatchIn(known)) return known
        return android.icu.text.Transliterator.getInstance("Devanagari-Latin; Latin-ASCII").transliterate(known)
    }
}
