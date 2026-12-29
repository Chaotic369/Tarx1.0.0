package com.tarx.app.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.tarx.app.TarxApp
import com.tarx.app.executor.FileManagerOverlay
import com.tarx.app.executor.FileTools
import com.tarx.app.executor.OverlayManager
import com.tarx.app.executor.TarxAccessibilityService
import com.tarx.app.gemini.FnCall
import com.tarx.app.gemini.GeminiException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.json.JSONObject
import java.io.File
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs

// Split out of LocalLive.kt.

// ---------------------------------------------------------------- Instant Live mode switching & Tarx settings
internal suspend fun LocalLive.tryTimerOrBlackoutCommand(norm: String): Boolean {
    suspend fun runTimer(op: String, sec: Long = 0L, lbl: String = ""): Boolean {
        val (_, note) = live.runLocalTool("tarx_timer", buildJsonObject {
            put("op", op)
            if (sec > 0L) put("seconds", sec.toString())
            if (lbl.isNotBlank()) put("label", lbl)
        })
        val clean = note.replace(Regex("^(VERIFIED|UNCONFIRMED|FAILED|ALREADY):\\s*"), "")
        Log.i(LocalLive.TAG, "Fast-path tarx_timer($op, sec=$sec, lbl='$lbl'): $clean")
        say(clean)
        return true
    }

    // 1. Blackout / Black mode OFF
    if (Regex("\\b(exit|close|stop|leave|turn off|disable|end|quit)\\b.*\\b(black\\s*out|black\\s*mode)\\b").containsMatchIn(norm) ||
        Regex("\\b(black\\s*out|black\\s*mode)\\s+(off|stop|close|band)\\b").containsMatchIn(norm) || (com.tarx.app.executor.BlackoutOverlay.black && Regex("\\b(normal\\s+mode|exit\\s+black|back\\s+to\\s+normal)\\b").containsMatchIn(norm))) {
        return runTimer("blackout_off")
    }

    // 1b. Blackout theme toggle (white / black)
    val inBlk = com.tarx.app.executor.BlackoutOverlay.black
    val wholeTheme = Regex("\\btheme\\b").containsMatchIn(norm) && !Regex("\\bblack\\s*(out|mode)\\b").containsMatchIn(norm)   // "change theme to white" is overlay + blackout + app, even while blackout is on
    if (!wholeTheme && (Regex("\\b(black\\s*out|black\\s*mode)\\b").containsMatchIn(norm) || inBlk)) {
        if (Regex("\\b(white|light)\\b").containsMatchIn(norm) && Regex("\\b(black\\s*out|make|set|switch|change|turn|theme|mode|screen)\\b").containsMatchIn(norm)) {
            return runTimer("blackout_white")
        }
        if (Regex("\\b(dark|black)\\b").containsMatchIn(norm) && Regex("\\b(make|set|switch|change|turn)\\b").containsMatchIn(norm) &&
            (Regex("\\b(black\\s*out|theme|screen)\\b").containsMatchIn(norm) || inBlk)) {
            return runTimer("blackout_black")
        }
    }

    // 2. Blackout / overlay item controls: solo timer, keep-only, hide/show everything, and per-module/sub-element toggles
    fun extractBlackoutModules(src: String): LinkedHashSet<String> {
        val out = LinkedHashSet<String>()
        var rem = " $src "
        fun take(rx: Regex, vararg keys: String) {
            if (rx.containsMatchIn(rem)) {
                keys.forEach { out.add(it) }
                rem = rx.replace(rem, " ")
            }
        }
        // Specific task header sub-parts first so they don't collapse into whole 'notes' or 'hud'
        take(Regex("\\b(?:both\\s+)?(?:the\\s+)?(?:(?:tasks?|to\\s*dos?|notes?|checklist)\\s+)?(?:list\\s+)?(?:name|title|heading|header)\\s*(?:and|&|\\+)\\s*(?:the\\s+)?(?:(?:tasks?|to\\s*dos?|notes?)\\s+)?(?:list\\s+)?date\\b"), "task_title", "task_date")
        take(Regex("\\b(?:both\\s+)?(?:the\\s+)?(?:(?:tasks?|to\\s*dos?|notes?|checklist)\\s+)?(?:list\\s+)?date\\s*(?:and|&|\\+)\\s*(?:the\\s+)?(?:(?:tasks?|to\\s*dos?|notes?)\\s+)?(?:list\\s+)?(?:name|title|heading|header)\\b"), "task_title", "task_date")
        take(Regex("\\b(?:the\\s+)?(?:tasks?|to\\s*dos?|notes?|checklist)\\s+(?:list\\s+)?(?:header|top)\\b"), "task_title", "task_date")
        take(Regex("\\b(?:the\\s+)?(?:(?:tasks?|to\\s*dos?|notes?|checklist)\\s+(?:list\\s+)?(?:name|title|heading)|list\\s+(?:name|title)|my\\s+everyday(?:\\s+(?:title|name|heading))?)\\b"), "task_title")
        take(Regex("\\b(?:the\\s+)?(?:tasks?|to\\s*dos?|notes?|checklist)\\s+(?:list\\s+)?date\\b"), "task_date")
        // Individual device-info tiles before whole stats card
        take(Regex("\\b(?:screen\\s*time|screentime)(?:\\s+(?:tile|card|info|stat|stats))?\\b"), "screentime")
        take(Regex("\\b(?:battery)(?:\\s+(?:tile|card|info|stat|stats|bar|level))?\\b"), "battery")
        take(Regex("\\b(?:storage)(?:\\s+(?:tile|card|info|stat|stats|bar))?\\b"), "storage")
        take(Regex("\\b(?:ram|memory)(?:\\s+(?:tile|card|info|stat|stats|bar))?\\b"), "ram")
        // Whole cards & top-level modules
        take(Regex("\\b(?:(?:device|system|phone|hardware)\\s+(?:info(?:rmation)?|stats?|status|card|view|module|model)|stats?\\s+(?:card|view|module|model)|info\\s+(?:card|view)|stats?)\\b"), "stats")
        take(Regex("\\b(?:(?:tasks?|to\\s*dos?|notes?|checklist)\\s+(?:view|card|list|panel|widget|module|model|section|box)|notes?|to\\s*dos?|tasks?|checklist)\\b"), "notes")
        take(Regex("\\b(?:(?:music|media|song)\\s+(?:card|player|bar|view|widget|module|model|panel)|now\\s+playing|music|media|player|song)\\b"), "music")
        take(Regex("\\b(?:(?:ai|tarx|tars|particle)\\s+)?orb(?:\\s+(?:overlay|view|widget|module|model))?\\b"), "orb")
        take(Regex("\\b(?:captions?|transcript(?:ion)?s?|subtitles?)(?:\\s+(?:view|box|module|model))?\\b"), "caption")
        take(Regex("\\b(?:timer|countdown|stopwatch)(?:\\s+(?:view|card|widget|overlay|module|model))?\\b"), "timer")
        take(Regex("\\b(?:clock|hud|top\\s+clock|time\\s+display)\\b"), "hud")
        take(Regex("\\b(?:date)\\b"), "task_date")
        return out
    }

    if (Regex("\\b(solo\\s+(?:the\\s+)?timer|timer\\s+solo|only\\s+show\\s+(?:the\\s+)?timer|show\\s+only\\s+(?:the\\s+)?timer|timer\\s+only|focus\\s+(?:on\\s+)?(?:the\\s+)?timer)\\b").containsMatchIn(norm) ||
        (inBlk && Regex("\\b(hide|remove|fade\\s+out)\\s+(?:everything|all)\\s+else\\b").containsMatchIn(norm))) {
        return runTimer("solo_timer")
    }

    val blkContext = inBlk || norm.contains("blackout") || norm.contains("black mode")
    if (blkContext) {
        // "remove everything except X", "hide all except X and Y"
        val exceptMatch = Regex("\\b(?:hide|remove|clear)\\s+(?:everything|all(?:\\s+(?:items|cards|modules|models|widgets))?)\\s+(?:except|but|other\\s+than)\\s+(.+)$").find(norm)
        if (exceptMatch != null) {
            val keepMods = extractBlackoutModules(exceptMatch.groupValues[1])
            if (keepMods.isNotEmpty()) return runTimer("keep_only", lbl = keepMods.joinToString(","))
        }
        // "keep only X and Y", "show only X", "keep X"
        if (Regex("\\b(keep\\s+only|only\\s+keep|show\\s+only|only\\s+show|keep\\s+just|just\\s+keep|just\\s+show)\\b|^keep\\s+").containsMatchIn(norm)) {
            val keepMods = extractBlackoutModules(norm)
            if (keepMods.isNotEmpty()) return runTimer("keep_only", lbl = keepMods.joinToString(","))
        }
        // "remove all", "hide everything", "blank screen"
        if (Regex("\\b(hide|remove|clear)\\s+(?:everything|all(?:\\s+(?:items|cards|modules|models|widgets|views))?|the\\s+screen)\\b|\\bblank\\s+screen\\b").containsMatchIn(norm)) {
            return runTimer("hide_all")
        }
        // "show all", "restore everything", "bring everything back"
        if (Regex("\\b(show\\s+(?:everything|all(?:\\s+(?:items|cards|modules|models|widgets|views))?)|unsolo|exit\\s+solo|bring\\s+(?:everything|all)\\s+back|restore\\s+(?:everything|all|screen)|reset\\s+black\\s*out)\\b").containsMatchIn(norm)) {
            return runTimer("show_all")
        }
        val isSpecificTodoDelete = Regex("\\bremove\\s+(?:the\\s+)?(?:task|to\\s*do|note)\\s+(?!view\\b|card\\b|list\\b|title\\b|name\\b|date\\b|header\\b|panel\\b|widget\\b|box\\b|module\\b|model\\b|from\\b|in\\b|on\\b|and\\b|black\\s*out\\b)[a-z0-9]+").containsMatchIn(norm)
        val wantsHide = !isSpecificTodoDelete && Regex("\\b(hide|remove|dismiss|clear|turn\\s+off|disable|drop)\\b").containsMatchIn(norm)
        val wantsShow = Regex("\\b(show|display|bring\\s+back|restore|turn\\s+on|enable|add\\s+back|unhide)\\b").containsMatchIn(norm)
        if (wantsHide || wantsShow) {
            val mods = extractBlackoutModules(norm)
            if (mods.isNotEmpty()) {
                return runTimer(if (wantsHide) "hide_items" else "show_items", lbl = mods.joinToString(","))
            }
        }
    }
    if (Regex("\\b(show|switch\\s+to|open|display|bring\\s+back)\\s+(?:the\\s+)?(?:ai\\s+|tarx\\s+|tars\\s+|particle\\s+)?orb(?:\\s+overlay)?\\b").containsMatchIn(norm)) {
        return runTimer("show_orb")
    }
    if (Regex("\\b(hide|remove|dismiss|clear)\\s+(?:the\\s+)?(?:ai\\s+|tarx\\s+|tars\\s+|particle\\s+)?orb(?:\\s+overlay)?\\b").containsMatchIn(norm)) {
        return runTimer("hide_orb")
    }
    if (Regex("\\b(show|switch\\s+to|back\\s+to|display|bring\\s+back)\\s+(?:the\\s+)?(?:timer|countdown|stopwatch)(?:\\s+overlay)?\\b").containsMatchIn(norm)) {
        return runTimer("show_timer")
    }

    // 2c. Blackout / Black mode ON
    if (Regex("\\b(black\\s*out|black\\s*mode)\\b").containsMatchIn(norm) &&
        !Regex("\\b(darkness|dim|opacity|glow)\\b").containsMatchIn(norm)) {
        return runTimer("blackout")
    }

    // 2d. Add or subtract time on the running timer: "add 30 seconds", "30 more seconds", "make it a minute longer", "take off 10 seconds"
    val durSec = TimerWords.durationSec(norm)
    if (durSec > 0L) {
        val activeTimer = com.tarx.app.executor.BlackoutOverlay.hasTimer
        TimerWords.adjust(norm, activeTimer)?.let { (op, sec) -> return runTimer(op, sec = sec) }
    }

    // 3. Stop / Cancel / Pause / Resume / Restart timer or stopwatch
    if (Regex("\\b(stop|cancel|close|end|dismiss|delete|clear|remove)\\b.*\\b(timer|countdown|stopwatch)\\b").containsMatchIn(norm)) {
        return runTimer("cancel")
    }
    if (Regex("\\b(pause)\\b.*\\b(timer|countdown|stopwatch)\\b").containsMatchIn(norm)) {
        return runTimer("pause")
    }
    if (Regex("\\b(resume|continue|unpause)\\b.*\\b(timer|countdown|stopwatch)\\b").containsMatchIn(norm)) {
        return runTimer("resume")
    }
    if (Regex("\\b(restart|reset)\\b.*\\b(timer|countdown|stopwatch)\\b").containsMatchIn(norm)) {
        return runTimer("restart")
    }

    // 4. Label timer
    Regex("\\b(?:label|rename|name)\\s+(?:the\\s+)?(?:timer|stopwatch|countdown)\\s+(?:as\\s+|to\\s+)?(.+)$").find(norm)?.let { m ->
        return runTimer("label", lbl = m.groupValues[1].trim())
    }

    // 5. Stopwatch
    if (Regex("\\bstopwatch\\b").containsMatchIn(norm) && !Regex("\\b(stop|cancel|pause|resume|restart)\\b").containsMatchIn(norm)) {
        val lbl = Regex("\\b(?:for|called|named|labeled)\\s+(.+)$").find(norm)?.groupValues?.get(1)?.trim().orEmpty()
        return runTimer("stopwatch", lbl = lbl)
    }

    // 6. Countdown / Timer with duration (hours / minutes / seconds)
    if (Regex("\\b(timer|countdown)\\b").containsMatchIn(norm)) {
        if (durSec > 0L) {
            val lbl = Regex("\\b(?:called|named|labeled)\\s+(.+)$").find(norm)?.groupValues?.get(1)?.trim().orEmpty()
            return runTimer("timer", sec = durSec, lbl = lbl)
        }
    }
    return false
}

