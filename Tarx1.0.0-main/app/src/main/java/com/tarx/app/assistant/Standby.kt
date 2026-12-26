package com.tarx.app.assistant

/** Voice commands and wake detection for standby: the session stays open, but nothing is done or said until Tarx is called. */
object Standby {
    enum class Cmd { ARM, DISARM, SLEEP, END }

    private const val NAME = "(?:tarx|tars|tarz|taars|tarus|taurus|tarks|alfred)"
    private val OPT = setOf(RegexOption.IGNORE_CASE)
    private val END = Regex("(?:end|close)(?: the| this)? session", OPT)
    private val SLEEP = Regex("(?:go (?:to )?(?:sleep|standby|stand by|(?:the )?background)|stand ?by(?: mode)?|sleep mode|so ja(?:o)?)", OPT)
    private val ARM = Regex("(?:(?:turn on|enable|start) )?(?:(?:only )?listen(?: to)? $NAME only|only listen(?: to)? $NAME|$NAME (?:only|first)(?: mode)?(?: on)?|(?:do not|don ?t) (?:do|say)(?: (?:or|and) say)? anything (?:until|till|unless) i (?:call|say)(?: you)?(?: $NAME)?)", OPT)
    // "don't say anything until I call you", "stay quiet till I say your name", "don't speak or do anything unless I call you Tarx".
    private const val HUSH = "(?:(?:do not|don ?t) (?:say|do|speak|talk|reply|respond|answer|act)(?: anything| a word)?(?: (?:and|or) (?:(?:do not|don ?t) )?(?:say|do|speak|talk)(?: anything)?)?|(?:be|stay|keep) (?:quiet|silent))"
    private const val CALLED = "(?:until|till|unless) i (?:call|say)(?: you| your name| for you| $NAME)*"
    private val HOLD = Regex("(?:(?:okay|ok|hey|now|so|and|please|from now on) )*(?:$NAME )?(?:please )?$HUSH (?:please )?$CALLED", OPT)
    private val DISARM = Regex("(?:(?:turn off|disable|stop) $NAME (?:only|first)(?: mode)?|$NAME (?:only|first)(?: mode)? off|listen to everything)", OPT)
    private val LEAD = Regex("^(?:(?:hey|yo|ok|okay|hi|hello|um|uh|arre|wake up)[\\s,.!]+){1,3}", OPT)
    private val TRAIL = Regex("^(?:(?:hey|yo|ok|okay) )?wake up[\\s,]+$NAME[\\s.!?]*$", OPT)

    private fun clean(t: String) = t.lowercase().replace(Regex("[\\p{P}\\s]+"), " ").trim()

    /** A control sentence, with or without the name ("Tars, go to sleep", "end session"). Only whole sentences match. */
    fun command(t: String): Cmd? {
        val whole = clean(t).removePrefix("please ").removeSuffix(" please")
        val bare = whole.replace(Regex("^(?:(?:hey|ok|okay) )?$NAME "), "").removeSuffix(" tars").removeSuffix(" tarx")
        for (s in listOf(whole, bare)) when {
            DISARM.matches(s) -> return Cmd.DISARM
            ARM.matches(s) || HOLD.matches(s) -> return Cmd.ARM
            SLEEP.matches(s) -> return Cmd.SLEEP
            END.matches(s) -> return Cmd.END
        }
        return null
    }

    /** What follows the name when [t] calls Tarx ("" for just the name), or null when it does not. */
    fun wakeRest(t: String): String? {
        if (TRAIL.matches(t.trim())) return ""
        return TarxGate.strip(t.trim().replace(LEAD, ""))
    }
}
