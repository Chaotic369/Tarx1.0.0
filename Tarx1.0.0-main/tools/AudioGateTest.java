import com.tarx.app.assistant.AudioGate;
public class AudioGateTest {
  static int fails=0;
  static void check(String n, boolean ok){ System.out.println((ok?"PASS ":"FAIL ")+n); if(!ok) fails++; }
  static boolean has(int a,int b){ return (a&b)!=0; }
  public static void main(String[] x){
    // 1 echo only (quiet), no canceller: never sent, never barges
    AudioGate g=new AudioGate(); g.configure(false,false); long t=1000; g.played(t);
    boolean sent=false, barge=false;
    for(int i=0;i<20;i++){ t+=20; g.played(t); int a=g.onMicFrame(t,0.05f); sent|=has(a,AudioGate.SEND); barge|=has(a,AudioGate.BARGE);} 
    check("quiet echo is held back and does not barge", !sent && !barge);
    // 2 steady voice over Tarx: barge on 4th frame, then sends
    g=new AudioGate(); g.configure(false,false); t=1000; g.played(t); int bargeAt=-1; boolean sentAfter=false;
    for(int i=1;i<=8;i++){ t+=20; if(bargeAt<0) g.played(t); int a=g.onMicFrame(t,0.2f); if(has(a,AudioGate.BARGE)&&bargeAt<0){bargeAt=i;} if(bargeAt>0&&has(a,AudioGate.SEND)) sentAfter=true; }
    check("steady voice barges on frame 4", bargeAt==4);
    check("voice is sent after the barge", sentAfter);
    check("rest of the cut reply is dropped for 900 ms", !g.acceptServerAudio(t+100) && g.acceptServerAudio(t+1000));
    check("not speaking after barge", !g.tarxSpeaking(t));
    // 3 short spike does not barge
    g=new AudioGate(); g.configure(false,false); t=1000; g.played(t); boolean b3=false;
    for(int i=0;i<2;i++){ t+=20; g.played(t); b3|=has(g.onMicFrame(t,0.3f),AudioGate.BARGE);} t+=20; g.played(t); b3|=has(g.onMicFrame(t,0.01f),AudioGate.BARGE);
    check("two loud frames (a spike) do not barge", !b3);
    // 4 echo canceller: always sends
    g=new AudioGate(); g.configure(true,false); t=1000; g.played(t); boolean all=true; for(int i=0;i<10;i++){ t+=20; g.played(t); all&=has(g.onMicFrame(t,0.01f),AudioGate.SEND);} 
    check("with echo canceller the mic always streams", all);
    // 5 realInterrupt
    g=new AudioGate(); g.configure(false,false); t=1000; g.played(t);
    check("interrupt with no loud voice while playing = echo", !g.realInterrupt(t+100));
    for(int i=0;i<3;i++){ t+=20; g.played(t); g.onMicFrame(t,0.2f);} 
    check("interrupt after loud voice = real", g.realInterrupt(t+50));
    g=new AudioGate(); g.configure(false,false); check("interrupt while silent = real", g.realInterrupt(5000));
    g=new AudioGate(); g.configure(false,true); g.played(1000); check("headphones: always real", g.realInterrupt(1100));
    // 6 cooldown
    g=new AudioGate(); g.configure(true,false); t=1000; int barges=0; for(int i=0;i<30;i++){ t+=20; g.played(t); if(has(g.onMicFrame(t,0.3f),AudioGate.BARGE)) barges++; }
    check("barge fires once within the 1.5 s cooldown", barges==1);
    // 7 states
    g=new AudioGate(); g.configure(true,false); g.played(1000); check("state TARX", g.state(1100).equals("TARX")); 
    check("state IDLE", g.state(9000).equals("IDLE"));
    for(int i=0;i<3;i++) g.onMicFrame(20000+i*20,0.2f); check("state USER", g.state(20100).equals("USER"));
    System.out.println(fails==0?"ALL PASS":"FAILURES "+fails); System.exit(fails==0?0:1);
  }
}