internal suspend fun LocalLive.tryTodoCommand(norm: String, rawText: String): Boolean {
    HomeCards.parse(norm)?.let { (key, on) ->
        say(live.handleTarxSetting("set", key, on.toString()))
        return true
    }
    suspend fun runTodo(op: String, title: String = "", list: String = "", time: String = "", target: String = "", day: String = ""): Boolean {
        val (_, note) = live.runLocalTool("tarx_todo", buildJsonObject {
            put("op", op)
            if (title.isNotBlank()) put("title", title)
            if (list.isNotBlank()) put("list", list)
            if (time.isNotBlank()) put("time", time)
            if (target.isNotBlank()) put("target", target)
            if (day.isNotBlank()) put("day", day)
        })
        val clean = note.replace(Regex("^(VERIFIED|UNCONFIRMED|FAILED|ALREADY):\\s*"), "")
        Log.i(LocalLive.TAG, "Fast-path tarx_todo($op, title='$title', list='$list', day='$day', time='$time'): $clean")
        say(clean)
        return true
    }

    fun splitDayAndTime(s: String): Triple<String, String, String> {
        var body = s.trim()
        var tm = ""
        var dy = ""
        Regex("(?i)\\s+(?:at|by)\\s+(\\d{1,2}(?::\\d{2})?\\s*(?:a\\.?m\\.?|p\\.?m\\.?)|\\d{1,2}:\\d{2}|noon|midnight)\\s*$").find(body)?.let { m ->
            tm = m.groupValues[1].trim()
            body = body.substring(0, m.range.first).trim()
        }
        if (tm.isEmpty()) {
            Regex("(?i)\\s+(in\\s+\\d+\\s*(?:minutes?|mins?|hours?|hrs?)|in\\s+the\\s+(?:morning|afternoon|evening)|at\\s+night)\\s*$").find(body)?.let { m ->
                tm = m.groupValues[1].trim()
                body = body.substring(0, m.range.first).trim()
            }
        }
        Regex("(?i)\\s+(?:on\\s+|for\\s+)?(today|tomorrow|tonight|this\\s+weekend|weekend|every\\s*day|daily|next\\s+week|(?:next\\s+|this\\s+)?(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday))\\s*$").find(body)?.let { m ->
            dy = m.groupValues[1].trim()
            body = body.substring(0, m.range.first).trim()
        }
        if (tm.isEmpty()) {
            Regex("(?i)\\s+(?:at|by)\\s+(\\d{1,2}(?::\\d{2})?\\s*(?:a\\.?m\\.?|p\\.?m\\.?)|\\d{1,2}:\\d{2})\\s*$").find(body)?.let { m ->
                tm = m.groupValues[1].trim()
                body = body.substring(0, m.range.first).trim()
            }
        }
        return Triple(body.ifBlank { s.trim() }, dy, tm)
    }

    // 1. Create / delete custom list
    Regex("^(?:create|add|make|new)\\s+(?:a\\s+)?(?:new\\s+)?(?:to\\s*do\\s+|task\\s+)?list\\s+(?:called\\s+|named\\s+)?(.+)$").find(norm)?.let { m ->
        return runTodo("add_list", list = m.groupValues[1].trim())
    }
    Regex("^(?:delete|remove)\\s+(?:the\\s+)?(.+?)\\s+list$").find(norm)?.let { m ->
        return runTodo("delete_list", list = m.groupValues[1].trim())
    }

    // 2. Clear completed tasks
    if (Regex("\\b(clear|delete|remove)\\b.*\\b(completed|done|finished)\\s+(?:to\\s*dos?|tasks?|plans?)").containsMatchIn(norm)) {
        val listHint = Regex("\\b(?:from|in)\\s+(?:my\\s+)?(.+)$").find(norm)?.groupValues?.get(1)?.trim().orEmpty()
        return runTodo("clear_done", list = listHint)
    }

    // 3. Mark done / undone
    Regex("^(?:mark|check|tick|complete|finish)\\s+(?:task\\s+|to\\s*do\\s+)?(.+?)(?:\\s+as\\s+(?:done|completed|finished)|\\s+done|\\s+off)?$").find(norm)?.let { m ->
        val q = m.groupValues[1].trim()
        if (q.isNotEmpty() && (norm.contains("done") || norm.contains("complete") || norm.contains("finish") || norm.startsWith("check off ") || norm.startsWith("tick ") || norm.startsWith("mark "))) {
            if (norm.contains("undone") || norm.contains("not done")) return runTodo("undone", title = q)
            return runTodo("done", title = q)
        }
    }
    Regex("^(?:uncheck|untick|reopen)\\s+(?:task\\s+|to\\s*do\\s+)?(.+)$").find(norm)?.let { m ->
        return runTodo("undone", title = m.groupValues[1].trim())
    }

    // 4. Move task to another list
    Regex("^move\\s+(?:task\\s+)?(.+?)\\s+to\\s+(?:my\\s+)?(.+?)(?:\\s+(?:list|tasks?|plans?))?$").find(norm)?.let { m ->
        if (Regex("\\b(everyday|today|weekend|long\\s*term|list|tasks?|plans?)\\b").containsMatchIn(norm)) {
            return runTodo("move", title = m.groupValues[1].trim(), target = m.groupValues[2].trim())
        }
    }

    // 5. Delete / remove task
    Regex("^(?:delete|remove)\\s+(?:the\\s+)?(?:task|to\\s*do|plan)\\s+(.+?)(?:\\s+(?:from|in)\\s+(?:my\\s+)?(.+))?$").find(norm)?.let { m ->
        return runTodo("delete", title = m.groupValues[1].trim(), list = m.groupValues[2].trim())
    }
    Regex("^(?:delete|remove)\\s+(.+?)\\s+(?:from|in)\\s+(?:my\\s+)?(everyday|today|weekend|long\\s*term|to\\s*do|tasks?|.+?\\s+list)$").find(norm)?.let { m ->
        return runTodo("delete", title = m.groupValues[1].trim(), list = m.groupValues[2].trim())
    }

    // 6. Add task to a named list or built-in bucket
    Regex("^(?:add|put)\\s+(.+?)\\s+(?:to|in|into|under)\\s+(?:my\\s+)?(.+?)(?:\\s+(?:list|tasks?|plans?))?$").find(norm)?.let { m ->
        val dest = m.groupValues[2].trim()
        if (Regex("\\b(to\\s*do|tasks?|everyday|today|day|weekend|long\\s*term|plans?|goals?|list)\\b").containsMatchIn(norm)) {
            val (t, dy, tm) = splitDayAndTime(m.groupValues[1])
            return runTodo("add", title = t, list = dest, time = tm, day = dy)
        }
    }
    Regex("^(?:add|new|create)\\s+(?:a\\s+)?(everyday|today|day|weekend|long\\s*term|to\\s*do)\\s+(?:plan|task|item|goal)?\\s*(?:to\\s+|for\\s+)?(.+)$").find(norm)?.let { m ->
        val (t, dy, tm) = splitDayAndTime(m.groupValues[2])
        return runTodo("add", title = t, list = m.groupValues[1].trim(), time = tm, day = dy)
    }
    Regex("^(?:add|new)\\s+(?:a\\s+)?(?:task|to\\s*do)\\s+(.+)$").find(norm)?.let { m ->
        val (t, dy, tm) = splitDayAndTime(m.groupValues[1])
        return runTodo("add", title = t, list = "", time = tm, day = dy)
    }

    // 7. Read / list tasks
    if (Regex("\\b(what\\s+are|read|show|list|tell\\s+me)\\b.*\\b(to\\s*dos?|everyday|weekend\\s+plans?|long\\s*term\\s+tasks?|day\\s+tasks?|today\\s*s?\\s+tasks?|my\\s+tasks?)\\b").containsMatchIn(norm) &&
        !norm.contains("earlier") && !norm.contains("recent") && !norm.contains("saved")) {
        val l = when {
            norm.contains("weekend") -> "weekend"
            norm.contains("long term") || norm.contains("longterm") -> "longterm"
            norm.contains("all") -> "all"
            else -> "everyday"
        }
        return runTodo("list", list = l)
    }
    return false
}

