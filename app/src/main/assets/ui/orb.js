/* Home orb: a live dotted ring. Black dots in light mode, white dots in dark mode.
   Reacts to voices and music (loudness) and punches on beats. Drawn on a canvas, so it needs no image. */
(()=>{
const home=document.getElementById('orb'),homeCv=document.getElementById('orbcv'),ph=document.getElementById('ph');
if(!home||!homeCv)return;
let orb=home,cv=homeCv,g=cv.getContext('2d');
const N=72,ROWS=11,TAU=Math.PI*2,SCALE=1.5;   // the canvas is larger than the button, so beats can spill out
const clamp=v=>v<0?0:v>1?1:v;
const read=fn=>{try{return window.TarxNative&&TarxNative[fn]?+TarxNative[fn]()||0:0}catch(e){return 0}};
let level=0,hit=0,kickWas=0,slow=0,detail=0,spin=0,phase=0,last=0,polled=0,target=0,waves=[];

function hear(now){
  if(now-polled<40)return;
  polled=now;
  /* native level is a 0..1 power; square root lifts quiet sound, the gain makes loud sound look loud */
  let y=clamp(Math.sqrt(read('audioLevel'))*1.9);
  const kick=read('audioKick');
  detail=read('audioDetail');
  const beat=Math.max(kick>.15?kick:0,clamp((y-slow-.12)*2.2));
  if(beat>.2&&beat>kickWas+.08){hit=Math.max(hit,beat);if(waves.length<4)waves.push({r:0,s:beat})}
  kickWas=beat;slow+=(y-slow)*.18;target=y;
}
function draw(now){
  requestAnimationFrame(draw);
  const tu=document.querySelector('#tu .tu-orbcv');   // the tutorial shows this same ring
  cv=tu||homeCv;orb=tu?tu.parentElement:home;g=cv.getContext('2d');
  if(document.hidden||!orb.offsetParent){last=now;return}
  if(now-last<15)return;
  const dt=Math.min(.05,(now-last)/1000||.016);last=now;
  hear(now);
  const state=ph.dataset.orb||'idle';
  let want=target;
  if(want<.02&&state==='thinking')want=.18+.12*Math.sin(now/160);
  if(want<.02&&state==='connecting')want=.1+.08*Math.sin(now/260);
  level+=(want-level)*(want>level?1-Math.exp(-dt*30):1-Math.exp(-dt*8));   // jumps up fast, falls softly
  hit*=Math.exp(-dt*6);
  spin+=dt*(.12+level*.9+(state==='thinking'?1.2:0));
  phase+=dt*(2+level*9);

  const size=orb.clientWidth*SCALE,dpr=Math.min(3,window.devicePixelRatio||1),px=Math.round(size*dpr);
  if(cv.width!==px){cv.width=cv.height=px;cv.style.width=cv.style.height=size+'px'}
  g.setTransform(dpr,0,0,dpr,0,0);g.clearRect(0,0,size,size);
  g.fillStyle=document.documentElement.dataset.theme==='light'?'#000':'#fff';
  const c=size/2,R=orb.clientWidth/2,breath=Math.sin(now/900)*.018;
  const inner=R*(.44+breath+level*.12+hit*.14),band=R*(.52+level*.3+hit*.16);
  for(let i=0;i<N;i++){
    const a=i/N*TAU+spin*.25;
    const wave=(Math.sin(a*3+phase)+Math.sin(a*5-phase*1.3)+Math.sin(a*8+phase*.7))/3;
    const push=1+wave*(.04+level*.75)+hit*.12+detail*.16*Math.sin(i*2.4+phase*3);
    const ca=Math.cos(a),sa=Math.sin(a);
    for(let j=0;j<ROWS;j++){
      const t=j/(ROWS-1),d=inner+t*band*push;
      let lift=0;
      for(const w of waves)lift=Math.max(lift,w.s*Math.max(0,1-Math.abs(t-w.r)*5));
      const rad=R*.019*(1-t*.62)*(1+level*.55+hit*.4+lift*.9);
      g.globalAlpha=clamp((1-t*.68)+level*.2+lift*.35);
      g.beginPath();g.arc(c+ca*d,c+sa*d,rad,0,TAU);g.fill();
    }
  }
  g.globalAlpha=1;
  waves.forEach(w=>w.r+=dt*2.4);waves=waves.filter(w=>w.r<1.2);
}
requestAnimationFrame(draw);
})();
