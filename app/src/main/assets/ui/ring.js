/* Talk button: a dot vortex at rest and while listening, wavy line rings while working or speaking.
   Draws only while Home is on screen. */
(function(){
  const orb=document.getElementById('orb'),ph=document.getElementById('ph');if(!orb)return;
  const c=document.createElement('canvas'),S=190,M=S/2,k=Math.min(2,devicePixelRatio||1),x=c.getContext('2d');
  c.id='dotring';c.setAttribute('aria-hidden','true');c.width=c.height=S*k;orb.appendChild(c);
  let t=0;
  const wave=(a,d)=>Math.sin(a*3+t*1.3-d*3)*3.5+Math.sin(a*5-t*.9+d*2)*2;
  function dots(col){x.fillStyle=col;
    const N=72,R=11;
    for(let j=0;j<R;j++){const d=(j/R+t*.05)%1,z=.6+d*2.2*Math.min(1,(1-d)*3);
      for(let i=0;i<N;i++){const a=i/N*6.2832+d*.9,r=46+d*d*46+wave(a,d)*(.4+d);
        x.globalAlpha=1;
        x.fillRect(M+Math.cos(a)*r-z/2,M+Math.sin(a)*r-z/2,z,z)}}}
  function lines(col){x.strokeStyle=col;x.lineWidth=.8;
    const R=15;
    for(let j=0;j<R;j++){const d=(j/R+t*.07)%1;x.globalAlpha=1;x.beginPath();
      for(let i=0;i<=120;i++){const a=i/120*6.2832,r=40+d*d*48+wave(a+d,d)*(.5+d*1.4);
        i?x.lineTo(M+Math.cos(a)*r,M+Math.sin(a)*r):x.moveTo(M+Math.cos(a)*r,M+Math.sin(a)*r)}
      x.stroke()}}
  function draw(){
    const n=ph.dataset.orb,col=getComputedStyle(document.documentElement).getPropertyValue('--tx').trim();
    x.setTransform(k,0,0,k,0,0);x.clearRect(0,0,S,S);
    (n==='thinking'||n==='speaking'?lines:dots)(col);x.globalAlpha=1}
  const still=matchMedia('(prefers-reduced-motion:reduce)').matches;
  setInterval(()=>{if(document.hidden||!orb.offsetParent)return;
    if(!still)t+=ph.dataset.orb==='idle'?.025:.1;draw()},50);
  draw();
})();
