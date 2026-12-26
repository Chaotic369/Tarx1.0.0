package com.tarx.app.assistant

/**
 * Hinglish, Hindi and broken English reduced to the one English command the phone already runs.
 * Word order does not matter. Pure Kotlin, in RAM: a table lookup per word, results remembered.
 * Strict on purpose: negations, questions, and anything that calls, sends, pays or deletes return null.
 */
object PhraseBook {
    private val concepts = HashMap<String, String>(900)
    private fun add(concept: String, words: String) = words.split(' ').forEach { concepts[it] = concept }

    init {
        add("ON", "on onn chalu chaalu chaloo jalao jala jalado jalana enable activate lagado चालू ऑन जलाओ")
        add("OFF", "off of band bandh bund butao buta bujhao bujha disable deactivate hatado बंद ऑफ बुझाओ")
        add("UP", "up badhao badha badhado badao bada increase raise louder loud tez zyada jyada jada upar uper oopar uppar बढ़ाओ ज्यादा ऊपर तेज")
        add("DOWN", "down kam ghatao ghata ghatado decrease reduce lower quieter dheere dheema dheemi neeche niche nicha neche nichey कम घटाओ नीचे धीरे")
        add("MAX", "max maximum full fullest poora pura फुल पूरा")
        add("MIN", "min minimum lowest")
        add("OPEN", "open opan opne kholo khol kholna kholiye kholdo launch start खोलो खोल ओपन")
        add("TAP", "tap click klik clik press dabao daba dabado dabaao dabana select choose touch दबाओ क्लिक")
        add("HOLD", "hold pakdo pakad longpress")
        add("PLAY", "play chalao chala chalado bajao baja bajado sunao suna lagao laga प्ले चलाओ बजाओ सुनाओ लगाओ")
        add("STOP", "stop pause roko rok ruko rokdo रोको रुको")
        add("RESUME", "resume continue")
        add("NEXT", "next agla agli agle aglaa dusra_gana skip अगला")
        add("PREV", "previous prev pichla pichli pichhla pichhli पिछला")
        add("BACK", "back peeche piche pichhe wapas vapas wapis वापस पीछे")
        add("SEARCH", "search serch dhundo dhoondo dhundho dhund khojo khoj सर्च खोजो ढूंढो")
        add("GO", "go jao chalo jaao sarkao sarka khiskao khiska lejao le chaliye जाओ चलो")
        add("SCROLL", "scroll scrol skroll स्क्रॉल")
        add("SHOW", "show dikhao dikha dikhado dekhna दिखाओ")
        add("TAKE", "take lo lelo khicho khincho kheencho capture लो खींचो")
        add("CLEAR", "clear saaf hatao hata dismiss साफ हटाओ")
        add("MUTE", "mute chup silent म्यूट चुप")
        add("UNMUTE", "unmute")
        add("wifi", "wifi vifi wify वाईफाई")
        add("bluetooth", "bluetooth bluetoth blutooth bt ब्लूटूथ")
        add("flashlight", "flashlight flash torch tourch टॉर्च")
        add("hotspot", "hotspot हॉटस्पॉट")
        add("dnd", "dnd")
        add("rotation", "rotation rotate autorotate")
        add("batterysaver", "batterysaver powersaver")
        add("darkmode", "darkmode nightmode")
        add("location", "location gps लोकेशन")
        add("volume", "volume volum vollume awaaz awaz aawaz aavaj avaj sound आवाज़ आवाज वॉल्यूम")
        add("brightness", "brightness britness brightnes roshni ujala रोशनी ब्राइटनेस")
        add("media", "song songs gaana gana gaane music video track गाना वीडियो म्यूजिक")
        add("home", "home ghar होम")
        add("recents", "recent recents")
        add("notifications", "notification notifications notif नोटिफिकेशन")
        add("screenshot", "screenshot screnshot स्क्रीनशॉट")
        add("lock", "lock लॉक")
        add("refresh", "refresh reload रिफ्रेश")
    }

