package com.tarx.app.chess;

import java.util.ArrayList;
import java.util.List;

/**
 * Small, self-contained chess engine: legal move generation, alpha-beta search with quiescence and a time limit.
 * Board: 0..63, square = rank*8 + file, a1 = 0, h8 = 63. Pieces: +1..+6 white (P N B R Q K), -1..-6 black.
 * No Android classes, so it can be tested on any JVM.
 */
public final class ChessEngine {
    public static final int P = 1, N = 2, B = 3, R = 4, Q = 5, K = 6;
    private static final int[] VAL = {0, 100, 320, 330, 500, 900, 0};
    private static final int INF = 1_000_000, MATE = 100_000;

    public final int[] sq = new int[64];
    public boolean whiteToMove = true;
    /** bit0 white short, bit1 white long, bit2 black short, bit3 black long. */
    public int castle = 0;
    /** En passant target square or -1. */
    public int ep = -1;

    private long deadline;
    private boolean timeUp;
    private int nodes;

    // ---- move encoding: from | to<<6 | promo<<12 (piece type 0 or 2..5) ----
    public static int mv(int from, int to, int promo) { return from | (to << 6) | (promo << 12); }
    public static int from(int m) { return m & 63; }
    public static int to(int m) { return (m >> 6) & 63; }
    public static int promo(int m) { return (m >> 12) & 7; }

    public static String name(int s) { return "" + (char) ('a' + (s & 7)) + (char) ('1' + (s >> 3)); }
    public static int parseSquare(String s) {
        if (s == null || s.length() < 2) return -1;
        int f = s.charAt(0) - 'a', r = s.charAt(1) - '1';
        return (f < 0 || f > 7 || r < 0 || r > 7) ? -1 : r * 8 + f;
    }
    public static String uci(int m) {
        String p = promo(m) == 0 ? "" : String.valueOf("  nbrq".charAt(promo(m)));
        return name(from(m)) + name(to(m)) + p;
    }

    public ChessEngine copy() {
        ChessEngine c = new ChessEngine();
        System.arraycopy(sq, 0, c.sq, 0, 64);
        c.whiteToMove = whiteToMove; c.castle = castle; c.ep = ep;
        return c;
    }

    /** Standard FEN (placement, side, castling, ep). Extra fields are ignored. */
    public static ChessEngine fromFen(String fen) {
        ChessEngine e = new ChessEngine();
        String[] f = fen.trim().split("\\s+");
        String[] rows = f[0].split("/");
        for (int i = 0; i < 8; i++) {
            int rank = 7 - i, file = 0;
            for (char ch : rows[i].toCharArray()) {
                if (Character.isDigit(ch)) { file += ch - '0'; continue; }
                int t = "pnbrqk".indexOf(Character.toLowerCase(ch)) + 1;
                e.sq[rank * 8 + file++] = Character.isUpperCase(ch) ? t : -t;
            }
        }
        e.whiteToMove = f.length < 2 || f[1].equals("w");
        String c = f.length > 2 ? f[2] : "-";
        if (c.indexOf('K') >= 0) e.castle |= 1;
        if (c.indexOf('Q') >= 0) e.castle |= 2;
        if (c.indexOf('k') >= 0) e.castle |= 4;
        if (c.indexOf('q') >= 0) e.castle |= 8;
        e.ep = f.length > 3 ? parseSquare(f[3]) : -1;
        return e;
    }

    // ---------------- attacks ----------------
    private static final int[] KN = {17, 15, 10, 6, -6, -10, -15, -17};
    private static final int[] KG = {1, -1, 8, -8, 9, 7, -7, -9};

    private static boolean ok(int from, int to) {
        if (to < 0 || to > 63) return false;
        return Math.abs((from & 7) - (to & 7)) <= 2;
    }

    public boolean attacked(int target, boolean byWhite) {
        int sgn = byWhite ? 1 : -1;
        // pawns
        int pr = (target >> 3) + (byWhite ? -1 : 1);
        if (pr >= 0 && pr < 8) {
            for (int df = -1; df <= 1; df += 2) {
                int pf = (target & 7) + df;
                if (pf >= 0 && pf < 8 && sq[pr * 8 + pf] == sgn * P) return true;
            }
        }
        for (int d : KN) { int t = target + d; if (ok(target, t) && sq[t] == sgn * N) return true; }
        for (int d : KG) { int t = target + d; if (t >= 0 && t < 64 && Math.abs((t & 7) - (target & 7)) <= 1 && sq[t] == sgn * K) return true; }
        int[] dirs = {1, -1, 8, -8, 9, 7, -7, -9};
        for (int i = 0; i < 8; i++) {
            int d = dirs[i]; boolean diag = i >= 4;
            int cur = target;
            while (true) {
                int nx = cur + d;
                if (nx < 0 || nx > 63) break;
                if (Math.abs((nx & 7) - (cur & 7)) > 1) break;
                cur = nx;
                int p = sq[cur];
                if (p == 0) continue;
                if (p * sgn > 0) {
                    int t = Math.abs(p);
                    if (t == Q || (diag ? t == B : t == R)) return true;
                }
                break;
            }
        }
        return false;
    }

