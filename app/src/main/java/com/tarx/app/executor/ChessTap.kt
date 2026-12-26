package com.tarx.app.executor

import com.tarx.app.chess.ChessEngine
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Plays chess on screen. The board is read from the accessibility labels the chess app gives every square
 * ("white pawn on f2", "g1, empty"), the best legal move is computed on the phone, and both squares are tapped
 * at their exact centres. The move is then verified by reading the labels again (no screenshot needed).
 */
object ChessTap {
    private val PIECE_A = Regex("""\b(white|black)\s+(pawn|knight|bishop|rook|queen|king)\s+(?:on|at)\s+([a-h][1-8])\b""", RegexOption.IGNORE_CASE)
    private val PIECE_B = Regex("""\b([a-h][1-8])\s*[,:\-]?\s*(white|black)\s+(pawn|knight|bishop|rook|queen|king)\b""", RegexOption.IGNORE_CASE)
    private val EMPTY_A = Regex("""\b([a-h][1-8])\s*[,:\-]?\s*(?:empty|vacant|blank|no piece)\b""", RegexOption.IGNORE_CASE)
    private val EMPTY_B = Regex("""\bempty\s+(?:square\s+)?(?:on\s+|at\s+)?([a-h][1-8])\b""", RegexOption.IGNORE_CASE)

    private class Cell(val sq: Int, val piece: Int, val cx: Int, val cy: Int)

    class Board(val pieces: IntArray, val cx: DoubleArray, val cy: DoubleArray, val whiteAtBottom: Boolean, val known: Int) {
        fun x(s: Int) = cx[s].roundToInt()
        fun y(s: Int) = cy[s].roundToInt()
        fun key(): String = pieces.joinToString(",")
    }

    private fun pieceType(n: String) = when (n.lowercase()) { "pawn" -> 1; "knight" -> 2; "bishop" -> 3; "rook" -> 4; "queen" -> 5; else -> 6 }

    private fun cellsOf(root: UiNode): List<Cell> {
        val out = ArrayList<Cell>()
        for (n in root.walk()) {
            if (!n.visible || n.bounds.r <= n.bounds.l || n.bounds.b <= n.bounds.t) continue
            val labels = listOfNotNull(n.contentDesc, n.text).filter { it.isNotBlank() }
            for (lab in labels) {
                val a = PIECE_A.find(lab)
                if (a != null) { out.add(Cell(ChessEngine.parseSquare(a.groupValues[3].lowercase()), (if (a.groupValues[1].equals("white", true)) 1 else -1) * pieceType(a.groupValues[2]), n.bounds.cx, n.bounds.cy)); break }
                val b = PIECE_B.find(lab)
                if (b != null) { out.add(Cell(ChessEngine.parseSquare(b.groupValues[1].lowercase()), (if (b.groupValues[2].equals("white", true)) 1 else -1) * pieceType(b.groupValues[3]), n.bounds.cx, n.bounds.cy)); break }
                val e = EMPTY_A.find(lab) ?: EMPTY_B.find(lab)
                if (e != null) { out.add(Cell(ChessEngine.parseSquare(e.groupValues[1].lowercase()), 0, n.bounds.cx, n.bounds.cy)); break }
            }
        }
        return out.filter { it.sq in 0..63 }
    }

    /** Least squares line v = a + b * k through the points. */
    private fun fit(ks: List<Int>, vs: List<Int>): Pair<Double, Double>? {
        val n = ks.size
        if (n < 2 || ks.toSet().size < 2) return null
        val mk = ks.average(); val mv = vs.average()
        var num = 0.0; var den = 0.0
        for (i in 0 until n) { num += (ks[i] - mk) * (vs[i] - mv); den += (ks[i] - mk) * (ks[i] - mk) }
        if (den == 0.0) return null
        val b = num / den
        return (mv - b * mk) to b
    }

    /** Reads the board from the labelled squares. Null when the screen has no such labels. */
    fun read(root: UiNode?): Board? {
        root ?: return null
        var cells = cellsOf(root).distinctBy { it.sq to it.piece }
        if (cells.size < 6) return null
        for (pass in 0..1) {
            val fx = fit(cells.map { it.sq and 7 }, cells.map { it.cx }) ?: return null
            val fy = fit(cells.map { it.sq shr 3 }, cells.map { it.cy }) ?: return null
            if (pass == 0) {
                val cell = maxOf(abs(fx.second), abs(fy.second))
                val keep = cells.filter { abs(fx.first + fx.second * (it.sq and 7) - it.cx) < cell * 0.45 && abs(fy.first + fy.second * (it.sq shr 3) - it.cy) < cell * 0.45 }
                if (keep.size >= 6 && keep.size < cells.size) { cells = keep; continue }
            }
            val pieces = IntArray(64)
            val cx = DoubleArray(64); val cy = DoubleArray(64)
            for (s in 0 until 64) { cx[s] = fx.first + fx.second * (s and 7); cy[s] = fy.first + fy.second * (s shr 3) }
            // pieces: last label wins per square (a piece label beats "empty")
            for (c in cells) if (c.piece != 0 || pieces[c.sq] == 0) pieces[c.sq] = c.piece
            val known = cells.map { it.sq }.toSet().size
            return Board(pieces, cx, cy, whiteAtBottom = fy.second < 0, known = known)
        }
        return null
    }

