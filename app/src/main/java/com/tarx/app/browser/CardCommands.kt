package com.tarx.app.browser

import android.view.View
import java.lang.ref.WeakReference

/** Spoken or typed commands for the card on screen: "show the graph", "next step", "convert 500". Main thread only. */
internal object CardCommands {
    private var card: WeakReference<View>? = null
    private var handler: ((String) -> String?)? = null

    fun bind(view: View, run: (String) -> String?) { card = WeakReference(view); handler = run }

    fun clear() { card = null; handler = null }

    private val LEAD = Regex("^(?:(?:hey|ok|okay|tarx|tars|please|can you|could you|now|ab) )+")
    private val TAIL = Regex("(?: (?:please|now|on the card))+$")

    fun clean(said: String): String = said.lowercase().replace(Regex("[?!,\u0964]|\\.(?!\\d)"), " ")
        .replace(Regex("\\s+"), " ").trim().replace(LEAD, "").replace(TAIL, "")

    /** The reply to say when the open card understood the words; null when they are not for the card. */
    fun run(said: String): String? {
        val v = card?.get() ?: return null
        if (!v.isAttachedToWindow || !v.isShown) return null
        return handler?.invoke(clean(said))
    }

    /** True for "show the graph" / "graph dikhao" where [names] is "graph|chart". */
    fun asks(said: String, names: String): Boolean =
        Regex("(?:show|open|display|switch to|go to)(?: me)?(?: the)? (?:$names)(?: tab| view)?|(?:$names) (?:tab|view|dikhao|dikha do)").matches(said)
}