    public int kingSquare(boolean white) {
        int k = white ? K : -K;
        for (int i = 0; i < 64; i++) if (sq[i] == k) return i;
        return -1;
    }

    public boolean inCheck(boolean white) {
        int k = kingSquare(white);
        return k >= 0 && attacked(k, !white);
    }

    // ---------------- move generation ----------------
    private void add(List<Integer> out, int f, int t, int promo) { out.add(mv(f, t, promo)); }

    public List<Integer> pseudoMoves() {
        List<Integer> out = new ArrayList<>(48);
        int sgn = whiteToMove ? 1 : -1;
        for (int s = 0; s < 64; s++) {
            int p = sq[s];
            if (p * sgn <= 0) continue;
            int t = Math.abs(p);
            int file = s & 7, rank = s >> 3;
            switch (t) {
                case P: {
                    int dir = whiteToMove ? 8 : -8;
                    int start = whiteToMove ? 1 : 6, last = whiteToMove ? 7 : 0;
                    int one = s + dir;
                    if (one >= 0 && one < 64 && sq[one] == 0) {
                        if ((one >> 3) == last) { for (int pr = Q; pr >= N; pr--) add(out, s, one, pr); }
                        else {
                            add(out, s, one, 0);
                            int two = s + 2 * dir;
                            if (rank == start && sq[two] == 0) add(out, s, two, 0);
                        }
                    }
                    for (int df = -1; df <= 1; df += 2) {
                        int nf = file + df;
                        if (nf < 0 || nf > 7) continue;
                        int c = one + df;
                        if (c < 0 || c > 63) continue;
                        if (sq[c] * sgn < 0) {
                            if ((c >> 3) == last) { for (int pr = Q; pr >= N; pr--) add(out, s, c, pr); }
                            else add(out, s, c, 0);
                        } else if (c == ep && sq[c] == 0) add(out, s, c, 0);
                    }
                    break;
                }
                case N:
                    for (int d : KN) { int to = s + d; if (ok(s, to) && sq[to] * sgn <= 0) add(out, s, to, 0); }
                    break;
                case K:
                    for (int d : KG) { int to = s + d; if (to >= 0 && to < 64 && Math.abs((to & 7) - file) <= 1 && sq[to] * sgn <= 0) add(out, s, to, 0); }
                    // castling
                    if (whiteToMove && s == 4) {
                        if ((castle & 1) != 0 && sq[5] == 0 && sq[6] == 0 && sq[7] == R && !attacked(4, false) && !attacked(5, false) && !attacked(6, false)) add(out, 4, 6, 0);
                        if ((castle & 2) != 0 && sq[3] == 0 && sq[2] == 0 && sq[1] == 0 && sq[0] == R && !attacked(4, false) && !attacked(3, false) && !attacked(2, false)) add(out, 4, 2, 0);
                    } else if (!whiteToMove && s == 60) {
                        if ((castle & 4) != 0 && sq[61] == 0 && sq[62] == 0 && sq[63] == -R && !attacked(60, true) && !attacked(61, true) && !attacked(62, true)) add(out, 60, 62, 0);
                        if ((castle & 8) != 0 && sq[59] == 0 && sq[58] == 0 && sq[57] == 0 && sq[56] == -R && !attacked(60, true) && !attacked(59, true) && !attacked(58, true)) add(out, 60, 58, 0);
                    }
                    break;
                default: {
                    int[] dirs = {1, -1, 8, -8, 9, 7, -7, -9};
                    int from = (t == B) ? 4 : 0, to = (t == R) ? 4 : 8;
                    for (int i = from; i < to; i++) {
                        int d = dirs[i];
                        int cur = s;
                        while (true) {
                            int nx = cur + d;
                            if (nx < 0 || nx > 63 || Math.abs((nx & 7) - (cur & 7)) > 1) break;
                            cur = nx;
                            if (sq[cur] * sgn > 0) break;
                            add(out, s, cur, 0);
                            if (sq[cur] != 0) break;
                        }
                    }
                }
            }
        }
        return out;
    }

