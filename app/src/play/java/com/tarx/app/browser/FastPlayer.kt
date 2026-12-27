package com.tarx.app.browser

import android.content.Context

/** The Play build has no native stream player: every song uses the web player. */
object FastPlayer {
    val active = false
    fun usable() = false
    fun ready(id: String) = false
    fun holding(id: String) = false
    fun warm(ctx: Context) {}
    fun prepare(ctx: Context, id: String) {}
    suspend fun play(ctx: Context, id: String, wanted: () -> Boolean) = false
    fun control(action: String) {}
    fun stop() {}
    const val available = false
    val playingQuality: String? = null
    var exclusive = false
    var onEnded: (() -> Unit)? = null
    fun status(done: (String, Long, Long, Boolean) -> Unit) {}
    fun seek(ms: Long) {}
    fun quality(value: Int) {}
    fun youtubeQuality(ctx: Context) {}
    fun saavnId(query: String) = query
    suspend fun findSaavn(ctx: Context, query: String): String? = null
    fun saavnInfo(id: String): Triple<String, String, String>? = null
    fun saavnMore(id: String): List<String> = emptyList()
}