    /** Board from a model-supplied placement ("rnbqkbnr/pppp...") and a board rectangle in screen pixels. */
    fun fromPlacement(placement: String, l: Int, t: Int, r: Int, b: Int, whiteAtBottom: Boolean): Board? {
        val e = runCatching { ChessEngine.fromFen("$placement w - -") }.getOrNull() ?: return null
        val cw = (r - l) / 8.0; val ch = (b - t) / 8.0
        val cx = DoubleArray(64); val cy = DoubleArray(64)
        for (s in 0 until 64) {
            val f = s and 7; val rk = s shr 3
            cx[s] = l + cw * ((if (whiteAtBottom) f else 7 - f) + 0.5)
            cy[s] = t + ch * ((if (whiteAtBottom) 7 - rk else rk) + 0.5)
        }
        return Board(e.sq.copyOf(), cx, cy, whiteAtBottom, 64)
    }

    private fun engineOf(b: Board, whiteToMove: Boolean, castling: String?): ChessEngine {
        val e = ChessEngine()
        System.arraycopy(b.pieces, 0, e.sq, 0, 64)
        e.whiteToMove = whiteToMove
        e.ep = -1
        var c = 0
        if (castling == null) {
            // Guess from where the king and rooks stand: if they are at home, castling is most likely still allowed.
            if (e.sq[4] == 6 && e.sq[7] == 4) c = c or 1
            if (e.sq[4] == 6 && e.sq[0] == 4) c = c or 2
            if (e.sq[60] == -6 && e.sq[63] == -4) c = c or 4
            if (e.sq[60] == -6 && e.sq[56] == -4) c = c or 8
        } else {
            if (castling.contains('K')) c = c or 1
            if (castling.contains('Q')) c = c or 2
            if (castling.contains('k')) c = c or 4
            if (castling.contains('q')) c = c or 8
        }
        e.castle = c
        return e
    }

    /** The piece picker that opens after a pawn reaches the last rank: a node that says the wanted piece but is not a board square. */
    private fun promotionNode(root: UiNode?, want: String): UiNode? =
        root?.walk()?.filter { it.visible && it.bounds.r > it.bounds.l && it.bounds.b > it.bounds.t }?.firstOrNull { n ->
            val labs = listOfNotNull(n.contentDesc, n.text)
            labs.any { it.contains(want, true) && !PIECE_A.containsMatchIn(it) && !PIECE_B.containsMatchIn(it) && !EMPTY_A.containsMatchIn(it) }
        }

    // What the board looked like right after our last move, so the next call waits for the opponent.
    @Volatile private var lastAfter: String? = null

    class Result(val ok: Boolean, val note: String)