    // Undo record
    private int uFrom, uTo, uCap, uCapSq, uPiece, uCastle, uEp;

    /** Plays a pseudo-legal move; returns captured piece info via fields. Caller must call {@link #unmake}. */
    private long make(int m) {
        int f = from(m), t = to(m), pr = promo(m);
        int p = sq[f];
        int cap = sq[t], capSq = t;
        if (Math.abs(p) == P && t == ep && cap == 0 && (f & 7) != (t & 7)) { capSq = whiteToMove ? t - 8 : t + 8; cap = sq[capSq]; }
        long rec = pack(f, t, cap, capSq, p, castle, ep);
        sq[f] = 0;
        sq[capSq] = 0;
        sq[t] = pr != 0 ? (whiteToMove ? pr : -pr) : p;
        if (Math.abs(p) == K && Math.abs(t - f) == 2) {
            if (t > f) { sq[f + 1] = sq[f + 3]; sq[f + 3] = 0; } else { sq[f - 1] = sq[f - 4]; sq[f - 4] = 0; }
        }
        // castling rights
        if (Math.abs(p) == K) castle &= whiteToMove ? ~3 : ~12;
        if (f == 0 || t == 0) castle &= ~2;
        if (f == 7 || t == 7) castle &= ~1;
        if (f == 56 || t == 56) castle &= ~8;
        if (f == 63 || t == 63) castle &= ~4;
        ep = (Math.abs(p) == P && Math.abs(t - f) == 16) ? (f + t) / 2 : -1;
        whiteToMove = !whiteToMove;
        return rec;
    }

    private static long pack(int f, int t, int cap, int capSq, int p, int castle, int ep) {
        return (long) f | ((long) t << 6) | ((long) (cap + 8) << 12) | ((long) capSq << 16) | ((long) (p + 8) << 22) | ((long) castle << 26) | ((long) (ep + 1) << 30);
    }

    private void unmake(long rec, int m) {
        int f = (int) (rec & 63), t = (int) ((rec >> 6) & 63);
        int cap = (int) ((rec >> 12) & 15) - 8, capSq = (int) ((rec >> 16) & 63);
        int p = (int) ((rec >> 22) & 15) - 8;
        castle = (int) ((rec >> 26) & 15);
        ep = (int) ((rec >> 30) & 127) - 1;
        whiteToMove = !whiteToMove;
        sq[t] = 0;
        sq[f] = p;
        if (Math.abs(p) == K && Math.abs(t - f) == 2) {
            if (t > f) { sq[f + 3] = sq[f + 1]; sq[f + 1] = 0; } else { sq[f - 4] = sq[f - 1]; sq[f - 1] = 0; }
        }
        sq[capSq] = cap;
    }

    public List<Integer> legalMoves() {
        List<Integer> res = new ArrayList<>(40);
        boolean side = whiteToMove;
        for (int m : pseudoMoves()) {
            long rec = make(m);
            boolean legal = !inCheck(side);
            unmake(rec, m);
            if (legal) res.add(m);
        }
        return res;
    }

    public long perft(int depth) {
        if (depth == 0) return 1;
        long n = 0;
        boolean side = whiteToMove;
        for (int m : pseudoMoves()) {
            long rec = make(m);
            if (!inCheck(side)) n += perft(depth - 1);
            unmake(rec, m);
        }
        return n;
    }

