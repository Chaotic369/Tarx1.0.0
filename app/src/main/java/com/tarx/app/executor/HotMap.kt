package com.tarx.app.executor

/**
 * Lets a plan act on "#n" elements straight from the hot cache. A number is pinned to the element it meant
 * when the planner saw it, then found again after the screen has been re-read and renumbered. It never guesses.
 */
object HotMap {
    private val REF = Regex("^#(\\d{1,3})$")

    fun ref(s: String): Int? = REF.find(s.trim())?.groupValues?.get(1)?.toInt()

    /** [twins] = elements that look the same by id and name; [place] = which of them this one was. */
    class Pin(val viewId: String?, val label: String, val editable: Boolean, val bounds: Bounds, val twins: Int, val place: Int)

    // A field's label is its text, which typing changes: a field with an id is known by the id alone.
    private fun same(n: IndexedNode, viewId: String?, label: String, editable: Boolean) =
        n.editable == editable && n.target.viewId == viewId && ((editable && !viewId.isNullOrBlank()) || n.label == label)

    fun pin(nodes: List<IndexedNode>, idx: Int): Pin? {
        val n = nodes.firstOrNull { it.idx == idx } ?: return null
        val twins = nodes.filter { same(it, n.target.viewId, n.label, n.editable) }
        return Pin(n.target.viewId, n.label, n.editable, n.bounds, twins.size, twins.indexOfFirst { it.idx == idx })
    }

    /** [moved] = the window changed or something scrolled since the pin was made. */
    fun find(pin: Pin, nodes: List<IndexedNode>, moved: Boolean, scrolled: Boolean): IndexedNode? {
        val found = nodes.filter { same(it, pin.viewId, pin.label, pin.editable) }
        val unnamed = pin.label.isEmpty() && pin.viewId.isNullOrBlank()
        // elsewhere on the screen is accepted only when the plan itself scrolled it there
        if (pin.twins == 1 && !unnamed) return found.singleOrNull()?.takeIf { scrolled || it.bounds == pin.bounds }
        // look-alikes (rows of "Add" buttons, bare icons): only the very same spot on an unmoved screen
        if (moved || found.size != pin.twins) return null
        return found.getOrNull(pin.place)?.takeIf { it.bounds == pin.bounds }
    }

    private fun can(n: UiNode, dir: String) = n.scrollable && when (dir) {
        "up" -> n.canScrollUp
        "down" -> n.canScrollDown
        "left" -> n.canScrollLeft
        "right" -> n.canScrollRight
        else -> false
    }

    /** The cached list to scroll: element [idx] if given, else the biggest one covering a fair part of the screen. */
    fun scroller(nodes: List<IndexedNode>, dir: String, idx: Int?, screenArea: Long): UiNode? {
        val pool = if (idx != null) nodes.filter { it.idx == idx }
            else nodes.filter { it.bounds.area >= screenArea / 4 }.sortedByDescending { it.bounds.area }
        return pool.firstNotNullOfOrNull { n -> n.handle?.fresh()?.takeIf { it.visible && can(it, dir) } }
    }
}
