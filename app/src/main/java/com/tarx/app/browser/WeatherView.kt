package com.tarx.app.browser

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/** Weather: a 24 hour curve, the week as range bars, rain chances and the sun's path. */
internal object WeatherView {
    private val SUN = 0xFFF5B942.toInt()
    private val WATER = 0xFF5AA7F0.toInt()

    private fun icon(k: Kit, code: Int, day: Boolean, size: Int): View = FrameLayout(k.c).apply {
        fun layer(path: String, color: Int) = addView(k.icon(path, color), FrameLayout.LayoutParams(k.dp(size), k.dp(size), Gravity.CENTER))
        val sky = if (day) SUN else 0xFFA9B4D9.toInt()
        when (code) {
            0 -> layer(if (day) Icons.SUN else Icons.MOON, sky)
            1, 2 -> { layer(Icons.SMALL_SUN, sky); layer(Icons.CLOUD, k.mute) }
            45, 48 -> { layer(Icons.HIGH_CLOUD, k.mute); layer(Icons.FOG, k.mute) }
            in 51..67, in 80..82 -> { layer(Icons.HIGH_CLOUD, k.mute); layer(Icons.RAIN, WATER) }
            in 71..77, 85, 86 -> { layer(Icons.HIGH_CLOUD, k.mute); layer(Icons.SNOW, WATER) }
            in 95..99 -> { layer(Icons.HIGH_CLOUD, k.mute); layer(Icons.BOLT, SUN) }
            else -> layer(Icons.CLOUD, k.mute)
        }
    }