    suspend fun play(
        driver: ScreenDriver,
        uci: String?,
        color: String?,
        thinkMs: Long,
        castling: String?,
        placement: String?,
        rect: IntArray?,
        whiteAtBottomArg: Boolean?,
        waitOpponentMs: Long,
    ): Result {
        var root = driver.root()
        var board0 = read(root)
        if (board0 == null && placement != null && rect != null && rect.size == 4) {
            board0 = fromPlacement(placement, rect[0], rect[1], rect[2], rect[3], whiteAtBottomArg ?: true)
        }
        if (board0 == null) return Result(false, "FAILED: this chess app does not label its squares, so the board cannot be read. Call look_screen, then call chess_play again with placement (the piece letters of the board from rank 8 down to rank 1, like rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR, capitals = white), board (x1,y1,x2,y2 of the board as 0..1 numbers from the edge rulers) and whiteAtBottom.")
        var board: Board = board0
        val side: Boolean = when (color?.lowercase()) { "white" -> true; "black" -> false; else -> board.whiteAtBottom }

        // After our own move, wait until the opponent has answered before thinking again.
        val prev = lastAfter
        if (uci == null && prev != null && board.key() == prev && waitOpponentMs > 0) {
            val end = System.currentTimeMillis() + waitOpponentMs
            var seen: String? = null   // a changed board must read the same twice, so a half-made move is not acted on
            while (System.currentTimeMillis() < end) {
                driver.pause(40)
                root = driver.root()
                val nb = read(root) ?: continue
                val k = nb.key()
                if (k != prev && k == seen) { board = nb; break }
                seen = k
            }
            if (board.key() == prev) return Result(false, "WAITING: the opponent has not moved yet. Nothing was tapped. Say nothing about it; call chess_play again in a moment.")
        }

        val eng = engineOf(board, side, castling)
        if (eng.kingSquare(true) < 0 || eng.kingSquare(false) < 0) return Result(false, "FAILED: the board was read without both kings (${board.known} squares seen), so it is not trustworthy. Call read_screen and try again.")
        if (eng.inCheck(!side)) return Result(false, "FAILED: the board read says the side NOT to move is in check, which cannot happen. Maybe it is not this side's turn. Call read_screen and look.")

        val move: Int = if (uci != null) {
            val f = ChessEngine.parseSquare(uci.take(2)); val t = ChessEngine.parseSquare(uci.drop(2).take(2))
            val pr = if (uci.length >= 5) "  nbrq".indexOf(uci[4].lowercaseChar()).coerceAtLeast(0) else 0
            eng.legalMoves().firstOrNull { ChessEngine.from(it) == f && ChessEngine.to(it) == t && (ChessEngine.promo(it) == pr || (pr == 0 && ChessEngine.promo(it) == ChessEngine.Q)) }
                ?: return Result(false, "FAILED: $uci is not a legal move in this position. Nothing was tapped.")
        } else {
            val m = eng.bestMove(thinkMs.coerceIn(100, 150), 7)
            if (m == -1) return Result(false, "GAME OVER: ${eng.status()}. Nothing to play.")
            m
        }
        val from = ChessEngine.from(move); val to = ChessEngine.to(move); val pr = ChessEngine.promo(move)
        val moving = board.pieces[from]
        val capture = board.pieces[to] != 0 || (abs(moving) == 1 && (from and 7) != (to and 7))

        // Both squares, centre to centre, straight after each other.
        if (!driver.tapAt(board.x(from), board.y(from))) return Result(false, "FAILED: the tap on ${ChessEngine.name(from)} was refused by the phone.")
        driver.pause(30)
        if (!driver.tapAt(board.x(to), board.y(to))) return Result(false, "FAILED: the tap on ${ChessEngine.name(to)} was refused by the phone. The piece may be selected: tap it again to deselect.")

        val label = ChessEngine.uci(move)
        val want = listOf("", "", "knight", "bishop", "rook", "queen")[pr]
        if (pr != 0) {
            // Pawn promotion: choose the piece in the picker the app shows.
            var picked = false
            val end = System.currentTimeMillis() + 1500
            while (System.currentTimeMillis() < end && !picked) {
                driver.pause(120)
                val n = promotionNode(driver.root(), want)
                if (n != null) { picked = driver.tapAt(n.bounds.cx, n.bounds.cy); }
            }
        }

        // Verify by reading the labels again.
        val wantPiece = if (pr != 0) (if (side) pr else -pr) else moving
        val end = System.currentTimeMillis() + 2200
        var after: Board? = null
        var done = false
        while (System.currentTimeMillis() < end) {
            driver.pause(40)
            val nb = read(driver.root()) ?: continue
            after = nb
            if (nb.pieces[to] == wantPiece && nb.pieces[from] == 0) { done = true; break }
        }
        val after2 = eng.copy().also { it.play(label) }
        val status = after2.status()
        return if (done) {
            lastAfter = after!!.key()
            val extra = when (status) { "checkmate" -> " This is CHECKMATE: the game is won."; "check" -> " It gives check."; "stalemate" -> " It is stalemate: the game is drawn."; else -> "" }
            Result(true, "PLAYED ${ChessEngine.name(from)}-${ChessEngine.name(to)}${if (capture) " (capture)" else ""}${if (pr != 0) " promoting to $want" else ""} and the board shows it.$extra" +
                if (status == "checkmate" || status == "stalemate") "" else " Now the opponent moves. Call chess_play again to continue; it waits for their reply by itself.")
        } else {
            lastAfter = null
            Result(false, "UNCONFIRMED: tapped ${ChessEngine.name(from)} then ${ChessEngine.name(to)} for $label but the board does not show that move yet. Call read_screen once and look at the board before trying again. If a piece looks selected, tap it to deselect first.")
        }
    }
}
