/* live overlay preview: stays in view, drag, pinch, states, test backdrops, readability check */
(()=>{
const TXT={Idle:'Tap to talk',Listening:'Listening…',Thinking:'Working on it…',Speaking:'Saved the video to your playlist. Want me to share it too?'};
const BG=[['Dark app','#1a2035',[26,32,53]],['Light app','#f4f6fb',[244,246,251]],['Photo','linear-gradient(135deg,#f9bd5e,#ff86ac 45%,#45cfdb)',[190,170,160]]];
let st='Speaking',bg=0,n=999,timer=0,pos={x:0,y:0};
const q=s=>document.querySelector(s),clamp=(v,a,b)=>Math.max(a,Math.min(b,v));
const lum=c=>c.reduce((t,v,i)=>{v/=255;return t+[.2126,.7152,.0722][i]*(v<=.039?v/12.92:((v+.055)/1.055)**2.4)},0);
function slide(id,v,done){const i=q('#setb input[data-in="'+id+'"]');if(!i)return;i.value=v;i.dispatchEvent(new Event('input',{bubbles:true}));sliderFill(i);if(done)i.dispatchEvent(new Event('change',{bubbles:true}))}
function paint(){const e=q('#ovc'),o=q('#ovo'),f=q('.ovp.pframe'),meter=q('#pvm');if(!e||!o||!f||!meter)return;
  e.lastChild.textContent=TXT[st].slice(0,n);o.setAttribute('class','pv-'+st);f.style.background=BG[bg][1];
  o.parentNode.style.translate=pos.x+'px '+pos.y+'px';o.parentNode.style.touchAction='none';
  const a=(S.prefs.overlayOpacity??96)/100,h=ovBg(),mix=[1,3,5].map((k,i)=>parseInt(h.slice(k,k+2),16)*a+BG[bg][2][i]*(1-a));
  const l=[lum(mix),lum(e.style.color.match(/\d+/g).slice(0,3).map(Number))].sort((x,y)=>y-x),r=(l[0]+.05)/(l[1]+.05),ok=r>=4.5;
  meter.textContent=(ok?'✓ Readable ':a<1?'⚠ Tap to fix ':'⚠ Change colour ')+r.toFixed(1)+':1';meter.style.color=ok?'var(--ok)':'var(--warn)';
  meter.onclick=()=>{if(!ok&&a<1)slide('ovop',100,true)}}
function say(s){st=s;n=s==='Speaking'?0:999;clearInterval(timer);if(!n)timer=setInterval(()=>{n+=999;if(n>TXT[st].length)clearInterval(timer);paint()},60);
  document.querySelectorAll('[data-pv]').forEach(b=>b.classList.toggle('p',b.dataset.pv===s));paint()}
function drag(row,f){row.onpointerdown=d=>{row.setPointerCapture(d.pointerId);row.style.transition='none';
    const F=f.getBoundingClientRect(),R=row.getBoundingClientRect(),o={...pos},x0=F.left+8-(R.left-o.x),x1=F.right-8-R.width-(R.left-o.x),y0=F.top+28-(R.top-o.y),y1=F.bottom-8-R.height-(R.top-o.y);
    row.onpointermove=m=>{pos={x:clamp(o.x+m.clientX-d.clientX,x0,x1),y:clamp(o.y+m.clientY-d.clientY,y0,y1)};row.style.translate=pos.x+'px '+pos.y+'px'};
    row.onpointerup=row.onpointercancel=()=>{row.onpointermove=null;pos.x=pos.x-x0<x1-pos.x?x0:x1;row.style.transition='translate .35s cubic-bezier(.2,1.5,.4,1)';row.style.translate=pos.x+'px '+pos.y+'px'}}}
function pinch(f){let d0=0,s0=0,v=0;const gap=e=>Math.hypot(e.touches[0].clientX-e.touches[1].clientX,e.touches[0].clientY-e.touches[1].clientY);
  f.addEventListener('touchstart',e=>{if(e.touches.length===2){d0=gap(e);s0=v=S.prefs.overlayOrb||60}},{passive:true});
  f.addEventListener('touchmove',e=>{if(d0&&e.touches.length===2){v=clamp(Math.round(s0*gap(e)/d0/2)*2,44,100);slide('ovsz',v)}},{passive:true});
  f.addEventListener('touchend',()=>{if(d0){d0=0;slide('ovsz',v,true)}})}
const base=ovPrev;
ovPrev=function(){base();const f=q('.ovp.pframe');if(!f||!q('#ovc'))return;
  if(!f.closest('.pvbox')){const box=document.createElement('div');box.className='pvbox';f.before(box);
    box.innerHTML='<div class="chips">'+Object.keys(TXT).map(s=>'<button class="chip'+(s===st?' p':'')+'" data-pv="'+s+'">'+s+'</button>').join('')+'</div><div class="row"><button class="chip" id="pvb">'+BG[bg][0]+'</button><span class="sp"></span><button class="chip" id="pvm"></button></div>';
    box.prepend(f);f.closest('.accb')?.classList.add('pvs');f.closest('.card')?.classList.add('pvs');
    box.querySelectorAll('[data-pv]').forEach(b=>b.onclick=()=>say(b.dataset.pv));
    q('#pvb').onclick=b=>{bg=(bg+1)%BG.length;b.target.textContent=BG[bg][0];paint()};
    drag(q('#ovo').parentNode,f);pinch(f)}
  paint()};
try{ovPrev()}catch(e){}
})();
