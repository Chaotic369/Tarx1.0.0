package com.tarx.app.browser

import android.view.View
import android.widget.LinearLayout
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Live train status and trains between two stations. Data: RailRadar (railradar.in). */
object TrainCard {
    /** Paste your free key from railradar.in here. Do not push it to a public repository. */
    private const val KEY = ""

    private val ASK = Regex("(?i)\\b(train|trains|gaadi|gadi|rail|railway)\\b")
    private val NUMBER = Regex("\\b\\d{5}\\b")
    private val ROUTE = Regex("(?i)^(.+?)\\s+(?:to|se)\\s+(.+)$")
    private val FILLER = Regex("(?i)\\b(train|trains|gaadi|gadi|rail|railway|between|from|se|tak|ke|ka|ki|beech|list|show|search|find|dikhao|batao|status|live|today|aaj|kal|me|the|for|hai|kaun|konsi|wali)\\b|[?.!,]")

    private fun api(path: String): JSONObject {
        val link = URL("https://api.railradar.in/v1/$path").openConnection() as HttpURLConnection
        link.connectTimeout = 4000; link.readTimeout = 6000
        link.setRequestProperty("Authorization", "Bearer $KEY")
        try {
            if (link.responseCode != 200) throw IllegalStateException("RailRadar error ${link.responseCode}")
            return JSONObject(link.inputStream.bufferedReader().use { it.readText() })
        } finally { link.disconnect() }
    }

    private fun card(kind: String, title: String, rows: List<JSONObject> = emptyList()) =
        JSONObject().put("kind", kind).put("title", title).put("rows", JSONArray(rows))
    private fun row(top: String, body: String) = JSONObject().put("top", top).put("body", body)
    private fun note(title: String, text: String) = card("ask", title).put("note", text)

    /** The API may give a time as text or as minutes after midnight. */
    private fun clock(o: JSONObject, key: String): String {
        val v = o.opt(key) ?: return "--"
        if (v is Number) return "%02d:%02d".format((v.toInt() / 60) % 24, v.toInt() % 60)
        return Regex("\\d{1,2}:\\d{2}").find(v.toString())?.value ?: "--"
    }

    /** Null when this is not a train question, so the normal cards and search run. */
    fun find(q: String): JSONObject? {
        if (!ASK.containsMatchIn(q) || Regex("(?i)^(how|why|what|kaise|kyu|kyun)\\b").containsMatchIn(q.trim())) return null
        val number = NUMBER.find(q)?.value
        val places = ROUTE.find(q.replace(FILLER) { if (it.value.equals("se", true)) "se" else " " }.replace(Regex("\\s+"), " ").trim())
        if (number == null && places == null) return null
        if (KEY.isEmpty()) return note("Train data ke liye key chahiye", "railradar.in par free key banayein aur TrainCard.kt mein KEY mein paste karein.")
        return try {
            if (number != null) live(number) else between(places!!.groupValues[1], places.groupValues[2])
        } catch (e: Exception) {
            note("Train data nahi mila", e.message ?: "Network check karein aur dobara try karein.")
        }
    }

    private fun live(number: String): JSONObject {
        val d = api("trains/$number/live?haltsOnly=true").getJSONObject("data")
        val name = d.optString("trainName", "Train")
        val late = d.optInt("delayMinutes")
        val here = d.optJSONObject("currentLocation")
        val next = d.optJSONObject("nextHalt")
        val delay = if (late > 0) "$late min late" else "On time"
        val summary = listOfNotNull(delay, here?.optString("stationName")?.let { "at $it" },
            next?.optString("stationName")?.let { "next $it" }).joinToString(", ")
        return card("train", "$number $name", listOf(row("Status", summary))).put("data", d)
    }

    private fun station(name: String): Pair<String, String> {
        val list = api("lookup/search/stations?limit=5&q=" + URLEncoder.encode(name.trim(), "UTF-8")).getJSONArray("data")
        val all = (0 until list.length()).map { list.getJSONObject(it) }
        val best = all.firstOrNull { it.optString("code").equals(name.trim(), true) }
            ?: all.firstOrNull() ?: throw IllegalStateException("Station nahi mila: $name")
        return best.getString("code") to best.optString("name")
    }

    private fun between(a: String, b: String): JSONObject {
        val from = station(a)
        val to = station(b)
        val d = api("trains/between/${from.first}/${to.first}").getJSONObject("data")
        val list = d.getJSONArray("trains")
        val trains = (0 until list.length()).map { list.getJSONObject(it) }
            .sortedBy { clock(it.getJSONObject("from"), "departure") }
        val rows = trains.take(6).map { t ->
            val train = t.getJSONObject("train")
            row(train.optString("number") + " " + train.optString("name"),
                clock(t.getJSONObject("from"), "departure") + " se " + clock(t.getJSONObject("to"), "arrival"))
        }
        if (rows.isEmpty()) return note("${from.second} \u2192 ${to.second}", "Koi direct train nahi mili.")
        return card("trains", "${from.second} \u2192 ${to.second}", rows).put("data", JSONArray(trains.take(12)))
    }