    // ---------------- evaluation ----------------
    private static final int[] PST_P = {
         0,  0,  0,  0,  0,  0,  0,  0,
         5, 10, 10,-20,-20, 10, 10,  5,
         5, -5,-10,  0,  0,-10, -5,  5,
         0,  0,  0, 20, 20,  0,  0,  0,
         5,  5, 10, 25, 25, 10,  5,  5,
        10, 10, 20, 30, 30, 20, 10, 10,
        50, 50, 50, 50, 50, 50, 50, 50,
         0,  0,  0,  0,  0,  0,  0,  0};
    private static final int[] PST_N = {
        -50,-40,-30,-30,-30,-30,-40,-50,
        -40,-20,  0,  5,  5,  0,-20,-40,
        -30,  5, 10, 15, 15, 10,  5,-30,
        -30,  0, 15, 20, 20, 15,  0,-30,
        -30,  5, 15, 20, 20, 15,  5,-30,
        -30,  0, 10, 15, 15, 10,  0,-30,
        -40,-20,  0,  0,  0,  0,-20,-40,
        -50,-40,-30,-30,-30,-30,-40,-50};
    private static final int[] PST_B = {
        -20,-10,-10,-10,-10,-10,-10,-20,
        -10,  5,  0,  0,  0,  0,  5,-10,
        -10, 10, 10, 10, 10, 10, 10,-10,
        -10,  0, 10, 10, 10, 10,  0,-10,
        -10,  5,  5, 10, 10,  5,  5,-10,
        -10,  0,  5, 10, 10,  5,  0,-10,
        -10,  0,  0,  0,  0,  0,  0,-10,
        -20,-10,-10,-10,-10,-10,-10,-20};
    private static final int[] PST_R = {
         0,  0,  0,  5,  5,  0,  0,  0,
        -5,  0,  0,  0,  0,  0,  0, -5,
        -5,  0,  0,  0,  0,  0,  0, -5,
        -5,  0,  0,  0,  0,  0,  0, -5,
        -5,  0,  0,  0,  0,  0,  0, -5,
        -5,  0,  0,  0,  0,  0,  0, -5,
         5, 10, 10, 10, 10, 10, 10,  5,
         0,  0,  0,  0,  0,  0,  0,  0};
    private static final int[] PST_Q = {
        -20,-10,-10, -5, -5,-10,-10,-20,
        -10,  0,  5,  0,  0,  0,  0,-10,
        -10,  5,  5,  5,  5,  5,  0,-10,
          0,  0,  5,  5,  5,  5,  0, -5,
         -5,  0,  5,  5,  5,  5,  0, -5,
        -10,  0,  5,  5,  5,  5,  0,-10,
        -10,  0,  0,  0,  0,  0,  0,-10,
        -20,-10,-10, -5, -5,-10,-10,-20};
    private static final int[] PST_K = {
         20, 30, 10,  0,  0, 10, 30, 20,
         20, 20,  0,  0,  0,  0, 20, 20,
        -10,-20,-20,-20,-20,-20,-20,-10,
        -20,-30,-30,-40,-40,-30,-30,-20,
        -30,-40,-40,-50,-50,-40,-40,-30,
        -30,-40,-40,-50,-50,-40,-40,-30,
        -30,-40,-40,-50,-50,-40,-40,-30,
        -30,-40,-40,-50,-50,-40,-40,-30};
    private static final int[] PST_KE = {
        -50,-30,-30,-30,-30,-30,-30,-50,
        -30,-20,-10,-10,-10,-10,-20,-30,
        -30,-10, 20, 30, 30, 20,-10,-30,
        -30,-10, 30, 40, 40, 30,-10,-30,
        -30,-10, 30, 40, 40, 30,-10,-30,
        -30,-10, 20, 30, 30, 20,-10,-30,
        -30,-30,  0,  0,  0,  0,-30,-30,
        -50,-40,-30,-20,-20,-30,-40,-50};

    private static int pst(int t, int s, boolean endgame) {
        switch (t) {
            case P: return PST_P[s];
            case N: return PST_N[s];
            case B: return PST_B[s];
            case R: return PST_R[s];
            case Q: return PST_Q[s];
            default: return endgame ? PST_KE[s] : PST_K[s];
        }
    }

    /** Score from the side to move's point of view. */
    public int evaluate() {
        int material = 0;
        for (int i = 0; i < 64; i++) { int p = sq[i]; if (p != 0 && Math.abs(p) != K && Math.abs(p) != P) material += VAL[Math.abs(p)]; }
        boolean endgame = material < 2600;
        int score = 0;
        int wb = 0, bb = 0;
        for (int i = 0; i < 64; i++) {
            int p = sq[i];
            if (p == 0) continue;
            int t = Math.abs(p);
            if (p > 0) { score += VAL[t] + pst(t, i, endgame); if (t == B) wb++; }
            else { score -= VAL[t] + pst(t, 63 - i ^ 7, endgame); if (t == B) bb++; }
        }
        if (wb >= 2) score += 30;
        if (bb >= 2) score -= 30;
        return whiteToMove ? score : -score;
    }

    // ---------------- search ----------------
    private int orderScore(int m) {
        int victim = Math.abs(sq[to(m)]);
        int attacker = Math.abs(sq[from(m)]);
        int s = 0;
        if (victim != 0) s += 10 * VAL[victim] - VAL[attacker] + 10_000;
        if (promo(m) != 0) s += VAL[promo(m)] + 9_000;
        return s;
    }