internal suspend fun LocalLive.tryWindowCommand(norm: String): Boolean {
    suspend fun runWin(action: String, app1: String = "", app2: String = "", pos: String = "", name: String = ""): Boolean {
        val (_, note) = live.runLocalTool("window_manage", buildJsonObject {
            put("action", action)
            if (app1.isNotBlank()) put("app1", app1)
            if (app2.isNotBlank()) put("app2", app2)
            if (pos.isNotBlank()) put("position", pos)
            if (name.isNotBlank()) put("name", name)
        })
        val clean = note.replace(Regex("^(VERIFIED|UNCONFIRMED|FAILED|ALREADY):\\s*"), "")
        Log.i(LocalLive.TAG, "Fast-path window_manage($action): $clean")
        say(clean)
        return true
    }

    // 1. Save split pair: "save split youtube and notes [as study]" or "save this split as study"
    Regex("^save\\s+(?:this\\s+|current\\s+)?split(?:\\s+(?:screen|mode|pair))?(?:\\s+as\\s+(.+))?$").find(norm)?.let { m ->
        return runWin("save_split", name = m.groupValues[1].trim())
    }
    Regex("^save\\s+(?:split\\s+)?(.+?)\\s+(?:and|with|\\+)\\s+(.+?)(?:\\s+in\\s+split(?:\\s+(?:screen|mode))?)?(?:\\s+as\\s+(.+))?$").find(norm)?.let { m ->
        if (norm.contains("split")) {
            return runWin("save_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim(), name = m.groupValues[3].trim())
        }
    }

    // 2. List / Delete / Open saved split pairs
    if (Regex("\\b(list|show)\\b.*\\bsaved\\s+split").containsMatchIn(norm)) {
        return runWin("list_splits")
    }
    Regex("^(?:delete|remove|forget)\\s+(?:saved\\s+)?split(?:\\s+pair)?\\s+(.+)$").find(norm)?.let { m ->
        return runWin("delete_split", name = m.groupValues[1].trim())
    }
    Regex("^(?:open|launch|start)\\s+saved\\s+split(?:\\s+pair)?\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_saved_split", name = m.groupValues[1].trim())
    }

    // 3. Replace split app in its position
    Regex("^replace\\s+(top|upper|above|bottom|lower|below)(?:\\s+(?:split|app|window))?\\s+(?:with|by)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("replace", app2 = m.groupValues[2].trim(), pos = m.groupValues[1].trim())
    }
    Regex("^replace\\s+(.+?)\\s+(?:with|by)\\s+(.+?)(?:\\s+in\\s+(?:its\\s+)?(?:position|split|place))?$").find(norm)?.let { m ->
        return runWin("replace", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }

    // 4. Swap or shift above / below
    if (Regex("\\b(swap|flip|switch)\\b.*\\b(split|top and bottom|bottom and top|apps|above and below)\\b").containsMatchIn(norm)) {
        return runWin("swap")
    }
    Regex("^(?:shift|move|put|send)\\s+(.+?)\\s+(?:to\\s+(?:the\\s+)?)?(above|top|up|upper|below|bottom|down|lower)(?:\\s+(?:split|half|side))?$").find(norm)?.let { m ->
        return runWin("shift", app1 = m.groupValues[1].trim(), pos = m.groupValues[2].trim())
    }

    // 5. Open app in bottom split
    Regex("^(?:open|launch|put|add)\\s+(.+?)\\s+(?:in|on|at)\\s+(?:the\\s+)?(?:current\\s+split\\s+(?:screen\\s+)?)?(?:bottom|below|lower)(?:\\s+split(?:\\s+screen)?)?$").find(norm)?.let { m ->
        return runWin("open_bottom", app1 = m.groupValues[1].trim())
    }
    Regex("^(?:open|launch)\\s+(.+?)\\s+(?:in\\s+)?split(?:\\s+screen)?\\s+(?:at\\s+(?:the\\s+)?)?(?:bottom|below)$").find(norm)?.let { m ->
        return runWin("open_bottom", app1 = m.groupValues[1].trim())
    }

    // 6. Open any app directly in floating mode
    Regex("^(?:open|launch|start)\\s+(.+?)\\s+(?:in|as|on)\\s+(?:a\\s+)?(?:floating|float|freeform|popup|pop up)(?:\\s+(?:mode|window))?$").find(norm)?.let { m ->
        return runWin("open_floating", app1 = m.groupValues[1].trim())
    }
    Regex("^(?:float|floating)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_floating", app1 = m.groupValues[1].trim())
    }

    // 7. Open two apps directly in split mode
    Regex("^(?:open|launch|start|split)\\s+(.+?)\\s+(?:and|with|\\+)\\s+(.+?)\\s+(?:in\\s+)?split(?:\\s+(?:screen|mode))?$").find(norm)?.let { m ->
        return runWin("open_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }
    Regex("^split\\s+(?:screen\\s+)?(.+?)\\s+(?:and|with|\\+)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }

    return false
}

internal suspend fun LocalLive.tryTarxModeOrSetting(norm: String): Boolean {
    suspend fun applySetting(key: String, value: String): Boolean {
        val res = live.handleTarxSetting("set", key, value)
        Log.i(LocalLive.TAG, "Fast-path Tarx setting: $key=$value -> $res")
        say(res)
        return true
    }

    // "humour extreme", "more humour", "be serious", "no jokes": works with no Gemini and no wake delay.
    Humour.answerIfAsked(norm, app.latestPrefs.humour)?.let { say(it); return true }
    Humour.detect(norm)?.let { hv ->
        val res = live.handleTarxSetting("set", "humour", hv)
        Log.i(LocalLive.TAG, "Fast-path humour: $hv -> $res")
        say(if (res.startsWith("Humour set")) Humour.ack(app.latestPrefs.humour) else res)
        return true
    }

    // English and Hinglish: "online mode", "gemini pe jao", "online gemini mode on karo".
    val toCloud = Regex("^(?:(?:tarx|ab) )*(?:(?:local|offline)(?: mode)? se )?(?:(?:switch|change|go|shift|use|enable|turn on|start|set)(?: to)? )?" +
        "(?:online|gemini|cloud|intelligence)(?: (?:online|gemini|live|mode))*(?: (?:pe|par|me|mein|main))?" +
        "(?: (?:switch|on|chalu|start))?(?: (?:karo|karlo|kar lo|kar do|kardo|jao|ja|chalo|lagao))?$").matches(norm.trim())
    if (toCloud) {
        say("Switching to Gemini intelligence mode.")
        delay(120L)
        live.switchEngine("cloud")
        return true
    }

    val wantsSwitch = Regex("\\b(switch|change|go|use|enable|turn on|start|set)\\b").containsMatchIn(norm) ||
        norm in setOf("gemini", "gemini mode", "gemini live", "intelligence mode", "intelligence", "fastest mode", "fastest local", "fast mode", "local mode", "fast local")

    if (wantsSwitch) {
        if (Regex("\\b(intelligence|gemini(?:\\s+live|\\s+mode)?|cloud\\s+mode)\\b").containsMatchIn(norm)) {
            Log.i(LocalLive.TAG, "Fast-path mode switch -> Gemini Live (cloud): $norm")
            say("Switching to Gemini intelligence mode.")
            delay(120L)
            live.switchEngine("cloud")
            return true
        }
        if (Regex("\\b(fastest(?:\\s+local|\\s+mode)?|fast\\s+local|fast\\s+mode|local\\s+mode)\\b").containsMatchIn(norm)) {
            Log.i(LocalLive.TAG, "Fast-path mode switch -> Fastest (local): $norm")
            confirmQuietly("Already in fastest local mode.")
            return true
        }
    }

    // Reset overlay / widgets
    if (Regex("\\breset\\b.*\\boverlay\\b").containsMatchIn(norm)) return applySetting("resetOverlay", "true")
    if (Regex("\\breset\\b.*\\bwidget").containsMatchIn(norm)) return applySetting("resetWidgets", "true")

    // "make it more red", "browner", "darker": a change to the orb colour
    if (ColorWords.isAdjust(norm)) return applySetting("accent", norm)

    // Color & theme changes for timer text, label, transcription/caption, overlay bg/theme, app theme, or accent
    val colorWords = listOf(
        "purple", "blue", "cyan", "teal", "green", "gold", "yellow", "orange", "red", "pink",
        "violet", "indigo", "sky", "lime", "magenta", "crimson", "maroon", "brown", "lavender",
        "mint", "aqua", "turquoise", "navy", "coral", "peach", "salmon", "rose", "amber",
        "silver", "white", "black", "gray", "grey", "dark", "light", "default"
    )
    val hexMatch = Regex("#[0-9a-f]{6}\\b").find(norm)?.value
    val colorHit = hexMatch ?: colorWords.firstOrNull { Regex("\\b$it\\b").containsMatchIn(norm) }
    val wantsColor = Regex("\\b(colou?r|theme|accent|tint|paint|surface)\\b").containsMatchIn(norm) ||
        (colorHit != null && Regex("\\b(change|set|make|turn|switch)\\b").containsMatchIn(norm) &&
            Regex("\\b(timer|countdown|stopwatch|clock|label|transcription|transcript|caption|subtitle|text|overlay|background|bg|card|orb|theme|accent|app|tarx|tars)\\b").containsMatchIn(norm))
    if (colorHit != null && wantsColor && !Regex("\\bblack\\s*(out|mode)\\b").containsMatchIn(norm)) {
        val targetKey = when {
            Regex("\\blabel\\b").containsMatchIn(norm) -> "timerLabelColor"
            Regex("\\b(timer|countdown|stopwatch|clock)\\b").containsMatchIn(norm) -> "timerColor"
            Regex("\\b(transcription|transcript|caption|captions|subtitle|subtitles)\\b").containsMatchIn(norm) -> "captionColor"
            Regex("\\b(overlay|background|bg|card\\s*colou?r|surface)\\b").containsMatchIn(norm) && !Regex("\\baccent\\b").containsMatchIn(norm) -> "overlayBg"
            Regex("\\bapp\\b").containsMatchIn(norm) && colorHit in setOf("dark", "light", "black", "white") -> "appTheme"
            Regex("\\btheme\\b").containsMatchIn(norm) && colorHit in setOf("dark", "light", "black", "white") && !Regex("\\baccent\\b").containsMatchIn(norm) -> "theme"
            Regex("\\btext\\b").containsMatchIn(norm) -> "captionColor"
            else -> "accent"
        }
        return applySetting(targetKey, if (targetKey == "accent") norm else colorHit)
    }

    // Corners / radius (round / pixel / square / sharp / number)
    if (Regex("\\b(corners?|radius)\\b").containsMatchIn(norm)) {
        val valStr = when {
            Regex("\\b(pixel|square|sharp|flat)\\b").containsMatchIn(norm) -> "pixel"
            Regex("\\bround(ed)?\\b").containsMatchIn(norm) -> "round"
            else -> Regex("\\d+").find(norm)?.value
        }
        if (valStr != null && !norm.contains("music")) {
            return applySetting("overlayRadius", valStr)
        }
    }

    // Numeric or relative size/opacity/width/darkness/silence controls
    fun sizeVal(s: String): String? = when {
        Regex("\\b(bigger|larger|increase|up|more|wider|darker)\\b").containsMatchIn(s) -> "bigger"
        Regex("\\b(smaller|decrease|down|less|narrower|lighter)\\b").containsMatchIn(s) -> "smaller"
        Regex("\\b(small|tiny|minimum)\\b").containsMatchIn(s) -> "small"
        Regex("\\b(medium|normal|default)\\b").containsMatchIn(s) -> "medium"
        Regex("\\b(large|big|maximum)\\b").containsMatchIn(s) -> "large"
        Regex("\\binstant\\b").containsMatchIn(s) -> "instant"
        else -> Regex("\\d+(?:\\.\\d+)?").find(s)?.value
    }

    if (Regex("\\b(orb|ord|or)\\s*(size|side|site)\\b").containsMatchIn(norm) ||
        (Regex("\\b(orb|ord)\\b").containsMatchIn(norm) && Regex("\\b(bigger|smaller|larger|small|medium|large|size|side)\\b").containsMatchIn(norm))) {
        sizeVal(norm)?.let { return applySetting("overlayOrb", it) }
    }
    if (Regex("\\b(timer|countdown|stopwatch|clock)\\b").containsMatchIn(norm) &&
        Regex("\\b(size|font|bigger|smaller|larger|small|medium|large)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("timerSize", it) }
    }
    if (Regex("\\b(transcription|transcript|caption|overlay)\\b").containsMatchIn(norm) &&
        Regex("\\b(text\\s*size|font|size|bigger|smaller|larger)\\b").containsMatchIn(norm) && !norm.contains("width")) {
        sizeVal(norm)?.let { return applySetting("overlayText", it) }
    }
    if (Regex("\\b(opacity|transparency)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.takeIf { !norm.contains("music") }?.let { return applySetting("overlayOpacity", it) }
    }
    if (Regex("\\b(black\\s*out|black\\s*mode)\\b").containsMatchIn(norm) &&
        Regex("\\b(darkness|dim|opacity)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("blackoutDim", it) }
    }
    if (Regex("\\bsilence\\b").containsMatchIn(norm) && Regex("\\b(set|change|make|instant|\\d)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("silenceSec", it) }
    }

    // Boolean toggles (all app + overlay + blackout + widget toggles)
    val on = Regex("\\b(turn on|enable|switch on|show|on karo|set .* on|set .* true)\\b").containsMatchIn(norm)
    val off = Regex("\\b(turn off|disable|switch off|hide|off karo|band karo|set .* off|set .* false)\\b").containsMatchIn(norm)
    if (on || off) {
        val v = if (on && !off) "true" else "false"
        val key = when {
            norm.contains("offline") -> "localOffline"
            norm.contains("speak replies") || norm.contains("voice replies") || norm.contains("tts") -> "localSpeak"
            norm.contains("tarx first") || norm.contains("tars first") || norm.contains("always on") -> "tarxFirst"
            norm.contains("read screen") || norm.contains("auto read") -> "autoReadScreen"
            norm.contains("ask before send") -> "askBeforeSend"
            norm.contains("auto save") -> "autoSaveTasks"
            norm.contains("auto pin") || norm.contains("auto pay") -> "autoPinPay"
            norm.contains("confirm risky") -> "confirmRisky"
            norm.contains("turbo") -> "turboSteps"
            norm.contains("floating button") -> "floatingButton"
            norm.contains("outline") || norm.contains("overlay border") -> "overlayOutline"
            norm.contains("blackout orb") || norm.contains("black mode orb") -> "blackoutOrb"
            norm.contains("music card") || norm.contains("music widget") -> "musicCard"
            norm.contains("external trigger") -> "externalTriggers"
            norm.contains("volume double") -> "volumeDoubleDown"
            norm.contains("volume up") -> "volumeUpDown"
            else -> null
        }
        if (key != null) return applySetting(key, v)
    }

    if (Regex("\\b(earpiece|ear speaker)\\b").containsMatchIn(norm) && Regex("\\b(switch|use|change|set|output|voice)\\b").containsMatchIn(norm)) {
        return applySetting("voiceOutput", "earpiece")
    }
    if (Regex("\\b(loudspeaker|speaker mode|voice output speaker)\\b").containsMatchIn(norm)) {
        return applySetting("voiceOutput", "speaker")
    }
    if (Regex("\\b(default browser|chrome)\\b").containsMatchIn(norm) && Regex("\\b(search|browser)\\b").containsMatchIn(norm) && Regex("\\b(use|set|switch|change)\\b").containsMatchIn(norm)) {
        return applySetting("searchBrowser", if (norm.contains("default")) "default" else "chrome")
    }
    return false
}

// ---------------------------------------------------------------- Smart local intelligence helpers
internal fun LocalLive.tryLocalMath(norm: String): String? {
    val df = DecimalFormat("#.####")
    Maths.eval(norm)?.let { return "That's ${df.format(it)}." }
    LocalLive.MATH_PCT_RX.matchEntire(norm)?.let { m ->
        val p = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        return "${df.format(p)} percent of ${df.format(b)} is ${df.format(p * b / 100.0)}."
    }
    LocalLive.MATH_BIN_RX.matchEntire(norm)?.let { m ->
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val op = m.groupValues[2].lowercase(Locale.US).replace(Regex("\\s+"), " ")
        val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val res = when (op) {
            "plus", "+", "add" -> a + b
            "minus", "-" -> a - b
            "times", "x", "*", "multiplied by", "into" -> a * b
            "divided by", "divide by", "/", "over" -> if (b == 0.0) return "Cannot divide by zero." else a / b
            else -> return null
        }
        return "That's ${df.format(res)}."
    }
    return null
}