    private val MULTI = listOf(
        "wi fi" to "wifi", "blue tooth" to "bluetooth", "flash light" to "flashlight", "hot spot" to "hotspot", "screen shot" to "screenshot",
        "do not disturb" to "dnd", "auto rotate" to "autorotate", "battery saver" to "batterysaver", "power saver" to "batterysaver",
        "dark mode" to "darkmode", "night mode" to "darkmode", "you tube" to "youtube", "whats app" to "whatsapp", "insta gram" to "instagram",
        "long press" to "longpress", "long tap" to "longpress", "daba ke rakho" to "longpress", "dabake rakho" to "longpress", "press and hold" to "longpress",
        "kar do" to "kardo", "le lo" to "lelo", "look up" to "search",
    )
    private val FILLER = ("tarx tars tarz hey ok okay please plz pls kindly zara jara bhai yaar yar bro sir ji na toh to ab abhi jaldi ek baar bar " +
        "can could will would you u i want wanna need mujhe chahiye karo kar kardo karna karde kijiye kariye karein kro de do dena dijiye dedo diya " +
        "the a an my mera meri mere apna apni phone mobile ka ki ke ko wala wali vala vali thing app apps screen mode current ye yeh is isko " +
        "करो कर दो ज़रा जरा मेरा का की के को").split(' ').toSet()
    private val JOIN = setOf("pe", "par", "me", "mein", "in", "on", "पे", "में")
    private val NEGATE = setOf("mat", "nahi", "nahin", "nai", "dont", "don", "not", "never", "मत", "नहीं")
    private val ASK = setOf("kya", "kyu", "kyun", "kyon", "kaise", "kab", "kahan", "why", "how", "what", "when", "where", "which", "who", "क्या", "क्यों", "कैसे")
    /** Never rewritten: these have their own, stricter paths. */
    private val GUARDED = setOf("call", "dial", "phone_karo", "send", "bhejo", "bhej", "message", "msg", "sms", "email", "reply", "pay", "payment", "upi",
        "transfer", "buy", "order", "delete", "uninstall", "remove", "format", "reset", "block", "file", "files", "folder", "if", "when", "jab", "agar",
        "remember", "forget", "kal", "baje", "भेजो")
    private val SWITCHES = mapOf("wifi" to "wifi", "bluetooth" to "bluetooth", "flashlight" to "flashlight", "hotspot" to "hotspot", "dnd" to "do not disturb",
        "rotation" to "auto rotate", "batterysaver" to "battery saver", "darkmode" to "dark mode", "location" to "location")
    private val NOT_WORD = Regex("[^\\p{L}\\p{M}\\p{N} ]")

