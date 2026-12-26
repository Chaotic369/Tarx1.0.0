package com.tarx.app.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/** Android requires every assistant to declare a recognition service. Tarx has none of its own. */
class TarxRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent?, callback: Callback?) { runCatching { callback?.error(SpeechRecognizer.ERROR_CLIENT) } }
    override fun onStopListening(callback: Callback?) {}
    override fun onCancel(callback: Callback?) {}
}

/** As default assistant, the system default recogniser becomes the stub above, so pick a real one. */
object Recognizers {
    fun create(c: Context): SpeechRecognizer {
        val real = c.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { it.serviceInfo }.filter { it.packageName != c.packageName }
            .sortedByDescending { it.packageName.startsWith("com.google.") }.firstOrNull()
        return if (real == null) SpeechRecognizer.createSpeechRecognizer(c)
        else SpeechRecognizer.createSpeechRecognizer(c, ComponentName(real.packageName, real.name))
    }
}
