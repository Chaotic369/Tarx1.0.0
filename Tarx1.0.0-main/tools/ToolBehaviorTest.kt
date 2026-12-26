import com.tarx.app.assistant.ToolBehavior

var passed = 0
fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; passed++ }

fun main() {
    check("4 live blocks screen steps", ToolBehavior.blocking("gemini-4-live", "tap_node"))
    check("3.8 live blocks screen steps", ToolBehavior.blocking("gemini-3.8-live", "launch_app"))
    check("models/ prefix is ignored", ToolBehavior.blocking("models/gemini-4-live", "type_text"))
    check("extended thinking is left alone", !ToolBehavior.blocking("gemini-3.8-live-extended-thinking", "tap_node"))
    check("2.5 is left alone", !ToolBehavior.blocking("gemini-2.5-flash-native-audio-preview-12-2025", "tap_node"))
    check("unknown models are left alone", !ToolBehavior.blocking("gemini-9-live", "tap_node"))
    for (slow in listOf("tarx_dev", "git_manage", "chess_play"))
        check("$slow stays non-blocking", !ToolBehavior.blocking("gemini-4-live", slow))
    println("ToolBehaviorTest: $passed checks passed")
}