    private val memory = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 400
    }

    fun canon(said: String): String? {
        val key = said.lowercase().trim()
        if (key.isEmpty() || key.length > 80) return null
        synchronized(memory) { memory[key] }?.let { return it.ifEmpty { null } }
        val out = work(key)
        synchronized(memory) { memory[key] = out.orEmpty() }
        return out
    }

    /** One wrong, missing or extra letter in a long word that is clearly one of ours. */
    private fun near(w: String): String? {
        if (w.length < 6) return null
        val hits = concepts.entries.filter { it.key.length >= 6 && oneEdit(w, it.key) }.map { it.value }.distinct()
        return hits.singleOrNull()
    }

    private fun oneEdit(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        val x = if (a.length >= b.length) i + 1 else i
        val y = if (b.length >= a.length) i + 1 else i
        return a.substring(minOf(x, a.length)) == b.substring(minOf(y, b.length))
    }

    private fun work(said: String): String? {
        var s = " " + said.replace("'", "").replace(NOT_WORD, " ").split(' ').filter { it.isNotEmpty() }.joinToString(" ") + " "
        MULTI.forEach { (from, to) -> s = s.replace(" $from ", " $to ") }
        val words = s.trim().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || words.size > 10 || words.any { it in NEGATE || it in ASK || it in GUARDED || it == "and" || it == "then" || it == "aur" || it == "और" }) return null

        val has = HashSet<String>()
        val rest = ArrayList<String>()   // words that are neither grammar nor filler: a name
        var number: Int? = null
        for (w in words) {
            val n = w.toIntOrNull()
            val c = concepts[w]
            when {
                n != null -> number = n
                w == "on" && ("ON" in has || words.last() != w && words.first() != w && words.any { concepts[it] in setOf("SEARCH", "PLAY", "TAP") }) -> rest.add(w)
                c != null -> has.add(c)
                w in FILLER || w == "percent" -> {}
                else -> { val f = near(w); if (f != null) has.add(f) else rest.add(w) }
            }
        }
        fun only(vararg allowed: String) = rest.all { it in JOIN || it in setOf("set", "turn", "switch", "set_", "se", "par", "thoda", "little", "bit", "kitna", "level") } &&
            has.all { it in allowed }

        // ---- phone switches
        SWITCHES.keys.singleOrNull { it in has }?.let { obj ->
            val name = SWITCHES.getValue(obj)
            if (number == null && only(obj, "ON", "OFF")) {
                if ("OFF" in has && "ON" !in has) return "turn off $name"
                if ("ON" in has && "OFF" !in has) return "turn on $name"
            }
            if (number == null && only(obj, "OPEN", "SHOW") && ("OPEN" in has || "SHOW" in has)) return "open $name settings"
        }
        // ---- levels
        for (level in listOf("volume", "brightness")) {
            if (level !in has || !only(level, "UP", "DOWN", "MAX", "MIN", "MUTE", "UNMUTE", "OFF", "GO", "media")) continue
            return when {
                number != null -> if (number in 0..100) "set $level to $number" else null
                "MAX" in has -> "$level max"
                "MIN" in has -> "$level min"
                level == "volume" && "UNMUTE" in has -> "unmute"
                level == "volume" && ("MUTE" in has || "OFF" in has) -> "mute"
                "DOWN" in has -> "$level down"
                "UP" in has -> "$level up"
                else -> null
            }
        }
        if (number == null && only("MUTE", "media") && "MUTE" in has) return "mute"
        if (number == null && only("UNMUTE", "media") && "UNMUTE" in has) return "unmute"
        // ---- music
        if ("media" in has || "NEXT" in has || "PREV" in has) {
            if (number == null && only("media", "NEXT", "PREV", "STOP", "OFF", "RESUME", "ON", "PLAY") && has.size >= 2 || has == setOf("NEXT") && only("NEXT")) when {
                "NEXT" in has -> return "next song"
                "PREV" in has -> return "previous song"
                "STOP" in has || "OFF" in has -> return "pause"
                "media" in has && ("RESUME" in has || "ON" in has || "PLAY" in has) -> return "play"
            }
        }
        // ---- moving around
        if (number == null) {
            if ("home" in has && only("home", "GO", "OPEN", "SHOW") && has.size >= 2) return "go home"
            if ("BACK" in has && only("BACK", "GO") ) return "go back"
            if ("recents" in has && only("recents", "OPEN", "SHOW", "GO")) return "recent apps"
            if ("notifications" in has && only("notifications", "CLEAR") && "CLEAR" in has) return "clear notifications"
            if ("notifications" in has && only("notifications", "OPEN", "SHOW", "DOWN") && has.size >= 2) return "show notifications"
            if ("screenshot" in has && only("screenshot", "TAKE", "TAP")) return "take a screenshot"
            if ("lock" in has && only("lock") && words.size >= 2) return "lock screen"
            if ("refresh" in has && only("refresh")) return "refresh"
            if (("UP" in has) != ("DOWN" in has) && only("UP", "DOWN", "SCROLL", "GO") && ("SCROLL" in has || "GO" in has)) return if ("UP" in has) "scroll up" else "scroll down"
        }

        // ---- a verb and a name: the name is kept exactly as heard, in the order heard
        val verbs = listOf("HOLD", "SEARCH", "OPEN", "TAP", "PLAY").filter { it in has }
        val verb = verbs.firstOrNull() ?: return null
        val name = words.filter { w ->
            val c = concepts[w]
            c != verb && c != "TAP" && (w !in FILLER || w == "do" && number != null) && !(w == "on" && w !in rest)
        }.toMutableList()
        while (name.isNotEmpty() && name.last() in JOIN) name.removeAt(name.lastIndex)
        while (name.isNotEmpty() && name.first() in JOIN) name.removeAt(0)
        if (name.isEmpty() || name.size > 6 || has.any { it == "ON" && "on" !in words || it == "OFF" || it == "CLEAR" }) return null
        return when (verb) {
            "HOLD" -> "long press ${name.joinToString(" ")}"
            "TAP" -> "tap ${name.joinToString(" ")}"
            "OPEN" -> "open ${name.filter { it !in JOIN }.joinToString(" ")}"
            "PLAY" -> "play ${name.joinToString(" ")}"
            else -> {
                val at = name.indexOfFirst { it in JOIN }
                if (at == 1) "search ${name.drop(2).joinToString(" ")} on ${name[0]}" else "search ${name.joinToString(" ")}"
            }
        }.takeIf { !it.endsWith(" ") }
    }
}