    /** The card's body. */
    internal fun view(k: Kit, card: JSONObject): View {
        val root = k.column()

        fun draw(card: JSONObject) {
            root.removeAllViews()
            if (card.getString("kind") == "trains") {
                val list = card.getJSONArray("data")
                k.put(root, k.text(card.getString("title"), 13f, k.ink, true, 2))
                fun took(t: JSONObject): Int? {
                    fun mins(o: JSONObject, key: String) = clock(o, key).split(":").takeIf { it.size == 2 }
                        ?.let { (h, m) -> (h.toIntOrNull() ?: return@let null) * 60 + (m.toIntOrNull() ?: return@let null) }
                    val a = mins(t.getJSONObject("from"), "departure") ?: return null
                    val b = mins(t.getJSONObject("to"), "arrival") ?: return null
                    return ((b - a) % 1440 + 1440) % 1440
                }
                // clock times only: a journey longer than a day cannot be told apart, so this is a guide
                val times = (0 until list.length()).mapNotNull { took(list.getJSONObject(it)) }
                val longest = times.maxOrNull()?.coerceAtLeast(1) ?: 1
                val fastest = times.minOrNull()
                for (i in 0 until list.length()) {
                    val t = list.getJSONObject(i)
                    val train = t.getJSONObject("train")
                    k.divider(root)
                    k.put(root, k.column().apply {
                        k.put(this, k.text(train.optString("number") + "  " + train.optString("name"), 10.5f, k.mute, lines = 1))
                        k.put(this, k.text(clock(t.getJSONObject("from"), "departure") + "  \u2192  " + clock(t.getJSONObject("to"), "arrival"), 14f, k.ink, true), 3)
                        took(t)?.let { m ->
                            k.put(this, k.text("%dh %02dm".format(m / 60, m % 60) + if (m == fastest) "  \u00b7 fastest" else "", 10f, if (m == fastest) k.accent else k.mute), 3)
                            k.put(this, k.meter(m.toDouble() / longest, if (m == fastest) k.accent else k.mute), 4)
                        }
                        setOnClickListener {
                            val pick = train.optString("number")
                            Thread {
                                val next = find("train $pick")
                                root.post { if (next != null && next.getString("kind") == "train") draw(next) }
                            }.start()
                        }
                    })
                }
            } else {
                val d = card.getJSONObject("data")
                val late = d.optInt("delayMinutes")
                val here = d.optJSONObject("currentLocation")
                val at = here?.optInt("sequence") ?: -1
                val stops = d.optJSONArray("route") ?: JSONArray()
                val halts = (0 until stops.length()).map { stops.getJSONObject(it) }
                k.put(root, k.text(card.getString("title"), 11f, k.mute, lines = 1))
                k.put(root, k.text(if (late > 0) "$late min late" else "On time", 20f, if (late > 0) 0xFFEF6A6A.toInt() else 0xFF3FBF7F.toInt(), true), 4)
                here?.optString("stationName")?.takeIf { it.isNotBlank() }?.let { k.put(root, k.text("At $it", 11f), 4) }
                if (halts.isNotEmpty() && at >= 0) {
                    val passed = halts.count { it.optInt("sequence") <= at }
                    k.put(root, k.meter(passed.toDouble() / halts.size), 8)
                    k.put(root, k.text("$passed of ${halts.size} halts reached", 9.5f, k.mute), 4)
                }
                halts.forEach { s ->
                    val seq = s.optInt("sequence")
                    k.divider(root)
                    k.put(root, k.row().apply {
                        alpha = if (seq < at) 0.4f else 1f
                        val platform = s.optString("platform").takeIf { it.isNotBlank() && it != "null" }
                        addView(k.text(s.optString("stationName") + if (platform != null) "  \u00b7 PF $platform" else "", 11f, if (seq == at) k.accent else k.ink, seq == at, 1),
                            LinearLayout.LayoutParams(0, -2, 1f))
                        addView(k.text(clock(s, if (s.isNull("scheduledArrival")) "scheduledDeparture" else "scheduledArrival"), 11f, k.ink, true))
                    })
                }
            }
            k.put(root, k.text("Unofficial data \u00b7 RailRadar. Confirm on NTES.", 9f, k.mute), 10)
        }
        draw(card)
        return root
    }
}
