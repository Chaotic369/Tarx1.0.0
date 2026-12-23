package com.tarx.app.dev

/** What Tarx needs to know to drive one AI chat app. Labels are matched whole, ignoring case. */
class AiApp(val name: String, val pkg: String)

object AiApps {
    val ALL = listOf(
        AiApp("DeepSeek", "com.deepseek.chat"),
        AiApp("Claude", "com.anthropic.claude"),
        AiApp("ChatGPT", "com.openai.chatgpt"),
        AiApp("Gemini", "com.google.android.apps.bard"),
    )
    val NEW_CHAT = listOf("new chat", "start new chat", "new conversation")
    val SEND = listOf("send", "send message", "send prompt", "submit")
    val STOP = listOf("stop", "stop generating", "stop response", "stop streaming")
    val COPY = listOf("copy", "copy code")
    val CONTINUE = listOf("continue", "continue generating")
    val RETRY = listOf("regenerate", "retry", "try again")

    /** Matched only against short labels, so code or prose quoting these words does not trigger them. */
    val BUSY = Regex("(?i).*(server is busy|something went wrong|network error|no internet|too many requests).*")
    val CHAT_FULL = Regex("(?i).*(length limit reached|conversation is too long|start a new chat).*")
    val SIGNED_OUT = Regex("(?i)(log in|sign in|sign up|continue with google)")
}