    private List<Integer> ordered(List<Integer> ms, int first) {
        List<Integer> l = new ArrayList<>(ms);
        final int[] sc = new int[l.size()];
        for (int i = 0; i < l.size(); i++) sc[i] = (l.get(i) == first) ? 1_000_000 : orderScore(l.get(i));
        // simple insertion sort by score desc (lists are short)
        for (int i = 1; i < l.size(); i++) {
            int mi = l.get(i), si = sc[i], j = i - 1;
            while (j >= 0 && sc[j] < si) { l.set(j + 1, l.get(j)); sc[j + 1] = sc[j]; j--; }
            l.set(j + 1, mi); sc[j + 1] = si;
        }
        return l;
    }

    private int quiesce(int alpha, int beta, int ply) {
        if ((++nodes & 2047) == 0 && System.nanoTime() > deadline) { timeUp = true; return 0; }
        int stand = evaluate();
        if (stand >= beta) return stand;
        if (stand > alpha) alpha = stand;
        if (ply > 8) return stand;
        boolean side = whiteToMove;
        List<Integer> ms = new ArrayList<>();
        for (int m : pseudoMoves()) if (sq[to(m)] != 0 || promo(m) != 0 || (Math.abs(sq[from(m)]) == P && to(m) == ep)) ms.add(m);
        ms = ordered(ms, -1);
        for (int m : ms) {
            long rec = make(m);
            if (inCheck(side)) { unmake(rec, m); continue; }
            int sc = -quiesce(-beta, -alpha, ply + 1);
            unmake(rec, m);
            if (timeUp) return 0;
            if (sc >= beta) return sc;
            if (sc > alpha) alpha = sc;
        }
        return alpha;
    }

    private int search(int depth, int alpha, int beta, int ply) {
        if ((++nodes & 2047) == 0 && System.nanoTime() > deadline) { timeUp = true; return 0; }
        boolean side = whiteToMove;
        boolean check = inCheck(side);
        if (check) depth++;
        if (depth <= 0) return quiesce(alpha, beta, 0);
        boolean any = false;
        List<Integer> ms = ordered(pseudoMoves(), -1);
        for (int m : ms) {
            long rec = make(m);
            if (inCheck(side)) { unmake(rec, m); continue; }
            any = true;
            int sc = -search(depth - 1, -beta, -alpha, ply + 1);
            unmake(rec, m);
            if (timeUp) return 0;
            if (sc >= beta) return sc;
            if (sc > alpha) alpha = sc;
        }
        if (!any) return check ? -MATE + ply : 0;
        return alpha;
    }

    /** Best move for the side to move, or -1 when there is none. Iterative deepening until [millis] have passed or [maxDepth] is done. */
    public int bestMove(long millis, int maxDepth) {
        List<Integer> root = legalMoves();
        if (root.isEmpty()) return -1;
        if (root.size() == 1) return root.get(0);
        deadline = System.nanoTime() + millis * 1_000_000L;
        timeUp = false; nodes = 0;
        int best = root.get(0);
        int bestScore = -INF;
        for (int depth = 1; depth <= maxDepth; depth++) {
            int curBest = -1, curScore = -INF, alpha = -INF;
            List<Integer> ms = ordered(root, best);
            for (int m : ms) {
                long rec = make(m);
                int sc = -search(depth - 1, -INF, -alpha, 1);
                unmake(rec, m);
                if (timeUp) break;
                if (sc > curScore) { curScore = sc; curBest = m; }
                if (sc > alpha) alpha = sc;
            }
            if (timeUp) { if (curBest != -1 && curScore > bestScore) { best = curBest; bestScore = curScore; } break; }
            best = curBest; bestScore = curScore;
            if (bestScore > MATE - 100) break;
        }
        return best;
    }

    /** Applies a legal move given as UCI text ("e2e4", "e7e8q"); false if it is not legal here. */
    public boolean play(String uci) {
        if (uci == null || uci.length() < 4) return false;
        int f = parseSquare(uci.substring(0, 2)), t = parseSquare(uci.substring(2, 4));
        int pr = 0;
        if (uci.length() >= 5) pr = "  nbrq".indexOf(Character.toLowerCase(uci.charAt(4)));
        if (pr < 0) pr = 0;
        for (int m : legalMoves()) {
            if (from(m) == f && to(m) == t && (promo(m) == pr || (pr == 0 && promo(m) == Q))) { make(m); return true; }
        }
        return false;
    }

    /** Short description of the position's status: "", "check", "checkmate", "stalemate". */
    public String status() {
        boolean any = !legalMoves().isEmpty();
        boolean chk = inCheck(whiteToMove);
        if (!any) return chk ? "checkmate" : "stalemate";
        return chk ? "check" : "";
    }
}
