import com.tarx.app.chess.ChessEngine;
public class ChessPerftTest {
  public static void main(String[] a){
    ChessEngine s = ChessEngine.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -");
    System.out.println("start d1-4: "+s.perft(1)+" "+s.perft(2)+" "+s.perft(3)+" "+s.perft(4)+" (20 400 8902 197281)");
    ChessEngine k = ChessEngine.fromFen("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq -");
    System.out.println("kiwipete d1-3: "+k.perft(1)+" "+k.perft(2)+" "+k.perft(3)+" (48 2039 97862)");
    ChessEngine p3 = ChessEngine.fromFen("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - -");
    System.out.println("pos3 d1-4: "+p3.perft(1)+" "+p3.perft(2)+" "+p3.perft(3)+" "+p3.perft(4)+" (14 191 2812 43238)");
    ChessEngine p5 = ChessEngine.fromFen("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ -");
    System.out.println("pos5 d1-3: "+p5.perft(1)+" "+p5.perft(2)+" "+p5.perft(3)+" (44 1486 62379)");
    // search tests
    ChessEngine m1 = ChessEngine.fromFen("6k1/5ppp/8/8/8/8/5PPP/R5K1 w - -");
    System.out.println("mate in 1 (a1a8): "+ChessEngine.uci(m1.bestMove(1000,4)));
    ChessEngine hang = ChessEngine.fromFen("rnb1kbnr/pppp1ppp/8/4p3/4P2q/5N2/PPPP1PPP/RNBQKB1R w KQkq -");
    System.out.println("take queen? best: "+ChessEngine.uci(hang.bestMove(1000,5)));
    ChessEngine g = ChessEngine.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -");
    long t=System.nanoTime(); int bm=g.bestMove(1200,6);
    System.out.println("start best: "+ChessEngine.uci(bm)+" in "+(System.nanoTime()-t)/1000000+"ms");
    ChessEngine bl = ChessEngine.fromFen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3");
    System.out.println("black reply: "+ChessEngine.uci(bl.bestMove(1200,6)));
  }
}
