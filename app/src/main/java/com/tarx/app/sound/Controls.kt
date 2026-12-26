package com.tarx.app.sound

import com.tarx.app.TarxApp
import com.tarx.app.assistant.InstantControls
import org.json.JSONObject

/** The user's own control words (the Instant controls list): what they say, and what it runs. */
object Controls {
    fun mine(a: TarxApp): List<Pair<String, String>> = runCatching {
        val list = JSONObject(InstantControls.json(a, a.repo.appsNow(), a.repo.actionsNow()).toString()).getJSONArray("list")
        (0 until list.length()).map { list.getJSONObject(it) }.filter { it.optBoolean("on") && it.optBoolean("ok") }.flatMap { r ->
            val run = r.getString("run")
            (r.optString("say").split(',') + r.optString("name")).map { it.trim() }.filter { it.isNotEmpty() }.map { it to run }
        }
    }.getOrDefault(emptyList())
}
