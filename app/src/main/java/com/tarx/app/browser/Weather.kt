package com.tarx.app.browser

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Live weather from Open-Meteo (free for non-commercial use, needs the credit shown on the card). */
object Weather {
    private val ASK = Regex("(?i)\\b(weather|temperature|mausam|taapman|tapman|will it rain|going to rain|rain forecast|baa?rish hogi)\\b|\u092e\u094c\u0938\u092e|\u0924\u093e\u092a\u092e\u093e\u0928")
    private val FILLER = Regex("(?i)\\b(weather|temperature|mausam|taapman|tapman|forecast|report|today|todays|tonight|now|current|currently|aaj|abhi|kal|tomorrow|what|whats|is|the|in|at|of|for|ka|ki|ke|kya|hai|kaisa|kaisi|batao|bata|dikhao|show|tell|me|how|like|my|mera|meri|mere|yahan|yaha|idhar|here|location|near|area|rain|raining|rainfall|baarish|barish|hogi|will|it|going|to|umbrella|week|weekly|this|next|days?|7|hourly|hours|graph|chart|sunrise|sunset|uv|humidity|wind|rahega|rahegi|rahe|raha|rahi|rha|rhi|hoga|hogi|ho|please|pls|bhai|yaar|tarx|current|me|mein|mai|pe|par|wala|wali|se|sa|si|can|you|give|check|outside|bahar|degree|degrees|jagah|city|shehar|apna|apne|hamare|humare|jara|zara|do|dena|batado|btao|bta|dikha|how's)\\b|'s\\b|[?.!,]")

    private fun read(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 2500; c.readTimeout = 2500
        return try { JSONObject(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
    }

    fun look(code: Int): Pair<String, String> = when (code) {
        0 -> "\u2600\ufe0f" to "Saaf aasman"
        1, 2 -> "\u26c5" to "Thode baadal"
        3 -> "\u2601\ufe0f" to "Baadal"
        45, 48 -> "\ud83c\udf2b\ufe0f" to "Dhundh"
        in 51..67, in 80..82 -> "\ud83c\udf27\ufe0f" to "Baarish"
        in 71..77, 85, 86 -> "\u2744\ufe0f" to "Barf"
        in 95..99 -> "\u26c8\ufe0f" to "Toofan"
        else -> "\ud83c\udf21\ufe0f" to "Mausam"
    }

    /** Null when this is not a weather question about a named place, or the service fails: normal search then runs. */
    /** True for a weather question that names no place: the phone's location is needed. */
    fun needsLocation(q: String) = ASK.containsMatchIn(q) && q.replace(FILLER, " ").isBlank()

    /** The phone's approximate position, or null when not allowed, switched off or too slow. */
    suspend fun here(c: Context): Location? {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val lm = c.getSystemService(LocationManager::class.java)
            val last = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
            if (last != null && System.currentTimeMillis() - last.time < 3_600_000L) last
            else if (Build.VERSION.SDK_INT >= 30) listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                .filter { it in lm.getProviders(true) }.firstNotNullOfOrNull { provider ->
                    runCatching { withTimeoutOrNull(4_000L) {
                        suspendCancellableCoroutine<Location?> { cont ->
                            lm.getCurrentLocation(provider, null, c.mainExecutor) { if (cont.isActive) cont.resume(it) }
                        }
                    } }.getOrNull()
                } ?: last
            else last
        }.getOrNull()
    }

    fun find(q: String, at: Location? = null): JSONObject? = runCatching {
        if (!ASK.containsMatchIn(q)) return@runCatching null
        val name = q.replace(FILLER, " ").replace(Regex("\\s+"), " ").trim()
        if (name.isEmpty() && at == null) return@runCatching null
        val place = if (name.isEmpty()) JSONObject().put("latitude", at!!.latitude).put("longitude", at.longitude).put("name", "Your location")
            else read("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(name, "UTF-8")).getJSONArray("results").getJSONObject(0)
        val d = read("https://api.open-meteo.com/v1/forecast?latitude=" + place.getDouble("latitude") + "&longitude=" + place.getDouble("longitude") +
            "&current=temperature_2m,apparent_temperature,weather_code,is_day,relative_humidity_2m,wind_speed_10m&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max&forecast_days=7&timezone=auto")
        val now = d.getJSONObject("current")
        val hourly = d.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val start = (0 until times.length()).firstOrNull { times.getString(it).take(13) > now.getString("time").take(13) } ?: 0
        val hours = JSONArray()
        for (i in start until minOf(start + 24, times.length())) hours.put(JSONObject()
            .put("time", times.getString(i).substring(11, 16))
            .put("temp", hourly.getJSONArray("temperature_2m").getDouble(i).roundToInt())
            .put("code", hourly.getJSONArray("weather_code").getInt(i))
            .put("day", hourly.getJSONArray("is_day").optInt(i, 1))
            .put("rain", hourly.optJSONArray("precipitation_probability")?.optInt(i) ?: 0))
        val daily = d.getJSONObject("daily")
        fun day(i: Int) = JSONObject()
            .put("max", daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt())
            .put("min", daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt())
            .put("rain", daily.getJSONArray("precipitation_probability_max").optInt(i))
            .put("code", daily.getJSONArray("weather_code").optInt(i, 3))
            .put("uv", daily.optJSONArray("uv_index_max")?.optDouble(i, 0.0) ?: 0.0)
            .put("sunrise", daily.optJSONArray("sunrise")?.optString(i).orEmpty().substringAfter('T'))
            .put("sunset", daily.optJSONArray("sunset")?.optString(i).orEmpty().substringAfter('T'))
            .put("name", if (i == 0) "Today" else runCatching {
                java.text.SimpleDateFormat("EEE d", java.util.Locale.US).format(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(daily.getJSONArray("time").getString(i))!!)
            }.getOrDefault("Day ${i + 1}"))
        val days = JSONArray()
        for (i in 0 until daily.getJSONArray("time").length()) days.put(day(i))
        JSONObject().put("place", listOf(place.getString("name"), place.optString("country")).filter { it.isNotEmpty() }.joinToString(", "))
            .put("temp", now.getDouble("temperature_2m").roundToInt())
            .put("feels", now.getDouble("apparent_temperature").roundToInt())
            .put("code", now.getInt("weather_code"))
            .put("day", now.optInt("is_day", 1))
            .put("humidity", now.optInt("relative_humidity_2m"))
            .put("wind", now.optDouble("wind_speed_10m", 0.0).roundToInt())
            .put("hours", hours).put("days", days).put("today", day(0)).put("tomorrow", day(1))
            .put("now", now.getString("time").substringAfter('T'))
    }.getOrNull()
}
