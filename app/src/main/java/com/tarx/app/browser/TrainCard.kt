package com.tarx.app.browser

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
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

    /** The card's content. [keep] holds the card open. */
    fun view(c: Context, k: JSONObject, ink: Int, mute: Int, pill: Int, keep: () -> Unit): View {
        fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(com.tarx.app.executor.cornerFor(c, r)).toFloat() }
        fun text(s: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(c).apply {
            text = s; textSize = maxOf(8.5f, size * 0.85f); setTextColor(color); includeFontPadding = false
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun LinearLayout.put(v: View, gap: Int = 7) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gap) })
        val green = Color.parseColor("#4ADE80")
        val red = Color.parseColor("#F87171")
        val blue = Color.parseColor("#60A5FA")
        val root = column()

        fun draw(card: JSONObject) {
            root.removeAllViews()
            if (card.getString("kind") == "trains") {
                val list = card.getJSONArray("data")
                root.put(text(card.getString("title"), 15f, ink, true), 3)
                root.put(text("${list.length()} trains \u2022 departure time se", 10f, mute))
                for (i in 0 until list.length()) {
                    val t = list.getJSONObject(i)
                    val train = t.getJSONObject("train")
                    root.put(column().apply {
                        background = round(pill, 14); setPadding(dp(11), dp(9), dp(11), dp(10))
                        put(text(train.optString("number") + "  " + train.optString("name"), 11f, blue, true).apply { maxLines = 1 }, 6)
                        put(LinearLayout(c).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(text(clock(t.getJSONObject("from"), "departure"), 18f, ink, true))
                            addView(text("\u2500\u2500  ${train.optString("type")}  \u2500\u2500", 9.5f, mute).apply { gravity = Gravity.CENTER },
                                LinearLayout.LayoutParams(0, -2, 1f))
                            addView(text(clock(t.getJSONObject("to"), "arrival"), 18f, ink, true))
                        }, 0)
                        setOnClickListener {
                            keep()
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
                root.put(column().apply {
                    background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                        intArrayOf(Color.parseColor("#1E3A8A"), Color.parseColor("#312E81"))).apply { cornerRadius = dp(com.tarx.app.executor.cornerFor(c, 18)).toFloat() }
                    setPadding(dp(13), dp(12), dp(13), dp(12))
                    put(text(card.getString("title"), 12f, Color.WHITE, true), 8)
                    put(text(if (late > 0) "$late min late" else "On time", 26f, if (late > 0) red else green, true), 5)
                    put(text(here?.optString("stationName").orEmpty(), 12f, Color.WHITE), 8)
                    val done = halts.count { it.optInt("sequence") <= at }
                    put(ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = maxOf(1, halts.size); progress = done
                        progressTintList = android.content.res.ColorStateList.valueOf(green)
                    }, 0)
                })
                halts.forEach { s ->
                    val seq = s.optInt("sequence")
                    val passed = seq < at
                    val now = seq == at
                    root.put(LinearLayout(c).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(9), dp(7), dp(9), dp(7))
                        if (now) background = round(pill, 12)
                        alpha = if (passed) 0.45f else 1f
                        addView(text(if (now) "\u25c9" else if (passed) "\u25cf" else "\u25cb", 12f, if (now) green else blue),
                            LinearLayout.LayoutParams(dp(20), -2))
                        addView(column().apply {
                            put(text(s.optString("stationName"), 12f, ink, now), 3)
                            val platform = s.optString("platform").takeIf { it.isNotBlank() && it != "null" }
                            put(text(s.optString("stationCode") + if (platform != null) " \u2022 PF $platform" else "", 9.5f, mute), 0)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(text(clock(s, if (s.isNull("scheduledArrival")) "scheduledDeparture" else "scheduledArrival"), 12f, ink, true))
                    }, 1)
                }
                root.put(text("\u21bb  Refresh", 12f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)); background = round(Color.parseColor("#4F55C9"), 14)
                    setOnClickListener {
                        keep(); text = "Refreshing\u2026"
                        val number = card.getString("title").substringBefore(' ')
                        Thread {
                            val next = find("train $number")
                            root.post { if (next != null && next.getString("kind") == "train") draw(next) else text = "\u21bb  Try again" }
                        }.start()
                    }
                })
            }
            root.put(text("Unofficial data \u2022 RailRadar. Station par NTES se confirm karein.", 9.5f, mute), 0)
            CardUi.stagger(root)
        }
        draw(k)
        return root
    }
}
