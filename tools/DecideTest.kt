import com.tarx.app.assistant.Decide
import com.tarx.app.assistant.Decide.Move
import com.tarx.app.assistant.Decide.Result

var passed = 0
fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; passed++ }
fun fresh() { Decide.reset(); Decide.now = { 1_000L } }
fun fail(tool: String = "tap_node", irr: Boolean = false) = Decide.after(tool, "app", Result.FAILED, irr)

fun main() {
    fresh(); check("success carries on", Decide.after("tap_node", "app", Result.DONE, false).move == Move.CONTINUE)
    fresh(); check("unsure is checked", Decide.after("tap_node", "app", Result.UNSURE, false).move == Move.VERIFY)
    fresh(); check("locked asks", Decide.after("tap_node", "app", Result.NEEDS_USER, false).move == Move.ASK)
    fresh(); check("first failure tries again or switches", fail().move in setOf(Move.RETRY, Move.SWITCH))
    fresh(); val moves = List(4) { fail().move }; check("repeat failures leave the same method", Move.RETRY !in moves.drop(2))
    fresh(); check("failed send is never retried", fail("whatsapp_message", true).move == Move.VERIFY)
    check("second failed send asks", fail("whatsapp_message", true).move == Move.ASK)
    fresh(); val last = List(8) { fail("tool$it") }.last(); check("too many failures stops", last.move == Move.STOP)
    fresh(); repeat(6) { Decide.after("tap_element", "app", Result.DONE, false) }
    fail(); val c = fail(); check("switches to what has worked", c.move == Move.SWITCH && c.method == "tap_element")
    fresh(); repeat(5) { fail("open_url") }; val low = Decide.chance("open_url", "app")
    Decide.now = { 1_000L + 200L * 24 * 3600 * 1000 }; check("old failures fade", Decide.chance("open_url", "app") > low + 0.3)
    fresh(); val f = java.io.File.createTempFile("decide", ".tsv"); f.writeText(""); Decide.load(f); fail(); val p = Decide.chance("tap_node", "app"); Decide.save()
    Decide.reset(); Decide.load(f); check("survives restart", kotlin.math.abs(Decide.chance("tap_node", "app") - p) < 1e-9)
    println("DecideTest: $passed checks passed")
}
