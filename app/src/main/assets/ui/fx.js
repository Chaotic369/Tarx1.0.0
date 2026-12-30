(()=>{
const $=s=>document.querySelector(s),ph=$('#ph');if(!ph)return;
const calm=matchMedia('(prefers-reduced-motion:reduce)').matches;
const buzz=n=>{try{cfg.buzz&&navigator.vibrate(n)}catch(e){}};
const TABS=['home','acts','chat','set'];
const go=t=>$('#nv button[data-t="'+t+'"]')?.click();
const live=()=>$('#nvfab')?.click();
const el=(c,x,y,txt='')=>{const d=document.createElement('div');d.className='fx '+c;d.style.left=x+'px';d.style.top=y+'px';d.textContent=txt;document.body.appendChild(d);return d};

/* press: ink bloom at the finger, button tilts toward it */
addEventListener('pointerdown',e=>{const b=e.target.closest('button,summary');if(!b||calm)return;
  const r=el('fxr',e.clientX,e.clientY);r.animate([{scale:.2,opacity:.45},{scale:1.4,opacity:0}],420).onfinish=()=>r.remove();
  if(b.id==='orb'||b.closest('#nvdock'))return;
  const q=b.getBoundingClientRect(),x=(e.clientX-q.left)/q.width-.5,y=(e.clientY-q.top)/q.height-.5;
  b.animate([{transform:'none'},{transform:`perspective(500px) rotateX(${-y*14}deg) rotateY(${x*14}deg) scale(.95)`},{transform:'none'}],{duration:300,composite:'add'})},{passive:true});

/* tabs slide from the side they live on */
let at=0;new MutationObserver(()=>{const i=TABS.indexOf(ph.dataset.tab);if(i<0||i===at)return;const d=i>at?28:-28;learn(TABS[at],'tab:'+TABS[i]);at=i;
  if(!calm)$('.scr.on')?.animate([{translate:d+'px 0',opacity:.3},{translate:'0 0',opacity:1}],{duration:170,easing:'ease-out'})}).observe(ph,{attributes:true,attributeFilter:['data-tab']});

/* gestures: the page follows the finger, flicks use speed, the wheel picks by direction */
const NS='http://www.w3.org/2000/svg',svg=document.createElementNS(NS,'svg');svg.id='fxt';svg.classList.add('fx');
const line=document.createElementNS(NS,'path');svg.appendChild(line);document.body.appendChild(svg);
let s=null,raf=0,timer=0,wheel=null,pick=null;
const scr=()=>$('.scr.on'),orb=()=>$('#pxOrbWrap'),next=dx=>TABS[TABS.indexOf(ph.dataset.tab)+(dx<0?1:-1)];
const sideways=n=>{for(;n&&n.tagName!=='MAIN';n=n.parentElement)if(n.scrollWidth>n.clientWidth+4&&/auto|scroll/.test(getComputedStyle(n).overflowX))return true;return false};
/* learning: habits by screen and time of day, your own shapes, swipe sensitivity. All stored on the phone. */
const get=(k,d)=>{try{return JSON.parse(localStorage.getItem('tarx.fx.'+k))??d}catch(e){return d}},set=(k,v)=>{try{localStorage.setItem('tarx.fx.'+k,JSON.stringify(v))}catch(e){}};
const cfg={on:true,buzz:true,trail:true,hold:300,...get('cfg',{})};
const slot=t=>t+'|'+Math.floor(new Date().getHours()/4);
function learn(from,act){const h=get('habit',{});for(const k of[slot(from),from]){const b=h[k]||={};b[act]=(b[act]||0)+1;if(b[act]>20)for(const a in b)b[a]/=2}set('habit',h)}
const run=cmd=>{learn(ph.dataset.tab,'cmd:'+cmd);native('liveSend',{text:cmd}).catch(()=>{})};
function smart(){const h=get('habit',{}),t=ph.dataset.tab,b=h[slot(t)]||h[t]||{};
  const a=Object.keys(b).filter(a=>a!=='tab:'+t).sort((x,y)=>b[y]-b[x])[0]||'live';
  if(a.startsWith('tab:')){const n=a.slice(4);return['✦ '+{home:'Home',acts:'Actions',chat:'Chat',set:'Settings'}[n],()=>go(n)]}
  if(a.startsWith('cmd:'))return['✦ '+a.slice(4,12),()=>run(a.slice(4))];
  return[S.live?'✦ Stop':'✦ Live',live]}
$('#nvfab')?.addEventListener('click',()=>learn(ph.dataset.tab,'live'));
function norm(p){const L=[0];for(let i=1;i<p.length;i++)L[i]=L[i-1]+Math.hypot(p[i][0]-p[i-1][0],p[i][1]-p[i-1][1]);
  const o=[];for(let k=0,j=1;k<32;k++){const d=L.at(-1)*k/31;while(j<p.length-1&&L[j]<d)j++;const f=(d-L[j-1])/(L[j]-L[j-1]||1);o.push([0,1].map(c=>p[j-1][c]+(p[j][c]-p[j-1][c])*f))}
  const X=o.map(q=>q[0]),Y=o.map(q=>q[1]),m=Math.max(Math.max(...X)-Math.min(...X),Math.max(...Y)-Math.min(...Y))||1,cx=X.reduce((a,b)=>a+b)/32,cy=Y.reduce((a,b)=>a+b)/32;
  return o.map(([x,y])=>[(x-cx)/m,(y-cy)/m])}
function teach(n,i){openSheet('<h3>Your shape</h3><p class="mut">What should Tarx do when you draw this? Save it empty to forget it.</p><input id="fxq" placeholder="e.g. open WhatsApp"><button class="btn" id="fxs">Save</button>');
  const q=$('#fxq');q.value=get('shapes',[])[i]?.cmd||'';
  $('#fxs').onclick=()=>{const a=get('shapes',[]),cmd=q.value.trim();if(i>=0)cmd?a[i].cmd=cmd:a.splice(i,1);else if(cmd)a.push({n,cmd});set('shapes',a.slice(-20));closeSheet();renderSettings()}}
function shape(p){let len=0;for(let i=1;i<p.length;i++)len+=Math.hypot(p[i][0]-p[i-1][0],p[i][1]-p[i-1][1]);
  const X=p.map(q=>q[0]),Y=p.map(q=>q[1]),w=Math.max(...X)-Math.min(...X),h=Math.max(...Y)-Math.min(...Y);
  if(Math.min(w,h)<50||Math.max(w,h)<80||len<1.3*Math.hypot(X[0]-X.at(-1),Y[0]-Y.at(-1)))return false;
  const n=norm(p),a=get('shapes',[]);let best=.17,i=-1;
  a.forEach((s,k)=>{const d=s.n.reduce((t,q,j)=>t+Math.hypot(q[0]-n[j][0],q[1]-n[j][1]),0)/32;if(d<best){best=d;i=k}});
  if(i<0){teach(n,-1);return true}
  const cmd=a[i].cmd,c=el('fxc',innerWidth/2,innerHeight-160,'▶ '+cmd+' · tap to stop'),go_=setTimeout(()=>{c.remove();run(cmd);
    a[i].n=a[i].n.map((q,j)=>[q[0]*.8+n[j][0]*.2,q[1]*.8+n[j][1]*.2]);set('shapes',a)},1300);
  c.onclick=()=>{clearTimeout(go_);c.remove();teach(n,i)};return true}
let lastSwipe={};
function tune(dir,ok){let k=get('k',.28);const L=lastSwipe,dt=Date.now()-L.t;
  if(!L.ok&&L.dir===dir&&dt<1500)k*=.88;else if(ok&&L.ok&&L.dir===-dir&&dt<1200)k*=1.1;
  set('k',Math.min(.4,Math.max(.16,k)));lastSwipe={dir,ok,t:Date.now()}}
/* settings: gesture controls, forgiving search, your most-used sections */
const keep=()=>{set('cfg',cfg);renderSettings()};
window.fxSec=()=>{const sh=get('shapes',[]);
  const sw=(k,t)=>'<div class="row"><span class="sp">'+t+'</span><button class="chip'+(cfg[k]?' p':'')+'" data-a="fxT" data-id="'+k+'">'+(cfg[k]?'On':'Off')+'</button></div>';
  const ch=(t,k,cur,list)=>{const on=list.reduce((a,b)=>Math.abs(b[0]-cur)<Math.abs(a[0]-cur)?b:a)[0];return'<span class="albl">'+t+'</span><div class="chips">'+list.map(([v,n])=>'<button class="chip'+(v===on?' p':'')+'" data-a="fxV" data-k="'+k+'" data-v="'+v+'">'+n+'</button>').join('')+'</div>'};
  sec('Gestures','zap',sw('on','Swipe, wheel and shapes')+sw('buzz','Vibration')+sw('trail','Drawing trail')
    +ch('Swipe feel','k',get('k',.28),[[.2,'Light'],[.28,'Normal'],[.36,'Firm']])+ch('Wheel hold','hold',cfg.hold,[[220,'Quick'],[300,'Normal'],[450,'Slow']])
    +'<span class="albl">Your shapes</span>'+(sh.map((x,i)=>'<div class="row"><svg viewBox="-.6 -.6 1.2 1.2" width="30" height="30"><polyline points="'+x.n.join(' ')+'" fill="none" stroke="var(--ac)" stroke-width=".08"/></svg><span class="sp">'+esc(x.cmd)+'</span><button class="chip" data-a="fxEd" data-i="'+i+'">Edit</button></div>').join('')||'<div class="mut">Draw a shape on Home to teach one.</div>')
    +'<button class="chip" data-a="fxReset">Forget learned habits</button>',cfg.on?'On':'Off')};
Object.assign(ACT,{fxT(d){cfg[d.id]=!cfg[d.id];keep()},fxV(d){d.k==='k'?set('k',+d.v):cfg.hold=+d.v;keep()},fxEd(d){teach(null,+d.i)},
  fxReset(d,b){if(b.dataset.sure){set('habit',{});set('use',{});set('k',.28);renderSettings()}else{b.dataset.sure=1;b.textContent='Tap again to forget'}}});
window.fxQuick=()=>{const u=get('use',{}),top=Object.keys(u).filter(k=>u[k]>1&&k!=='Overlay'&&k!=='Widgets').sort((a,b)=>u[b]-u[a]).slice(0,4);
  return top.length?'<div class="chips">'+top.map(k=>'<button class="chip" data-a="jump" data-s="'+k+'">★ '+(NICE[k]||k)+'</button>').join('')+'</div>':''};
addEventListener('click',e=>{const b=e.target.closest('[data-a=sec],[data-a=jump]');if(!b)return;const u=get('use',{});u[b.dataset.s]=(u[b.dataset.s]||0)+1;set('use',u)},true);
const SYN={dark:'theme',light:'theme',colour:'color accent',color:'colour accent',mic:'voice',sound:'audio',fast:'speed instant',password:'pin',money:'pay',backup:'export cloud',swipe:'gesture',key:'gemini',talk:'voice live'};
const near=(a,b)=>{let i=0;while(i<a.length&&a[i]===b[i])i++;return[[1,1],[0,1],[1,0]].some(([x,y])=>a.slice(i+x)===b.slice(i+y))||(a[i]===b[i+1]&&a[i+1]===b[i]&&a.slice(i+2)===b.slice(i+2))};
window.fxMatch=(text,q)=>{const words=text.split(/[^a-z0-9]+/);return q.split(/\s+/).every(w=>text.includes(w)||(SYN[w]||'').split(' ').some(x=>x&&text.includes(x))||(w.length>3&&words.some(t=>near(t,w)||near(t.slice(0,w.length),w))))};
try{renderSettings()}catch(e){}
function bloom(){if(!s||s.mode)return;const x=s.x0,y=s.y0,cx=Math.min(Math.max(x,125),innerWidth-125),cy=Math.max(y,150);
  wheel=[['Home',()=>go('home')],['Actions',()=>go('acts')],smart(),['Chat',()=>go('chat')],['Settings',()=>go('set')]].map(([n,fn],i)=>{
    const a=Math.PI*(1+i/4),d=el('fxw',cx+Math.cos(a)*94,cy+Math.sin(a)*94-10,n);
    if(!calm)d.animate([{left:x+'px',top:y+'px',scale:.3},{}],{duration:140,delay:i*8,easing:'cubic-bezier(.2,1.5,.4,1)',fill:'backwards'});
    return{d,fn}});buzz(14)}
function paint(){raf=0;if(!s)return;
  if(s.mode==='swipe')scr().style.translate=s.dx*(next(s.dx)?.55:.12)+'px 0';
  else if(s.home&&!calm&&cfg.trail){const q=s.pts.slice(-28);let d='M'+q[0];
    for(let i=1;i<q.length-1;i++)d+='Q'+q[i]+' '+(q[i][0]+q[i+1][0])/2+','+(q[i][1]+q[i+1][1])/2;
    line.setAttribute('d',d);svg.style.opacity=.8;
    const r=s.orb;if(r)orb().style.translate=`${(s.x-r.left-r.width/2)*.06}px ${(s.y-r.top-r.height/2)*.06}px`}}
function move(e){if(!s)return;if(e.touches.length>1)return end();
  const{clientX:x,clientY:y}=e.touches[0],dx=x-s.x0,dy=y-s.y0,dt=e.timeStamp-s.t;
  if(wheel){if(e.cancelable)e.preventDefault();let a=Math.atan2(dy,dx)*180/Math.PI;if(a>150)a-=360;
    const n=Math.hypot(dx,dy)>28&&a<30?wheel[Math.max(0,Math.min(4,Math.round((a+180)/45)))]:null;
    if(n!==pick){pick?.d.classList.remove('hit');n?.d.classList.add('hit');pick=n;if(n)buzz(6)}return}
  if(!s.mode){if(Math.hypot(dx,dy)<14)return;clearTimeout(timer);s.mode=s.canSwipe&&Math.abs(dx)>Math.abs(dy)*1.4?'swipe':'free'}
  if(s.mode==='swipe'){if(e.cancelable)e.preventDefault();
    if(s.home&&Math.abs(dy)>48&&Math.abs(dy)>Math.abs(dx)*.6){s.mode='free';scr().style.translate=''}}
  if(dt>0)s.vx=(x-s.x)/dt*.7+s.vx*.3;
  Object.assign(s,{x,y,dx,t:e.timeStamp});s.pts.push([x,y]);raf||=requestAnimationFrame(paint)}
function ring(p){if(p.length<8)return false;const X=p.map(q=>q[0]),Y=p.map(q=>q[1]),l=Math.min(...X),r=Math.max(...X),t=Math.min(...Y),b=Math.max(...Y),w=r-l,h=b-t;
  if(Math.min(w,h)<55||Math.max(w,h)>Math.min(w,h)*2.8||Math.hypot(X[0]-X.at(-1),Y[0]-Y.at(-1))>Math.max(w,h)*.65)return false;
  let sum=0,last;for(const q of p){const a=Math.atan2(q[1]-(t+b)/2,q[0]-(l+r)/2);if(last!==undefined)sum+=Math.atan2(Math.sin(a-last),Math.cos(a-last));last=a}
  return Math.abs(sum)>4.8}
function up(e){if(!s)return;
  if(wheel){const f=pick?.fn;end();if(f){buzz(22);f()}return}
  const{dx,mode,home,pts,t0}=s,vx=e.timeStamp-s.t>90?0:s.vx;
  if(home&&mode==='free'&&e.timeStamp-t0<4000){if(ring(pts)){end();buzz([16,40,16]);live();return}
    end();if(shape(pts))buzz(14);return}
  if(mode==='swipe'){const reach=dx+vx*140,n=next(reach);
    const ok=!!n&&reach*dx>0&&Math.abs(reach)>innerWidth*get('k',.28);if(next(dx))tune(Math.sign(dx),ok);
    if(ok){end();buzz(10);go(n);return}
    const v=scr();v.animate([{translate:v.style.translate||'0 0'},{translate:'0 0'}],{duration:240,easing:'cubic-bezier(.2,1.4,.4,1)'})}
  end()}
function end(){clearTimeout(timer);cancelAnimationFrame(raf);raf=0;
  if(s){s.g.removeEventListener('touchmove',move);s.g.removeEventListener('touchend',up);s.g.removeEventListener('touchcancel',end)}
  wheel?.forEach(w=>w.d.remove());wheel=pick=s=null;svg.style.opacity=0;
  const v=scr(),o=orb();if(v)v.style.translate='';if(o)o.style.translate=''}
addEventListener('touchstart',e=>{end();const g=e.target;
  if(!cfg.on||e.touches.length>1||$('#sheet.on')||!g.closest('main')||g.closest('input,textarea,select,button,a,summary,label,canvas,[data-a],.pvbox'))return;
  const{clientX:x,clientY:y}=e.touches[0],home=ph.dataset.tab==='home';
  s={g,x0:x,y0:y,x,y,dx:0,vx:0,t:e.timeStamp,t0:e.timeStamp,mode:'',pts:[[x,y]],home,orb:home&&orb()?.getBoundingClientRect(),canSwipe:!sideways(g)};
  g.addEventListener('touchmove',move,{passive:false});g.addEventListener('touchend',up);g.addEventListener('touchcancel',end);
  if(getComputedStyle(g).userSelect!=='text')timer=setTimeout(bloom,cfg.hold)},{passive:true});
})();
