package com.tarx.app.browser

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.URL
import org.json.JSONObject

/** The redesigned answer and weather cards. */
class CardUi(
    private val c: Context, private val ink: Int, private val mute: Int, private val pill: Int,
    private val open: (String) -> Unit, private val keep: () -> Unit,
) {
    companion object {
        /** Rows slide up one after another. */
        fun stagger(group: ViewGroup) {
            val step = group.resources.displayMetrics.density * 10
            for (i in 0 until group.childCount) group.getChildAt(i).apply {
                val end = alpha
                alpha = 0f; translationY = step
                animate().alpha(end).translationY(0f).setStartDelay(minOf(i, 8) * 45L).setDuration(260L).start()
            }
        }
    }

    private val theme = PlayerService.nowSong?.accent
        ?: runCatching { Color.parseColor(com.tarx.app.TarxApp.get(c).latestPrefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
    /** The accent, lifted or deepened so it reads on the card. */
    private val highlight = androidx.core.graphics.ColorUtils.blendARGB(theme, if (Color.luminance(ink) > 0.5f) Color.WHITE else Color.BLACK, 0.35f)
    private fun deep(by: Float) = androidx.core.graphics.ColorUtils.blendARGB(theme, Color.BLACK, by)

    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(com.tarx.app.executor.cornerFor(c, r)).toFloat() }
    private fun gradient(from: String, to: String) = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(deep(0.35f), deep(0.7f))).apply { cornerRadius = dp(com.tarx.app.executor.cornerFor(c, 18)).toFloat() }

    private fun text(s: String, size: Float, color: Int = ink, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = maxOf(8.5f, size * 0.85f); setTextColor(color); includeFontPadding = false
        if (bold) typeface = Typeface.DEFAULT_BOLD
        setLineSpacing(0f, 1.18f)
    }

    private fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.put(v: View, height: Int = -2, gap: Int = 7) =
        addView(v, LinearLayout.LayoutParams(-1, height).apply { bottomMargin = dp(gap) })

    private fun hero(from: String, to: String) = column().apply {
        background = gradient(from, to); setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun picture(src: String) = ImageView(c).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP; background = round(pill, 16); clipToOutline = true
        val view = this
        if (src.startsWith("https://")) Thread {
            val bmp = runCatching {
                URL(src).openConnection().apply {
                    connectTimeout = 4000; readTimeout = 4000; setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
                }.getInputStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            view.post { if (bmp != null) { view.alpha = 0f; view.setImageBitmap(bmp); view.animate().alpha(1f).setDuration(300L).start() } }
        }.start()
    }

    private fun look(kind: String): Pair<String, String> = when (kind) {
        "calc" -> "CALCULATOR" to "#A5B4FC"
        "currency" -> "CURRENCY" to "#4ADE80"
        "news" -> "NEWS" to "#F87171"
        "price" -> "PRICE" to "#FBBF24"
        "compare" -> "COMPARE" to "#C4B5FD"
        "steps" -> "STEPS" to "#FB923C"
        "video" -> "VIDEO" to "#F472B6"
        "about" -> "ABOUT" to "#67E8F9"
        else -> "TARX" to "#A5B4FC"
    }

    fun special(info: LinearLayout, k: JSONObject) {
        val kind = k.getString("kind")
        if (kind == "train" || kind == "trains") {
            info.addView(ScrollView(c).apply { addView(TrainCard.view(c, k, ink, mute, pill, keep)); isVerticalScrollBarEnabled = false },
                LinearLayout.LayoutParams(-1, -1))
            return
        }
        val (name, hex) = look(kind)
        val tone = highlight
        val list = column()
        info.addView(ScrollView(c).apply { addView(list); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, -1))
        val rows = k.getJSONArray("rows").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        list.put(text(name, 9.5f, tone, true).apply { letterSpacing = 0.1f }, gap = 4)
        if (k.has("big")) list.put(hero("#3B3F99", "#1D1F4D").apply {
            addView(text(k.getString("title"), 12f, Color.parseColor("#C7CBF5")))
            addView(text(k.getString("big"), 32f, Color.WHITE, true).apply { setPadding(0, dp(6), 0, 0) })
        }) else list.put(text(k.getString("title"), 15f, ink, true))
        if (k.has("play")) list.put(FrameLayout(c).apply {
            addView(picture(k.optString("image")), -1, -1)
            addView(text("\u25b6", 20f, Color.WHITE).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#E6EC4899")) }
            }, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
            setOnClickListener { open(k.getString("play")) }
        }, dp(140))
        else if (k.optString("image").startsWith("https://")) list.put(picture(k.getString("image")), dp(120))
        if (kind == "compare") list.put(LinearLayout(c).apply {
            rows.forEach { r ->
                addView(column().apply {
                    setPadding(dp(7), dp(7), dp(7), dp(9)); background = round(pill, 14)
                    put(picture(r.optString("image")), dp(72))
                    put(text(r.getString("top"), 12f, tone, true), gap = 3)
                    put(text(r.getString("body"), 11f), gap = 0)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
            }
        }) else {
            var done = 0
            val count = text("0 of ${rows.size} done", 10f, mute)
            if (kind == "steps") list.put(count, gap = 5)
            fun amount(r: JSONObject) = r.getString("body").filter { it.isDigit() }.toLongOrNull() ?: Long.MAX_VALUE
            val lowest = if (kind == "price") rows.minOfOrNull { amount(it) } else null
            rows.forEachIndexed { n, r ->
                val best = kind == "price" && rows.size > 1 && amount(r) == lowest
                val badge = text(if (kind == "steps" || kind == "news") "${n + 1}" else "", 11f, tone, true).apply {
                    gravity = Gravity.CENTER; background = round(Color.argb(40, Color.red(tone), Color.green(tone), Color.blue(tone)), 11)
                }
                val words = column()
                words.put(text(r.getString("top") + if (best) "  \u2022  LOWEST" else "", 10f, if (best) Color.parseColor("#4ADE80") else tone), gap = 3)
                val body = text(r.getString("body"), if (kind == "price") 19f else 12f, ink, kind == "price")
                words.put(body, gap = 0)
                list.put(LinearLayout(c).apply {
                    setPadding(dp(10), dp(9), dp(10), dp(10)); background = round(pill, 14)
                    if (badge.text.isNotEmpty()) addView(badge, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(9) })
                    addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                    if (kind == "steps") setOnClickListener {
                        keep(); isSelected = !isSelected
                        done += if (isSelected) 1 else -1
                        badge.text = if (isSelected) "\u2713" else "${n + 1}"
                        words.alpha = if (isSelected) 0.45f else 1f
                        count.text = "$done of ${rows.size} done"
                    } else if (r.optString("url").startsWith("http")) setOnClickListener { open(r.getString("url")) }
                })
            }
        }
        k.optString("note").takeIf { it.isNotBlank() }?.let { note ->
            list.put(text(note, 9.5f, mute).apply { if (kind == "currency") setOnClickListener { open("https://www.exchangerate-api.com") } })
        }
        stagger(list)
    }

    private fun photo(src: String) = picture(src).apply {
        if (src.startsWith("data:")) runCatching {
            val bytes = android.util.Base64.decode(src.substringAfter(","), android.util.Base64.DEFAULT)
            setImageBitmap(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        }
    }

    /** Glance, Sources and Photos, with every follow-up action visible. */
    fun research(info: LinearLayout, d: JSONObject, again: (String) -> Unit) {
        fun list(key: String) = d.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        val query = d.optString("query")
        val results = list("results")
        val facts = list("facts")
        val images = d.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        fun host(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")
        fun sentences(t: String) = t.replace('\n', ' ').split(Regex("(?<=[.!?\u0964])\\s+")).map { it.trim() }.filter { it.length > 25 }
        fun summary() = query + "\n\n\u2022 " + (facts.map { it.optString("text") }.ifEmpty { results.take(3).map { it.optString("snippet") } })
            .joinToString("\n\u2022 ") + "\n\n" + results.take(3).joinToString("\n") { it.optString("url") }
        val accent = highlight
        val content = column()
        val scroll = ScrollView(c).apply { addView(content); isVerticalScrollBarEnabled = false }
        val tabs = ArrayList<TextView>()

        fun source(n: Int, r: JSONObject) = LinearLayout(c).apply {
            setPadding(dp(10), dp(9), dp(10), dp(10)); background = round(pill, 14); gravity = Gravity.CENTER_VERTICAL
            addView(text("${n + 1}", 11f, accent, true), LinearLayout.LayoutParams(dp(20), -2))
            addView(column().apply {
                put(text(r.optString("title"), 11.5f, ink, true).apply { maxLines = 2 }, gap = 3)
                put(text(host(r.optString("url")), 9.5f, accent), gap = 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("\u203a", 18f, mute))
            setOnClickListener { open(r.optString("url")) }
        }

        fun show(tab: Int) {
            content.removeAllViews(); scroll.scrollTo(0, 0)
            tabs.forEachIndexed { i, t -> t.background = if (i == tab) round(deep(0.3f), 12) else null }
            if (tab == 0) {
                content.put(android.widget.FrameLayout(c).apply {
                    background = gradient("#3B3F99", "#1D1F4D"); clipToOutline = true
                    images.firstOrNull()?.let { addView(photo(it), -1, -1) }
                    addView(View(c).apply {
                        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(Color.TRANSPARENT, Color.parseColor("#E6080A18")))
                    }, -1, -1)
                    addView(text(query.replaceFirstChar { it.uppercase() }, 16f, Color.WHITE, true).apply {
                        maxLines = 2; setPadding(dp(12), 0, dp(12), dp(11))
                    }, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                }, dp(130))
                val first = results.firstOrNull()?.optString("snippet").orEmpty()
                val lead = sentences(first).take(2).joinToString(" ").ifBlank { first }.take(240)
                if (lead.isNotBlank()) content.put(column().apply {
                    background = round(pill, 16); setPadding(dp(12), dp(11), dp(12), dp(12))
                    put(text("ANSWER", 9.5f, accent, true).apply { letterSpacing = 0.1f }, gap = 5)
                    put(text(lead, 13f), gap = 0)
                })
                val points = (facts.map { it.optString("text") } + results.drop(1).map { sentences(it.optString("snippet")).firstOrNull().orEmpty().take(180) })
                    .filter { it.isNotBlank() && !lead.contains(it) }.distinct().take(3)
                val tones = listOf("#FBBF24", "#67E8F9", "#C4B5FD")
                points.forEachIndexed { n, words ->
                    val tone = highlight
                    content.put(LinearLayout(c).apply {
                        setPadding(dp(10), dp(9), dp(10), dp(10))
                        background = round(Color.argb(30, Color.red(tone), Color.green(tone), Color.blue(tone)), 14)
                        addView(text("${n + 1}", 12f, tone, true), LinearLayout.LayoutParams(dp(20), -2))
                        addView(text(words, 11.5f), LinearLayout.LayoutParams(0, -2, 1f))
                    })
                }
            } else if (tab == 1) {
                results.forEachIndexed { n, r -> content.put(source(n, r)) }
            } else {
                images.chunked(2).forEach { pair ->
                    content.put(LinearLayout(c).apply {
                        pair.forEach { addView(photo(it), LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(5) }) }
                    }, dp(100), 5)
                }
            }
            stagger(content)
        }

        val bar = LinearLayout(c).apply { background = round(pill, 14); setPadding(dp(3), dp(3), dp(3), dp(3)) }
        listOf("Glance", "Sources ${results.size}", "Photos ${images.size}").forEachIndexed { i, name ->
            val tab = text(name, 11f).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7)); setOnClickListener { keep(); show(i) } }
            tabs += tab
            bar.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
        }
        fun action(name: String, tap: (TextView) -> Unit) = text(name, 10.5f).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)); background = round(pill, 12)
            setOnClickListener { keep(); tap(this) }
        }
        fun line(items: List<TextView>) = LinearLayout(c).apply {
            items.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(4) }) }
        }
        info.addView(bar, LinearLayout.LayoutParams(-1, -2))
        info.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(7); bottomMargin = dp(7) })
        info.addView(line(listOf(
            action("Dig deeper") { again("$query explained in detail") },
            action("Latest") { again("$query latest news") },
            action("Compare") { again("$query vs alternatives comparison") },
        )), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        info.addView(line(listOf(
            action("Copy") {
                c.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Tarx", summary()))
                it.text = "Copied"
            },
            action("Share") {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, summary())
                c.startActivity(android.content.Intent.createChooser(send, "Share").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            },
        )), LinearLayout.LayoutParams(-1, -2))
        show(0)
    }

    fun weather(info: LinearLayout, w: JSONObject) {
        val code = w.getInt("code")
        val (icon, words) = Weather.look(code)
        val colors = when (code) {
            0, 1, 2 -> "#2563EB" to "#38BDF8"
            in 51..67, in 80..82, in 95..99 -> "#1E3A5F" to "#475569"
            else -> "#475569" to "#64748B"
        }
        val list = column()
        info.addView(ScrollView(c).apply { addView(list); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, -1))
        list.put(hero(colors.first, colors.second).apply {
            addView(text(w.getString("place"), 11.5f, Color.WHITE))
            addView(text("${w.getInt("temp")}\u00b0  $icon", 40f, Color.WHITE, true).apply { setPadding(0, dp(5), 0, dp(3)) })
            addView(text("$words \u2022 mehsoos ${w.getInt("feels")}\u00b0", 12f, Color.WHITE))
        })
        val hours = w.getJSONArray("hours")
        list.put(LinearLayout(c).apply {
            background = round(pill, 14); setPadding(0, dp(9), 0, dp(9))
            for (i in 0 until hours.length()) {
                val h = hours.getJSONObject(i)
                addView(text("${h.getString("time")}\n${Weather.look(h.getInt("code")).first}\n${h.getInt("temp")}\u00b0", 11f).apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        })
        list.put(LinearLayout(c).apply {
            listOf("Aaj" to "today", "Kal" to "tomorrow").forEach { (day, key) ->
                val d = w.getJSONObject(key)
                addView(column().apply {
                    background = round(pill, 14); setPadding(dp(10), dp(8), dp(10), dp(9))
                    put(text(day, 10f, mute), gap = 3)
                    put(text("${d.getInt("max")}\u00b0 / ${d.getInt("min")}\u00b0", 14f, ink, true), gap = 3)
                    put(text("\u2614 ${d.getInt("rain")}%", 11f, Color.parseColor("#67E8F9")), gap = 0)
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(5) })
            }
        })
        list.put(text("Weather data by Open-Meteo.com", 9.5f, mute).apply { setOnClickListener { open("https://open-meteo.com") } })
        stagger(list)
    }
}
