package com.tarx.app.assistant

import kotlinx.coroutines.CoroutineScope

/** Fast commands are confirmed on screen only: the user wants no beep. */
object Beep {
    @Suppress("UNUSED_PARAMETER")
    fun ack(scope: CoroutineScope) = Unit
}
