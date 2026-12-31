package com.tarx.app.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.tarx.app.TarxApp
import com.tarx.app.data.AppDef
import org.json.JSONArray
import org.json.JSONObject

/** Taught deep links held in memory, and the bridge from [HotLinkRules] to something that can be fired. */
object HotLinks {
    @Volatile private var cache: List<TaughtLink>? = null
    private fun file(c: Context) = java.io.File(c.filesDir, "tarx_links.json")

    fun all(c: Context): List<TaughtLink> = cache ?: synchronized(this) {
        cache ?: runCatching {
            val a = JSONArray(file(c).readText())
            List(a.length()) { a.getJSONObject(it).let { o -> TaughtLink(o.getString("name"), o.getString("url"), o.optString("pkg")) } }
        }.getOrDefault(emptyList()).also { cache = it }
    }

    private fun write(c: Context, list: List<TaughtLink>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("url", it.url).put("pkg", it.pkg)) }
        com.tarx.app.data.writeSafe(file(c), a.toString())
        cache = list
    }

    /** Returns the link as stored, or null when it is not one that may be saved. */
    @Synchronized fun save(c: Context, name: String, url: String, pkg: String = ""): TaughtLink? {
        val n = name.trim().trim('.', '"')
        val u = HotLinkRules.clean(url) ?: return null
        if (n.isEmpty()) return null
        val t = TaughtLink(n, u, pkg.trim())
        write(c, all(c).filter { !it.name.equals(n, true) } + t)
        return t
    }

    @Synchronized fun forget(c: Context, name: String): Boolean {
        val list = all(c)
        val left = list.filter { !it.name.equals(name.trim(), true) }
        if (left.size == list.size) return false
        write(c, left)
        return true
    }

    private fun digits(c: Context, who: String, telegram: Boolean): String? {
        val book = ContactBook.findLabel(c, who)?.let { BookContact(it.name, it.number) }
            ?: ContactBook.findContact(c, who)
            ?: run {
                val people = TarxApp.get(c).repo.people()   // from memory, never blocks
                val k = who.lowercase()
                val exact = people.filter { it.name.trim().lowercase() == k }
                val found = exact.ifEmpty { people.filter { it.name.trim().lowercase().substringBefore(' ') == k } }
                found.singleOrNull()?.let { BookContact(it.name, it.number) }
            } ?: return null
        return if (telegram) ContactBook.tgDigits(book, ContactBook.cc(c)) else ContactBook.waDigits(book, ContactBook.cc(c))
    }

    /** The phrase as a launchable entry for [InstantControls.launch], or null. */
    fun find(c: Context, said: String): AppDef? {
        val hit = HotLinkRules.resolve(said, all(c), { who, tg -> digits(c, who, tg) }) { c.packageManager.getLaunchIntentForPackage(it) != null }
            ?: return null
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(hit.url))
        if (hit.pkg.isNotBlank()) i.setPackage(hit.pkg)
        return AppDef(AppShortcuts.PREFIX + i.toUri(Intent.URI_INTENT_SCHEME), hit.label)
    }

    /** Prompt text: take the fastest route, and the links the user taught. */
    fun note(c: Context): String {
        val sb = StringBuilder("\n\nFASTEST ROUTE FIRST, for every task: (1) a tool that does it directly (call, message, alarm, system control, files), " +
            "(2) open_url with a deep link or the app's own URL (also wa.me, tg://resolve, mailto:, tel:, google.navigation:q=, search URLs), " +
            "(3) launch_app, (4) screen taps only for what is left. When the user teaches a link, call save_link; to drop one, forget_link.\n")
        val links = all(c)
        if (links.isNotEmpty()) {
            sb.append("Links the user taught (open with open_url; {q} = the search words):\n")
            links.take(60).forEach { sb.append("- \"${it.name}\" = ${it.url}${if (it.pkg.isNotBlank()) " (packageName ${it.pkg})" else ""}\n") }
        }
        return sb.toString()
    }
}
