package com.tarx.app.assistant

import android.content.Intent
import com.tarx.app.TarxApp
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import com.tarx.app.data.*
import com.tarx.app.data.Target
import com.tarx.app.executor.*
import com.tarx.app.executor.StepExecutor
import com.tarx.app.executor.StepFailure
import com.tarx.app.executor.TarxAccessibilityService
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

// The tools Gemini Live can call. Split out of LiveSession.kt.

internal fun LiveSession.decl(name: String, desc: String, vararg props: Pair<String, String>, required: List<String> = emptyList()) = buildJsonObject {
    put("name", name); put("description", desc)
    if (props.isNotEmpty()) putJsonObject("parameters") {
        put("type", "OBJECT")
        putJsonObject("properties") { props.forEach { (k, d) -> putJsonObject(k) { put("type", "STRING"); put("description", d) } } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
}

/** Tools from assets/GeminiLiveToolsSchema.json plus launch_app, read_screen and end_session. */
internal fun LiveSession.declarations(): JsonArray {
    val base = runCatching { (Json.parseToJsonElement(app.assets.open("GeminiLiveToolsSchema.json").bufferedReader().use { it.readText() }) as JsonArray).toList() }.getOrDefault(emptyList())
    val extra = listOf(
        decl("run_steps", "FASTEST way to do 2 or more actions whose labels you already know. Send the whole plan once; the phone runs it without asking you again and reports only at the end or at the first failure. One step per line: open|App name, tap|Visible label, type|Field label|Text, key|ENTER, scroll|down, wait|Text to appear. Maximum 15. Never guess a label you cannot know; end the plan there.",
            "steps" to "The steps, one per line", required = listOf("steps")),
        decl("web_fetch", "Gets information from the web and returns it to you as data: Google answers, results and page text. Only a small card appears on screen. The open card is interactive: to control it, pass the command itself as the query, such as 'show the graph', 'show the week', 'show sources', 'show the map', 'next step', 'start the timer', 'next photo', 'swap', 'convert 500' or 'add 18 percent'. Use it for any question that needs current or looked-up facts, and whenever the user says search, find, surf or look up something to KNOW it. Then say the answer in your own words. To show a picture of someone or something, pass 'photo of <name>': the card shows it, so never say you cannot show images. Keep the words detailed, list or steps in the query when the user wants that. To open a site to see or use it, use the browser tool with action open instead.",
            "query" to "A question or search words, or a web address to read. Empty reads the page fetched last (for example to translate it).", required = listOf("query")),
        decl("browser", "Controls the browser embedded inside Tarx. Use it, not phone screen tools, for pages in that browser. Run snapshot once to get element numbers; click, type, scroll and open then return the new page list themselves, so use that list for the next step at once. Never use screenshots or screen taps for these pages.",
            "action" to "open_result (opens a link from the latest web_fetch full screen; text = result number, default 1. Use for: open the first link, open in browser), open, show_player, hide, full, back, reload, next_account, snapshot, read_reply, copy_code, scroll_up, scroll_down, find, click, type, type_send, switch_account, add_account, which_account, account_menu, forward, stop_loading, swap, new_chat, zoom_in, zoom_out, zoom_reset, fix_login, copy_url, share_url, open_external, read_page, copy_reply, stop_reply, send, top, bottom, scroll_to, find_next, new_tab, close_tab, tabs, switch_tab (number in text), bookmark, bookmarks, history, show_numbers, hide_numbers, media (text = play, pause, mute, unmute, forward, rewind, faster or slower), select (target = dropdown, text = option), clear (target = text box), act (do something with a link, picture or page at once: target = element number, label, 'first image' or 'page'; text = download, copy_link, copy_clean, copy_text, share, bookmark, background_tab, open_tab, open_outside, translate, old_copy, ask_claude, ask_chatgpt, save_image, share_image, copy_image or search_image)",
            "target" to "For open: gemini, claude, chatgpt or an address (opens full screen). For click, type and scroll_to: element number or label. For switch_account: account name.",
            "text" to "Text to type or find, split percent, or code block number.",
            "pane" to "Optional gemini, claude or chatgpt when two are open.", required = listOf("action")),
        decl("play_song", "Plays a song in the background. Use it whenever the user describes or explains a song instead of naming it (story, lyrics, movie, actor, singer, mood, year), or names one in a long sentence. First work out which song fits EVERY detail they gave, then pass its exact title and singer. If you are not sure of the title, pass their lyric words plus singer or movie. Never open a website or tap a video to play a song.", "query" to "Exact song title and singer or movie", "app" to "Only if the user named one: spotify, ytmusic, youtube, brave or chrome", "not_this" to "true when the user says the song just played was wrong (not this one, ye wala nahi): that video is skipped and the next match plays", required = listOf("query")),
        decl("launch_app", "Opens an installed app by its name, for example WhatsApp or Chrome.", "appName" to "Name of the app to open", required = listOf("appName")),
                    decl("web_search", "Searches inside the app that is open (YouTube, Maps, Play Store...); elsewhere it returns web results as data, like web_fetch. ONLY call it when the user said search, google or look up; never for a bare word or topic. NEVER invent results: use ONLY what this tool returns or the attached screen shows.", "query" to "Search query to look up", required = listOf("query")),
        decl("tarx_gesture", "The user's own taught touch gestures.", "op" to "list, play, teach (open the draw panel; also brings back an unsaved one), save, describe, delete or delete_all", "name" to "Gesture name", "about" to "For save or describe: what it does and when to use it, in the user's words", required = listOf("op")),
        decl("check_downloads", "Checks Downloads, Images and Videos on the phone to verify whether a file was actually downloaded recently. Always call this after tapping Download/Save before claiming a download succeeded.", "sinceSeconds" to "Look back this many seconds (default 120)", "query" to "Optional filename word to match"),
        decl("tarx_timer", "Tarx's own on-screen timer, stopwatch, and Home-style blackout screen. Every item on blackout mode can be hidden or shown and the layout auto-adjusts.",
                        "op" to "timer, add_time, subtract_time, stopwatch, label, pause, resume, restart, blackout, blackout_off, blackout_white, blackout_black, solo_timer, hide_all, show_all, show_orb, hide_orb, show_timer, hide_timer, show_notes, hide_notes, show_stats, hide_stats, show_music, hide_music, show_hud, hide_hud, show_caption, hide_caption, or cancel", "seconds" to "Seconds: the timer length for op=timer, or only the amount to add or take off for add_time / subtract_time (\"add 2 minutes\" = 120). Never send the new total for add_time", "label" to "Optional name shown above the time", required = listOf("op")),
                    decl("chess_play", "PLAYS CHESS on the screen with a real engine. Use this for EVERY chess move instead of tapping squares yourself. It reads the board from the screen, picks the best legal move, taps both squares exactly and checks the board changed. Call it with no arguments to play the next move for the side at the bottom of the screen; it waits for the opponent's reply by itself, so after each PLAYED result call it again until the game is over. Pass move only when the user tells you a move (like e2e4).",
            "move" to "Optional. A move like e2e4 (or e7e8q to promote) when the user dictates one. Leave empty to let the engine choose.",
            "color" to "Optional white or black. Default: the side shown at the bottom of the screen.",
            "thinkMs" to "Optional thinking time in milliseconds, 300 to 4000. Default 1200; use 3000 for a strong move.",
            "castling" to "Optional castling rights like KQkq, or - for none. Default: guessed from the board.",
            "placement" to "Only when the chess app does not label squares: the board from rank 8 to rank 1 like rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR (capitals white).",
            "board" to "Only with placement: board corners x1,y1,x2,y2 as 0..1 numbers from the screen rulers.",
            "whiteAtBottom" to "Only with placement: true when white is at the bottom.",
            "noWait" to "Optional true: do not wait for the opponent to move first."),
        decl("read_screen", "Returns a fresh, settled copy of what is on screen. The screen is already attached to every tool result, so call this only when you have just done nothing else and need to re-check. ALWAYS call it when the user asks you to read or check the screen."),
        decl("end_session", "Ends the live session ONLY when the user clearly says stop, goodbye or end the session now. Not when they are describing something they will do later. If they asked you to remember or save something, do that first and wait for its VERIFIED result, then end."),
        decl("window_manage", "Controls split screen, floating freeform windows, swapping/shifting top & bottom apps, replacing an app in its split slot, opening an app in the bottom split, and saving/reopening split app pairs.",
            "action" to "One of: open_split, save_split, open_saved_split, list_splits, delete_split, open_floating, open_bottom, swap, shift, replace, status.",
            "app1" to "Primary app name (for open_split/save_split: top app; for open_floating/open_bottom/shift: target app; for replace: existing app to replace).",
            "app2" to "Secondary app name (for open_split/save_split: bottom app; for replace: new replacement app).",
            "position" to "Optional slot: 'top' (above) or 'bottom' (below) for shift/replace.",
            "name" to "Optional pair name for save_split / open_saved_split / delete_split (e.g. 'study mode').",
            required = listOf("action")),
        decl("switch_mode", "Switches the active Live voice mode between Gemini Live (intelligence/cloud) and Local (fastest offline mode), restarting the session immediately.",
            "mode" to "Target mode: 'cloud' (Gemini Live / intelligence mode) or 'local' (fastest local mode).",
            required = listOf("mode")),
        decl("tarx_settings", "Reads or changes ANY Tarx app, overlay, timer, transcription, corner, orb size, blackout, music card, or voice setting immediately. ALWAYS use this whenever the user asks to change any Tarx visual, color, text, corner, orb, blackout, or behavior setting.",
            "action" to "'list', 'get', or 'set'.",
            "key" to "Setting key: homeTodo and homeStats (true/false: show the to-do card / device status bar on Home; both hidden unless the user asks to see them), accent, timerColor, timerLabelColor, timerSize, captionColor (transcription text color), overlayBg, overlayOpacity, overlayText (transcription text size), overlayRadius (corners: round/pixel/0-34), overlayOrb (orb size: small/medium/large/bigger/smaller/44-100), overlayOutline, blackoutDim, blackoutOrb, musicCard, resetOverlay, resetWidgets, liveEngine, localOffline, localSpeak, voiceOutput, silenceSec, tarxFirst, autoReadScreen, askBeforeSend, autoSaveTasks, autoPinPay, confirmRisky, turboSteps, floatingButton, volumeDoubleDown, volumeUpDown, externalTriggers, searchBrowser, model, liveModel.",
            "value" to "New value: color name or #RRGGBB (e.g. 'cyan', 'white', 'red'), 'white'/'black', 'round'/'pixel', 'bigger'/'smaller', number/percent (e.g. '80', '18'), or 'true'/'false'.",
            required = listOf("action")),            decl("task_start", "Call at the start of every new task so every step that works is remembered, even after the session ends.",
            "goal" to "What the user wants, in a few words", "contact" to "Who the task is for, if anyone (for example the person being messaged)", required = listOf("goal")),
        decl("task_plan", "Checklist for any task with 3 or more steps. action=set before the first step, done right after a step is verified (the app checks the expected screen text before ticking), clear when the user cancels. Do every open step before the final reply.",
            "action" to "set, done or clear", "value" to "set: every step with its exact names and values, each written as step => short text that will be visible on screen when it is finished and was not there before (=> - if no text can show it), separated by semicolons (up to 150, never merge or leave any out). done: the step number", required = listOf("action")),
        decl("save_skill", "Save the task just done as an action. Call it IMMEDIATELY when the user asks to save it. Leave name empty if they have not named it yet: it is saved as a draft, then ask for a name and call rename_skill.",
            "name" to "Short name, e.g. 'message someone on WhatsApp'. Empty if the user has not said one yet",
            "phrases" to "2-4 ways the user may ask, separated by |, with {placeholders} for changing parts, e.g. message {contact} {message}",
            "variables" to "placeholder=value you used this run, separated by ;, e.g. contact=Mom;message=I am late"),
        decl("rename_skill", "Gives the action that was just saved the name the user said out loud.",
            "newName" to "The name the user said", "name" to "Current name; leave empty for the action saved last", required = listOf("newName")),
        decl("repeat_task", "Runs again a task from Past requests (not the phone's recent apps) that was not saved as an action. Empty query = the most recent one. ONLY when the user clearly says to do an action again (\"phir se karo\", \"repeat that\", \"dobara\"). NEVER for questions about what was said or discussed earlier (use tarx_alfred op=recall) and never to \"fetch memory\": repeating a task really performs it again on the phone.",
            "query" to "Words from the task goal or the person it was for", "inputs" to "name=value;name2=value2 for any placeholders", "confirmed" to "true only after the user said yes out loud to something irreversible"),
        decl("drag", "Drags a finger between two points (fractions 0..1) or between fromQuery and toQuery. DIRECTION: y runs from the TOP (0) to the BOTTOM (1) and x from LEFT (0) to RIGHT (1), so dragging UP means y2 is SMALLER than y1 and dragging DOWN means y2 is LARGER (this is the finger's direction, the opposite of scroll: scroll DOWN moves the finger UP). To REMOVE, delete, dismiss or throw away an item by dragging it off the screen or to an edge, set fling=true: the finger lifts while still moving; a drag that stops and holds before lifting lets the item spring back. Set holdMs>0 (e.g. 600) to lift/pick up an item first, dropHoldMs (e.g. 250) to hold before releasing so folders/drop targets lock in, and optional waypoints 'x,y;x,y' for multi-point paths.",
                        "x1" to "Start x, 0 to 1 (optional if fromQuery given)", "y1" to "Start y, 0 to 1 (optional if fromQuery given)",
                        "x2" to "End x, 0 to 1 (optional if toQuery given)", "y2" to "End y, 0 to 1 (optional if toQuery given)",
                        "fromQuery" to "Optional visible text of start element", "toQuery" to "Optional visible text of drop target",
                        "waypoints" to "Optional intermediate normalized points 'x,y;x,y'",
                        "durationMs" to "Length of the move in milliseconds, default 450",
                        "speed" to "slow or fast, only when asked",
                        "length" to "short or long, only when asked",
                        "holdMs" to "Press/lift time before moving in ms, 0 for a plain swipe/slider drag",
                        "dropHoldMs" to "Settle hold at destination before lifting finger in ms (default 220 when holdMs>0, else 0)",
                        "fling" to "true to throw the item: constant fast move, no hold at the end, lift while moving (remove / dismiss / swipe away). Automatic when the end point is at a screen edge and dropHoldMs is not given; false forces a normal placing drag"),
                    decl("drag_node", "Drag, lift and drop. y=0 is the TOP of the screen and y=1 the BOTTOM, so dragging UP means a SMALLER toY than the element's own y. To remove or dismiss an item, drop it onto an edge with toX/toY (or set fling=true): it is thrown, released while still moving, with no end hold. Picks up numbered element from (holdMs=600 by default; use 0 for sliders/immediate drags) and drops it onto numbered element to OR normalized coordinates toX/toY, holding dropHoldMs before releasing.",
                        "from" to "Number of the element to pick up", "to" to "Number of the element to drop on (optional if toX/toY given)",
                        "toX" to "Destination x 0..1 when dropping onto empty space or a slider position", "toY" to "Destination y 0..1 when dropping onto empty space",
                        "waypoints" to "Optional intermediate normalized points 'x,y;x,y'",
                        "holdMs" to "How long to press/lift before moving, default 600 (0 for immediate drag)",
                        "durationMs" to "Move duration in ms, default 650",
                        "speed" to "slow or fast, only when asked",
                        "dropHoldMs" to "Hold at destination before releasing finger in ms, default 250",
                        "fling" to "true to throw the item off (remove / dismiss): fast constant move, no end hold; automatic for a drop on a screen edge when dropHoldMs is not given", required = listOf("from")),
        decl("draw", "Draws on a drawing canvas and checks the result on screenshots (test stroke, undo, offset correction, one retry). Use it instead of drag for any drawing. Select the drawing tool, size and colour first. shapes are strokes drawn back to front; name circles, rectangles, triangles, stars and lines instead of listing their points. If the app has its own shape tool for the form, select that tool and use drag from corner to corner instead. fill taps the already selected fill tool inside a closed outline. Report only what the result says.",
            "shapes" to "Strokes separated by |, each circle:cx,cy,r (r as a share of screen width), rect:left,top,right,bottom, triangle:x1,y1;x2,y2;x3,y3, star:cx,cy,r[,tips], line:x1,y1;x2,y2 or x,y;x,y;... in screen fractions 0..1, optionally starting '#RRGGBB:'",
            "color" to "Expected colour #RRGGBB of the selected brush or fill (optional)",
            "fill" to "Instead of shapes: one point 'x,y' inside a closed outline",
            "canvas" to "Canvas rectangle 'left,top,right,bottom' in fractions 0..1, only when it is not found by itself"),
        decl("send_media", "Sends a picture, video or recent download to a contact on WhatsApp. kind=screenshot takes a screenshot now; kind=photo or video sends the newest from the gallery; kind=file or download sends the newest downloaded file. To send a picture from the internet, pass query: it downloads the picture and sends it in this one call, so never open a browser or WhatsApp for that. Claim sent ONLY after VERIFIED.",
            "kind" to "screenshot, photo, video or download", "query" to "Only for a picture from the internet: who or what it shows, e.g. Jeff Bezos", "contact" to "Name of the person as in contacts, or a saved alias", "caption" to "Optional text to send with it", "confirmed" to "true only after the user said yes out loud. Needed only when the Ask before sending setting is on.", required = listOf("contact")),
        decl("whatsapp_message", "Sends a WhatsApp text straight away. Use it at once when the user clearly asked to message someone: opens the chat, types the text and taps Send.",
            "contact" to "Name of the person as in contacts, or a saved alias", "text" to "The exact message to send", "confirmed" to "true only after the user said yes out loud. Needed only when the Ask before sending setting is on.", required = listOf("contact", "text")),
        decl("set_ask_before_send", "Turns the confirmation before sending messages and pictures on or off. Call it with off the moment the user says not to ask again (for example 'don't ask again', 'bina pooche karo'), and with on only if they ask to be asked.",
            "value" to "on or off", required = listOf("value")),
        decl("set_auto_pin_pay", "Permanently remembers whether to auto-enter the saved PIN and skip confirmation on payment/UPI/PIN screens until the user changes it. Call with on immediately when the user says they don't want to enter PIN themselves or not to ask again on PIN/pay screens.",
            "value" to "on or off", required = listOf("value")),
        decl("remember_rule", "Permanently remembers a user preference, standing rule or instruction across all future sessions until the user asks to change or forget it. For 'when this pop-up or screen appears, do that' pass rule in the exact form: ON <text seen on screen> => TAP <button label> (also BACK, HOME, WAIT <ms>, SWIPE up). The phone then follows it by itself every time a step is blocked by that screen. To have the page zoom checked and repaired after a step, pass rule as: CHECK ZOOM AFTER <tap|type|search|open|scroll|submit|any step> [label]. Zoom is only checked where such a rule exists.",
            "rule" to "Short clear statement of what the user wants Tarx to always do or not do. Include package names if the user means a specific app.",
            "replaces" to "When the user changes an earlier rule: words from that old rule",
            "when" to "For 'when I say X do Y': the exact phrase X. The phone then runs steps itself every time",
            "steps" to "With when: JSON array like [{\"tool\":\"system_action\",\"args\":{\"action\":\"flashlight\",\"value\":\"on\"}}] using your own tool names",
            "never" to "For 'never do X': a short word that appears in the forbidden tool call, such as an app, site or tool name", required = listOf("rule")),
        decl("forget_shortcut", "Call when the user says the thing the phone just did by itself was wrong or should be done differently: forgets the saved steps so you do it afresh. Then do it the way they say."),
        decl("forget_rule", "Forgets a previously remembered user rule (or 'all' to clear all).",
            "rule" to "Words from the rule to forget, or 'all'", required = listOf("rule")),
        decl("live_touch", "Keeps a finger on the screen and steers it by voice. Use for: touch mode, pakdo (hold), upar, neeche, left, right, thoda, chhodo (release).",
            "cmd" to "The user's short word, such as pakdo, thoda neeche or chhodo", required = listOf("cmd")),
        decl("list_rules", "Lists all permanently remembered user rules and whether auto-PIN/pay is enabled."),
        decl("search_screen", "Takes a screenshot, reads the text on it and searches the most useful words on Google in Chrome. Leave query empty to search what is on screen; pass query only when the user names the words.",
            "query" to "Optional words to search instead of the screen text"),
        decl("set_theme_color", "Changes the colour of the Tarx orb, glow, buttons and overlay. Use it for any colour request, including a change to the current colour (more red, less red, browner, darker, brighter, more saturated) and hex codes. Pass the user's colour words exactly, keeping words like more, less or darker. White and black also switch the theme so the orb stays visible; 'black theme' or 'white theme' switches the theme. If the user did not name a colour, do not call this tool: ask which colour they want.",
            "color" to "Colour name or #RRGGBB hex code", required = listOf("color")),
        decl("save_password", "Remembers the password or PIN the user just told you, encrypted on the phone, for later use with type_password and saved offline tasks.",
            "password" to "The password or PIN exactly as the user said it", "app" to "App it belongs to, if the user named one", required = listOf("password")),
        decl("type_password", "Enters the remembered encrypted password or PIN on any password field or UPI/banking numeric PIN keypad (taps digits and confirm/tick automatically). Use it on any password, PIN, UPI or balance-check prompt without asking.",
            "field" to "Visible label of the field (optional)", "submit" to "true (default on PIN pads) or false"),
        decl("read_notifications", "Reads the notifications currently on the phone, grouped by app and person or chat (newest chat first). Say them to the user.", "app" to "Only this app, for example WhatsApp (optional)", "count" to "How many chats, 1 to 20 (default 10)"),
        decl("read_calendar", "Reads the calendar events for today, tomorrow or this week.", "day" to "today, tomorrow or week (default today)"),
        decl("add_event", "Adds an event to the calendar. Pass the time exactly as the user said it.", "title" to "Event title", "when" to "When, as said: tomorrow at 5 pm, friday 6:30 pm, in 2 hours", "minutes" to "Length in minutes (default 60)", required = listOf("title", "when")),
        decl("remind_me", "Sets a reminder that alerts at an exact time.", "text" to "What to be reminded of", "when" to "When, as said: in 20 minutes, tomorrow at 9 am, at 6 pm", required = listOf("text", "when")),
        decl("dnd_for", "Turns Do Not Disturb on now and off again by itself.", "phrase" to "How long or until when, as said: for 1 hour, for 30 minutes, till 8 am", required = listOf("phrase")),
        decl("send_sms", "Sends a normal text message (SMS) from the phone's own number. Use it only when the user says SMS or text message on the phone; for WhatsApp or Telegram use their own tools. Pass the saved NAME as contact and the words as text. If the user said name and message in one sentence and you are unsure where the name ends, pass the whole sentence as rest instead.",
            "contact" to "Saved name of the person", "number" to "Phone number, only when no name is known", "text" to "The message exactly as the user said it", "rest" to "Name and message together, only if you cannot split them", required = listOf("text")),
        decl("fill_otp", "Reads the newest login OTP from SMS on the phone and types it into the OTP box. You never see the code. Not for payments.", "field" to "Name of the OTP box (optional)"),
        decl("read_sms", "Reads the newest received text messages (SMS). Say them to the user.", "from" to "Name or number to read messages from (optional)", "count" to "How many, 1 to 10 (default 3)"),
        decl("call_log", "Reads the recent calls: who called, missed, incoming or outgoing, and when.", "kind" to "missed, incoming, outgoing or all (default all)", "count" to "How many, 1 to 15 (default 3)"),
        decl("redial", "Calls the last number the user called."),
        decl("call_back", "Calls back the most recent missed call."),
        decl("answer_call", "Answers the ringing call."),
        decl("end_call", "Hangs up the current call, or rejects the one that is ringing."),
        decl("speaker", "Turns the speakerphone on or off during a call.", "on" to "true for speaker on, false for off", required = listOf("on")),
        decl("save_contact", "Remembers a person and their number for good. Call it at once when the user tells you a name and a number. The number is used for calls, WhatsApp and Telegram unless the user gives a different WhatsApp or Telegram number.",
            "name" to "The name exactly as the user said it", "number" to "Phone number, with +country code if the user said it",
            "whatsapp" to "WhatsApp number, only if different from number", "telegram" to "Telegram number, only if different from number", required = listOf("name")),
        decl("save_contacts", "Remembers many people at once. Use it when the user gives a list of names and numbers.",
            "entries" to "One per line or separated by |: name=number or name=number,wa=whatsappNumber,tg=telegramNumber", required = listOf("entries")),
        decl("name_contacts", "Remembers what to call each of several people who share a name, so you never have to ask again. Call it after the user told you which people and what to call them. Say those names from then on.",
            "entries" to "name=number pairs separated by ; for example Raj office=9876543210; Raj home=9123456780. Use the numbers from the AMBIGUOUS message.", required = listOf("entries")),
        decl("forget_contact_name", "Forgets a name the user gave to one of several people who share a name.",
            "name" to "The name to forget, for example Raj office", required = listOf("name")),
        decl("save_app_name", "Remembers that a name always means one specific installed app, for example when two apps have the same name and the user picked one.",
            "alias" to "The name the user will say", "appName" to "Installed app name (optional if packageName is given)", "packageName" to "Exact package name of the app to use (optional)", required = listOf("alias")),
        decl("save_link", "Remembers a deep link or web address under a spoken name, so saying that name opens it at once. Only when the user asks to save or teach it.",
            "name" to "What the user will say", "url" to "The full link; put {q} where search words go", "packageName" to "App that must open it (optional)", required = listOf("name", "url")),
        decl("forget_link", "Forgets a link saved with save_link.", "name" to "Its saved name", required = listOf("name")),
        decl("find_apps", "Lists installed apps whose name or package matches the words, with their package names. Use it when two apps may share a name.",
            "query" to "Part of the app name", required = listOf("query")),
        decl("telegram_message", "Opens the Telegram chat with a saved person and, when text is given, types it and taps Send. Use it at once when the user asks to message someone on Telegram. Pass the saved name, never a number.",
            "contact" to "Saved name of the person", "text" to "The exact message to send (optional)", required = listOf("contact")),
        decl("contacts", "Controls the PHONE's own contacts directly. op: find (show details), add, edit (change one field), add_number, remove_number, delete (can be undone), undo (restore the last deleted), favorite, duplicates, merge (join duplicates), list, open. Call it at once, no confirmation, when the user asks to add, change, rename or delete a contact; then report the VERIFIED result.",
            "op" to "find|add|edit|add_number|remove_number|delete|undo|favorite|duplicates|merge|list|open", "name" to "The contact's name as the user said it, or a number, to find an existing contact",
            "number" to "Phone number (add, add_number, remove_number)", "email" to "Email (add)", "company" to "Company (add)", "note" to "Note (add)",
            "field" to "For edit: name, number, email, company, note or nickname", "value" to "For edit: the new value. For add_number/remove_number: the number. For favorite: on or off", "label" to "For add_number: mobile, home or work", "entries" to "For add_many: Name=number pairs separated by semicolons or new lines", required = listOf("op")),
        decl("files", "Phone file manager and file manipulation, done by the phone itself with no screen taps. op: list, info, storage (space used and free), biggest, recent, find, read, mkdir, create (new text file), write, append, rename, copy, move, delete (goes to a trash, can be restored), trash, restore, empty_trash, undo (undo the last change), zip, unzip, duplicates, delete_duplicates, empty_folders, edit (open a text file in the sheet's editor), open, share (a folder is zipped first), sharezip (share files or a folder as one zip), open_manager (show the file manager sheet), close_manager. Every file task shows itself live in a small file manager sheet that pops up on its own; the user dismisses it by tapping outside it or saying close. Names are matched forgivingly (case, spaces, dashes, a missing extension, one typo), so pass the name as the user said it, and if the result says AMBIGUOUS ask which one. find ranks by best match and shows the results on screen. path may be a folder name like Downloads, DCIM, Camera, Documents, a file name, or a full path; names are looked for first in the folder the sheet is showing, and an empty path means that folder (the storage root when the sheet is closed). op cd shows a folder in the sheet and makes it the current one. A destination folder (to) must already exist: if it does not, mkdir it first, never guess. NEVER launch_app for the file manager or Files: always use this tool. For many files use pattern (like *.apk, or by kind: type:images, type:videos, type:audio, type:pdf, type:docs, type:archives, type:apks), older_days or min_mb instead of one path. Deleted items stay in the trash 30 days, then are removed automatically. If the result says CONFIRM, tell the user and call again with confirmed=true only after they say yes.",
            "op" to "list|info|storage|biggest|recent|find|read|mkdir|create|write|append|rename|copy|move|delete|trash|restore|empty_trash|undo|zip|unzip|duplicates|delete_duplicates|open|share|open_manager|close_manager",
            "path" to "File or folder: a place (Downloads, Camera, Documents), a name, or a full path", "to" to "Destination folder for copy, move, unzip", "name" to "New name (rename, mkdir, create, zip) or name to restore",
            "text" to "Text for create, write, append", "pattern" to "Wildcard such as *.pdf or part of a name, to act on many files", "older_days" to "Only files older than this many days", "min_mb" to "Only files at least this many MB",
            "sort" to "For list: name, date or size", "app" to "For share: whatsapp, telegram, gmail, drive, bluetooth; empty shows all apps", "confirmed" to "true only after the user said yes to a CONFIRM question", "part" to "For read of a long document: which part, starting at 1", required = listOf("op")),
        decl("smart_cleanup", "One-command phone cleanup: old APKs, duplicate photos, empty folders and WhatsApp media over 100 MB. op=scan only reports what it would clean; op=run does it, but only after the user said yes (confirmed=true). Everything goes to the Tarx trash and can be restored. Use it for 'clean up my phone', 'free up space', 'smart cleanup'.",
            "op" to "scan (default) or run", "confirmed" to "true only after the user said yes to a CONFIRM question", "apk_days" to "APKs older than this many days (default 7)", "big_mb" to "WhatsApp media at least this many MB (default 100)"),
        decl("photos", "Photo and screenshot helpers. op: latest (list newest), send (share the last N photos or screenshots, optionally straight to a contact on WhatsApp), rename_screenshots (give every screenshot a date name), move_screenshots (move all screenshots to a folder), organize_screenshots (rename then move). Use it for 'send the last 3 photos', 'rename my screenshots by date', 'move screenshots to a folder'.",
            "op" to "latest|send|rename_screenshots|move_screenshots|organize_screenshots", "kind" to "photo (default) or screenshot", "count" to "How many (default 3)", "contact" to "Saved name to send to (send)", "app" to "whatsapp, telegram, gmail, drive or empty to choose (send)", "to" to "Destination folder for move_screenshots, e.g. Pictures/Shots", required = listOf("op")),
        decl("file_search", "Finds files by words INSIDE them (PDF, Word, Excel, PowerPoint, text) and by name, newest first, with a snippet. Use it for 'find the PDF that mentions electricity bill'. Say the file names you found; it can open the best match.",
            "query" to "The words to look for inside the files", "path" to "Folder to search (default all phone storage)", "open" to "true to open the best match", required = listOf("query")),
        decl("organizer", "Auto-organizer rules that run by themselves, e.g. 'when a PDF lands in Downloads, move it to Documents'. op: add, list, remove, enable, disable, run (apply the rules right now).",
            "op" to "add|list|remove|enable|disable|run", "pattern" to "What files: pdf, images, apk, music, zip, a wildcard like *.xlsx, or part of a name", "from" to "Folder to watch (default Downloads)", "to" to "Folder to put them in", "action" to "move (default) or copy", "id" to "Rule id or file type, for remove/enable/disable", required = listOf("op")),
        decl("contact_groups", "Labels or groups for contacts, and group texting. op: add (put people in a group), remove, delete (the group), list, members, of (which groups a person is in), message (SMS everyone in the group: 'message everyone tagged family'). message asks for confirmation first, then call again with confirmed=true.",
            "op" to "add|remove|delete|list|members|of|message", "group" to "Group or label name, e.g. family", "names" to "People, as said: Mom, Dad and Rahul", "text" to "The message (message)", "via" to "sms (only SMS is supported for groups)", "confirmed" to "true only after the user said yes to a CONFIRM question", required = listOf("op")),
        decl("contact_notes", "Notes and reminders attached to a contact. 'Remind me to call Rahul Friday' = op add, name Rahul, text call, when friday. op: add, list (notes about a person), upcoming (all coming reminders), remove.",
            "op" to "add|list|upcoming|remove", "name" to "The contact", "text" to "The note or what to do", "when" to "When to remind, as said: friday, tomorrow at 9 am, in 2 hours (optional)", required = listOf("op")),
        decl("clipboard_history", "The last 10 things the user copied, searchable. op: now (what is on the clipboard RIGHT NOW: use it for 'abhi kya copy kiya' and 'read my clipboard'), last (the saved history, may be out of date), search (words from one), copy (put copy number N, or the match, back on the clipboard), clear. Use it for 'what did I copy', 'find the copy with the address', 'copy the second one again'.",
            "op" to "now|last|search|copy|clear", "query" to "Words to search for (search, copy)", "index" to "Number from the list (copy)", "count" to "How many to list (default 10)", required = listOf("op")),
        decl("app_control", "Controls installed apps. op: biggest (largest apps), unused (not opened for N days), cache (apps with the most cache), info, clear_cache (opens the app's storage page; Android blocks clearing it silently), uninstall (asks to confirm, then opens Android's uninstall prompt). System apps and Tarx are never uninstalled.",
            "op" to "biggest|unused|cache|info|clear_cache|uninstall", "name" to "App name (info, clear_cache, uninstall)", "days" to "For unused: days (default 30)", "count" to "How many to list", "confirmed" to "true only after the user said yes to a CONFIRM question", required = listOf("op")),
        decl("call_stats", "Who called most: ranks callers over the last days by number of calls or talk time. Use it for 'who called me most this week'.",
            "days" to "Look back this many days (default 7)", "kind" to "all, missed, incoming or outgoing", "by" to "count (default) or duration", "count" to "How many people (default 5)"),
        decl("block_number", "Blocks a phone number or contact so its calls are rejected automatically. op: add (block), remove (unblock), list. The first time, Android asks the user to make Tarx the call screening app.",
            "op" to "add|remove|list", "name" to "Contact name", "number" to "Phone number, when no name is known", required = listOf("op")),
        decl("delete_texts", "Deletes old text messages (SMS), optionally only from one person. Asks to confirm first and cannot be undone. Android only allows this if Tarx is the default messaging app; otherwise it says so.",
            "older_days" to "Texts older than this many days (default 30)", "from" to "Only texts from this name or number (optional)", "confirmed" to "true only after the user said yes to a CONFIRM question"),
        decl("forget_contact", "Deletes a saved person from Tarx's contact book.",
            "name" to "Saved name of the person", required = listOf("name")),
        decl("forget_app_name", "Deletes a saved app name so it no longer points at one specific app.",
            "alias" to "The saved app name", required = listOf("alias")),
        decl("git_manage", "Everything for git, GitHub and the files inside a repository. Pick ONE action and pass only the fields it needs. " +
            "GIT on the phone: clone, init, set_remote, status, add, commit(message), log(limit,path), diff(path), show(ref), branches, create_branch, switch_branch, delete_branch, merge, fetch, pull, push, force_push, push_tags, tag(ref,message), tags, stash, stash_pop, revert(ref), reset_hard, restore(path), zip_import, zip_export, job_status. " +
            "FILES in a repo (a GitHub repo not on the phone is cloned automatically; changes stay local until commit and push): " +
            "repo_map (start here: size, languages, key files, tree), understand_repo (reads the whole repo one page at a time: call again with the cursor it returns until it says Finished; deep=true for full files), " +
            "list_files(path,depth), read_file(path,offset), search_files(query,path), write_file(path,content) creates or overwrites and makes folders as needed, append_file(path,content), " +
            "edit_file(path,find,replace,all) swaps exact text, delete_file(path) for a file or folder, make_folder(path), move_file(path,to) also renames. " +
            "GITHUB with no clone: remote_list, remote_read, remote_write, remote_edit, remote_delete, remote_tree, remote_search(query), commits, issues, issue_create(title,body), issue_comment(number,body), issue_close(number), prs, pr_create(title,head,branch=base), pr_merge(number), releases, release_create(tag,title,body), tags_remote, tag_create(tag), " +
            "REPOS: repos, create_repo, rename_repo, delete_repo, visibility, workflows, run_workflow. " +
            "ANYTHING ELSE in the GitHub API: github_api(method,endpoint,body as JSON text). " +
            "To change a file, read it first, then use edit_file with exact lines, or write_file for the whole file. To understand a project, call repo_map, then understand_repo until Finished, and keep going without asking between pages. To save work: commit, then push. " +
            "If a result says CONFIRM, ask the user and call again with confirmed=true only after they say yes out loud. If several repos match, ask which. If a result says MORE, call the same action again with the offset or cursor it gives.",
            "action" to "One action from the list", "repo" to "Repository as spoken; empty = current one", "branch" to "Branch name (base branch for pr_create)", "message" to "Commit, tag or stash message",
            "path" to "File or folder path inside the repo, or zip file name for zip_import", "to" to "Destination path for move_file", "content" to "Full text to write or append",
            "find" to "Exact existing text for edit_file", "replace" to "New text for edit_file", "all" to "true to replace every match in edit_file", "query" to "Words to search for",
            "offset" to "Character offset from a MORE result", "cursor" to "Cursor from understand_repo", "deep" to "true to read whole files in understand_repo", "depth" to "Folder levels for list_files (1 to 6)",
            "limit" to "How many commits for log", "ref" to "Commit id or tag name", "name" to "New repo name or workflow name", "visibility" to "public or private",
            "title" to "Issue, pull request or release title", "body" to "Issue, comment, pull request or release text; or JSON body for github_api", "number" to "Issue or pull request number",
            "head" to "Branch to merge from, for pr_create", "tag" to "Tag name for release_create and tag_create", "method" to "GET, POST, PUT, PATCH or DELETE for github_api",
            "endpoint" to "GitHub API path such as /repos/owner/name/issues for github_api", "confirmed" to "true only after the user said yes out loud", required = listOf("action")),
        decl("set_country_code", "Sets the country code added to bare 10 digit numbers for WhatsApp and Telegram, for example 91 or 1.",
            "code" to "Country code digits, with or without +", required = listOf("code")),
    )
    val names = extra.map { (it["name"] as JsonPrimitive).content }.toSet()
    return JsonArray((base.filter { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull !in names } + extra)
        .filter { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull !in LiveSession.HIDDEN_TOOLS })
}
