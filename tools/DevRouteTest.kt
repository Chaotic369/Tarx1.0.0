import com.tarx.app.dev.DevRoute

var passed = 0
fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; passed++ }

fun main() {
    check("Gemini means its page", DevRoute.prefFor("Gemini") == "browser:Gemini")
    check("API only when said", DevRoute.prefFor("Gemini API") == "api")
    check("no AI named", DevRoute.prefFor("") == null && DevRoute.prefFor("home orb") == null)
    check("a saved key alone does not pick the API", !DevRoute.useApi(null, true))
    check("a pinned page is not the API", !DevRoute.useApi("browser:Gemini", true))
    check("chosen API is used", DevRoute.useApi("api", true))
    check("API without a key falls back to the page", !DevRoute.useApi("api", false))
    check("finished patch is taken at once", DevRoute.quietMs(true, false, true, true) == 250L)
    check("a pause mid-patch is waited out", DevRoute.quietMs(false, false, true, true) == 8_000L)
    check("plain replies stay quick", DevRoute.quietMs(false, false, true, false) == 800L)
    check("commit is announced", DevRoute.isStage("Committing 1 file(s) to main"))
    check("edit lines are not", !DevRoute.isStage("EDIT app/x.kt"))
    println("DevRouteTest: $passed checks passed")
}