    private fun words(code: Int) = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 58..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Thunderstorm"
        else -> "Weather"
    }

    /** One plain line about what to do, from the numbers only. */
    private fun advice(temp: Int, feels: Int, rain: Int, uv: Double, wind: Int) = when {
        rain >= 60 -> "Carry an umbrella."
        feels >= 38 -> "Very hot. Drink water and avoid the midday sun."
        temp <= 12 -> "Cold. Take a warm layer."
        rain >= 35 -> "Rain is possible. An umbrella would not hurt."
        uv >= 8 -> "Strong sun. Use sunscreen."
        wind >= 30 -> "Windy outside."
        else -> "Good conditions to be out."
    }

    private fun minutes(clock: String) = clock.substringBefore(':').toIntOrNull()?.let { it * 60 + (clock.substringAfter(':').toIntOrNull() ?: 0) }

    fun fill(k: Kit, body: LinearLayout, w: JSONObject, query: String, host: Host) {
        val code = w.getInt("code")
        val today = w.getJSONObject("today")
        val hours = w.getJSONArray("hours").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val days = w.getJSONArray("days").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val temp = w.getInt("temp")
        k.put(body, k.row().apply {
            addView(k.text("$temp\u00b0", 40f, k.ink, true))
            addView(k.column().apply {
                k.put(this, k.text(words(code), 12f, k.ink, true, 1))
                k.put(this, k.text("Feels ${w.getInt("feels")}\u00b0  \u00b7  H ${today.getInt("max")}\u00b0  L ${today.getInt("min")}\u00b0", 10f, k.mute, lines = 1), 4)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
            addView(icon(k, code, w.optInt("day", 1) == 1, 34), LinearLayout.LayoutParams(k.dp(38), k.dp(38)))
        }, 0)
        k.put(body, k.text(advice(temp, w.getInt("feels"), today.getInt("rain"), today.optDouble("uv", 0.0), w.optInt("wind")), 11f, k.accent, true), 8)

        fun hourly(page: LinearLayout) {
            val read = k.text("Slide on the chart to read an hour", 10.5f, k.mute, lines = 1)
            k.put(page, read)
            k.put(page, Plot(k, hours.map { it.getDouble("temp") }, hours.map { it.getString("time") }, false, { "${Math.round(it)}\u00b0" }, tint = SUN) { i ->
                val h = hours[i]
                read.text = "${h.getString("time")}  \u00b7  ${h.getInt("temp")}\u00b0  \u00b7  ${words(h.getInt("code"))}  \u00b7  ${h.optInt("rain")}% rain"
                read.setTextColor(k.ink)
            }, 6, k.dp(96))
            k.put(page, k.row().apply {
                for (i in hours.indices step 4) hours[i].let { h ->
                    addView(k.column().apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        addView(icon(k, h.getInt("code"), h.optInt("day", 1) == 1, 18), LinearLayout.LayoutParams(k.dp(22), k.dp(22)))
                        addView(k.text("${h.getInt("temp")}\u00b0", 11f, k.ink, true))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
            }, 8)
        }

        fun week(page: LinearLayout) {
            val low = days.minOf { it.getInt("min") }
            val span = (days.maxOf { it.getInt("max") } - low).coerceAtLeast(1).toFloat()
            days.forEachIndexed { i, d ->
                val more = k.text("Rain ${d.getInt("rain")}%  \u00b7  UV ${Math.round(d.optDouble("uv", 0.0))}  \u00b7  Sun ${d.optString("sunrise")} to ${d.optString("sunset")}", 10f, k.mute, lines = 2)
                    .apply { visibility = if (i == 1 && query.contains(Regex("(?i)\\b(tomorrow|kal)\\b"))) View.VISIBLE else View.GONE }
                k.put(page, k.row().apply {
                    addView(k.text(d.optString("name"), 11f, k.ink, i == 0, 1), LinearLayout.LayoutParams(k.dp(52), -2))
                    addView(icon(k, d.optInt("code", 3), true, 16), LinearLayout.LayoutParams(k.dp(22), k.dp(22)).apply { marginEnd = k.dp(6) })
                    addView(k.text("${d.getInt("min")}\u00b0", 10.5f, k.mute), LinearLayout.LayoutParams(k.dp(28), -2))
                    // the bar sits where this day's low and high fall within the week
                    addView(k.row().apply {
                        background = k.round(k.soft, 4)
                        val from = (d.getInt("min") - low) / span
                        val size = ((d.getInt("max") - d.getInt("min")) / span).coerceAtLeast(0.06f)
                        addView(View(k.c), LinearLayout.LayoutParams(0, k.dp(6), from))
                        addView(View(k.c).apply { background = k.round(k.accent, 4) }, LinearLayout.LayoutParams(0, k.dp(6), size))
                        addView(View(k.c), LinearLayout.LayoutParams(0, k.dp(6), (1f - from - size).coerceAtLeast(0f)))
                    }, LinearLayout.LayoutParams(0, k.dp(6), 1f))
                    addView(k.text("${d.getInt("max")}\u00b0", 11f, k.ink, true).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(k.dp(32), -2))
                    setPadding(0, k.dp(3), 0, k.dp(3))
                    setOnClickListener { more.visibility = if (more.visibility == View.VISIBLE) View.GONE else View.VISIBLE; host.keep(30) }
                }, 6)
                k.put(page, more, 2)
            }
        }

        fun rain(page: LinearLayout) {
            val read = k.text("Chance of rain, next 24 hours", 10.5f, k.mute, lines = 1)
            k.put(page, read)
            k.put(page, Plot(k, hours.map { it.optDouble("rain", 0.0) }, hours.map { it.getString("time") }, true, { "${Math.round(it)}%" }, 0.0, 100.0, WATER) { i ->
                read.text = "${hours[i].getString("time")}  \u00b7  ${hours[i].optInt("rain")}% chance of rain"; read.setTextColor(k.ink)
            }, 6, k.dp(96))
            val wet = hours.maxByOrNull { it.optInt("rain") }!!
            val dry = hours.indexOfFirst { it.optInt("rain") >= 40 }
            k.put(page, k.tiles(listOf(
                "${wet.optInt("rain")}%" to "Peak at ${wet.getString("time")}",
                (if (dry < 0) "All day" else if (dry == 0) "Now" else hours[dry].getString("time")) to (if (dry < 0) "Stays mostly dry" else "Rain likely from"),
            )), 8)
        }

        fun details(page: LinearLayout) {
            val rise = today.optString("sunrise")
            val set = today.optString("sunset")
            val now = minutes(w.optString("now"))
            val a = minutes(rise)
            val b = minutes(set)
            if (now != null && a != null && b != null && b > a) k.put(page, SunArc(k, (now - a).toFloat() / (b - a), rise, set), 0, k.dp(86))
            k.put(page, k.tiles(listOf("${w.optInt("humidity")}%" to "Humidity", "${w.optInt("wind")} km/h" to "Wind")), 8)
            val uv = today.optDouble("uv", 0.0)
            k.put(page, k.tiles(listOf("${Math.round(uv)}" to "UV index, " + if (uv >= 8) "very high" else if (uv >= 6) "high" else if (uv >= 3) "moderate" else "low",
                "${today.getInt("rain")}%" to "Rain today")), 5)
        }

        val tabs = Tabs(k, body, listOf(
            Tabs.Item("hours", "24 hours", "hourly|hours|24 hours|graph|chart|temperature", ::hourly),
            Tabs.Item("week", "7 days", "week|weekly|7 days|forecast|tomorrow", ::week),
            Tabs.Item("rain", "Rain", "rain|rain chance|rain graph|baarish", ::rain),
            Tabs.Item("details", "Sun & air", "details|sun|sunrise|sunset|wind|humidity|uv", ::details),
        ), Facts.wanted(query))
        CardCommands.bind(body) { said -> tabs.command(said)?.also { host.keep(30) } }
        k.put(body, k.text("Open-Meteo.com", 8.5f, k.mute).apply { setOnClickListener { host.open("https://open-meteo.com") } }, 10)
    }
}
