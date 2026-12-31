/* Startup tutorial + spotlight tour. State lives in localStorage 'tarx.tour'. */
(()=>{
const ph=$('ph'),KEY='tarx.tour';
const load=()=>{try{return JSON.parse(localStorage.getItem(KEY))||{}}catch(e){return{}}};
const save=o=>{try{localStorage.setItem(KEY,JSON.stringify(o))}catch(e){}};
let root=null,i=0,timer=0,poll=0,fake={},only=false;
const node=(id,html)=>{const d=document.createElement('div');d.id=id;d.innerHTML=html;
  ['pointerdown','pointermove','pointerup','touchstart','touchmove','touchend'].forEach(n=>d.addEventListener(n,e=>e.stopPropagation(),{passive:true}));ph.appendChild(d);return d};
const anim=(el,x)=>{if(!matchMedia('(prefers-reduced-motion:reduce)').matches)el.animate([{opacity:0,transform:'translateX('+x+'px)'},{opacity:1,transform:'none'}],{duration:320,easing:'cubic-bezier(.16,1,.3,1)'})};
const setPref=(k,v)=>{S.prefs[k]=v;native('setPref',{key:k,value:v}).catch(fail)};

function orb(box){const c=document.createElement('canvas');c.width=c.height=360;const g=window.ORB_GLSL&&c.getContext('webgl');
  if(!g){box.style.background='radial-gradient(circle at 36% 30%,var(--ac),#0b1130 72%)';return}
  const sh=(t,s)=>{const x=g.createShader(t);g.shaderSource(x,s);g.compileShader(x);return x},p=g.createProgram();
  g.attachShader(p,sh(g.VERTEX_SHADER,'attribute vec2 a;void main(){gl_Position=vec4(a,0.,1.);}'));
  g.attachShader(p,sh(g.FRAGMENT_SHADER,'precision highp float;uniform float uS,uT,uL,uF;'+ORB_GLSL+'void main(){gl_FragColor=orb(gl_FragCoord.xy/uS*2.-1.,uT,uL,uF);}'));
  g.linkProgram(p);g.useProgram(p);g.bindBuffer(g.ARRAY_BUFFER,g.createBuffer());g.bufferData(g.ARRAY_BUFFER,new Float32Array([-1,-1,3,-1,-1,3]),g.STATIC_DRAW);
  g.enableVertexAttribArray(0);g.vertexAttribPointer(0,2,g.FLOAT,false,0,0);g.uniform1f(g.getUniformLocation(p,'uS'),360);
  const T=g.getUniformLocation(p,'uT'),L=g.getUniformLocation(p,'uL');box.appendChild(c);c.style.filter='hue-rotate(var(--orbhue,0deg))';
  let t=0,l=0,last=0;(function f(n){if(last&&!c.isConnected){g.getExtension('WEBGL_lose_context')?.loseContext();return}
    const dt=Math.min(.05,(n-last)/1000||0);last=n;const hot=box.classList.contains('hot');t+=dt*(hot?2.6:.7);l+=((hot?.5+.25*Math.sin(n/110):0)-l)*Math.min(1,dt*8);
    g.uniform1f(T,t);g.uniform1f(L,l);g.drawArrays(g.TRIANGLES,0,3);requestAnimationFrame(f)})(0)}

const PERM={mic:['Microphone','So Tarx can hear you'],accessibility:['Accessibility','So Tarx can tap, type and scroll'],overlay:['Show over apps','For the floating bubble'],notifications:['Notifications','For timers and replies']};
const perms=()=>Object.keys(PERM).map(id=>({id,granted:HAS?!!(S.perms.find(x=>x.id===id)||{}).granted:!!fake[id],has:!HAS||S.perms.some(x=>x.id===id)})).filter(x=>x.has);
const permHtml=()=>perms().map(x=>'<div class="tu-row"><span class="pl-ic">'+ti({mic:'mic',accessibility:'tap',overlay:'layers',notifications:'bell'}[x.id])+'</span><div><b>'+PERM[x.id][0]+'</b><small>'+PERM[x.id][1]+'</small></div><button class="sw'+(x.granted?' on':'')+'" role="switch" aria-checked="'+x.granted+'" aria-label="'+PERM[x.id][0]+'" data-tu="perm" data-v="'+x.id+'"></button></div>').join('');
const DEMO={'Open YouTube':'Opening YouTube','Search lofi':'Searching for lofi','Set a 5 minute timer':'Timer set for 5 minutes','Go home':'Going to your home screen'};

const TI={spark:'M12 3l2 5.6L20 11l-6 2.4L12 19l-2-5.600L4 11l6-2.400zM19 3v4M17 5h4',palette:'M12 3a9 9 0 100 18c2 0 2-1.500 1.400-2.600-.7-1.400.2-2.900 1.800-2.900H18a3 3 0 003-3C21 6.800 17 3 12 3zM7.500 11h.01M10 7.500h.01M14.500 7.500h.01',shield:'M12 3l7.500 3v5.500c0 4.600-3.200 8-7.500 9.500-4.300-1.500-7.500-4.900-7.500-9.500V6zM8.800 12l2.200 2.200 4.200-4.400',key:'M8 11a4 4 0 100 8 4 4 0 000-8zM11 12l8-8M16 7l3 3M14 9l2 2',mic:'M12 3a3 3 0 00-3 3v5a3 3 0 006 0V6a3 3 0 00-3-3zM5.500 11a6.500 6.500 0 0013 0M12 17.500V21M9 21h6',grid:'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM17 14v6M14 17h6',bubble:'M12 3a9 9 0 11-4.500 16.800L3 21l1.200-4.500A9 9 0 0112 3zM9 12h.01M12 12h.01M15 12h.01',tap:'M9 12V5.500a1.800 1.800 0 013.600 0V11l4.500 1a2 2 0 011.500 2.300L17.500 21h-7L6 15.500c-.8-1.200.7-2.600 1.800-1.600L9 15',layers:'M12 3l9 5-9 5-9-5zM3 13l9 5 9-5',bell:'M6 16v-5a6 6 0 0112 0v5l1.500 2h-15zM10 21h4',play:'M3 7a3 3 0 013-3h12a3 3 0 013 3v10a3 3 0 01-3 3H6a3 3 0 01-3-3zM10 9l5 3-5 3z',search:'M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l4.500 4.500',timer:'M12 6a7.500 7.500 0 100 15 7.500 7.500 0 000-15zM12 9.500v4l2.500 1.500M9.500 3h5',home:'M4 11l8-7 8 7v9h-5v-6H9v6H4z',sun:'M12 8a4 4 0 100 8 4 4 0 000-8zM12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.500 1.500M17.500 17.500L19 19M19 5l-1.500 1.500M6.500 17.500L5 19',moon:'M20 14.500A8.500 8.500 0 019.500 4 8.500 8.500 0 1020 14.500z',phone:'M7 3h10a1 1 0 011 1v16a1 1 0 01-1 1H7a1 1 0 01-1-1V4a1 1 0 011-1zM11 18h2'};
const ti=n=>'<svg class="t" viewBox="0 0 24 24" aria-hidden="true"><path d="'+TI[n]+'"/></svg>';
const PAGES=[
 {h:'Meet Tarx',p:'Your voice assistant. Tap the orb to say hello.',b:()=>'<div class="tu-orb" data-tu="hello"></div><div class="tu-said" id="tuS"></div>'},
 {h:'Make it yours',p:'Changes apply as you tap.',b:()=>'<div class="tu-orb"></div><div class="tu-chips">'+['light','dark','system'].map(m=>'<button class="chip'+(themeMode()===m?' p':'')+'" data-tu="theme" data-v="'+m+'">'+ti({light:'sun',dark:'moon',system:'phone'}[m])+m[0].toUpperCase()+m.slice(1)+'</button>').join('')+'</div><div class="tu-dots">'+ACC.slice(0,8).map(c=>'<button aria-label="'+c[0]+'" class="'+(ACCNOW===c[1]?'on':'')+'" style="background:'+c[1]+'" data-tu="accent" data-v="'+c[1]+'"></button>').join('')+'</div>'},
 {h:'Let Tarx help',p:'Allow what you want to use. You can change this in Settings.',b:()=>'<div id="tuP" style="display:grid;gap:8px">'+permHtml()+'</div>'},
 {h:'Connect Gemini',p:'Paste your API key. It is saved encrypted on your phone.',b:()=>'<input class="f" id="tuKey" type="password" placeholder="'+(S.prefs.hasGeminiKey?'Key saved. Paste to replace':'Gemini API key')+'"><div class="tu-chips"><button class="chip p" data-tu="key">Save key</button><button class="chip" data-tu="get">Get a free key</button></div><div class="tu-said" id="tuS"></div>'},
 {h:'Try a command',p:'Practice only. Nothing on your phone changes.',b:()=>'<div class="tu-orb"></div><div class="tu-said" id="tuS" aria-live="polite">Pick one to say</div><div class="tu-chips">'+Object.keys(DEMO).map(k=>'<button class="chip" data-tu="say" data-v="'+k+'">'+ti({'Open YouTube':'play','Search lofi':'search','Set a 5 minute timer':'timer','Go home':'home'}[k])+k+'</button>').join('')+'</div>'},
 {h:'So much more',p:'Ten groups, from calls to research. Explore now or later from Settings.',b:()=>'<div class="tu-orb"></div><div class="tu-chips"><button class="btn g" data-gd="open">Explore every feature</button></div>'},
 {h:'The floating bubble',p:'Tap it 4 times to black out the screen. Then drag it onto ✕ to close.',b:()=>'<div class="tu-pad"><div id="tuX">'+ic('x')+'</div><button id="tuB" aria-label="Practice bubble"></button><div id="tuK" data-tu="wake">Tap to return</div></div><div class="tu-said" id="tuS">Start with 4 quick taps</div>',run:bubble}];

function bubble(){const b=$('tuB'),x=$('tuX');let s,dx=0,dy=0,n=0,last=0;
  b.onpointerdown=e=>{b.setPointerCapture(e.pointerId);s={x:e.clientX-dx,y:e.clientY-dy,m:0,ox:dx,oy:dy}};
  const near=()=>{const a=b.getBoundingClientRect(),c=x.getBoundingClientRect();return Math.hypot(a.x+a.width/2-c.x-c.width/2,a.y+a.height/2-c.y-c.height/2)<55};
  b.onpointermove=e=>{if(!s)return;dx=e.clientX-s.x;dy=e.clientY-s.y;s.m=Math.max(s.m,Math.hypot(dx-s.ox,dy-s.oy));b.style.transform='translate('+dx+'px,'+dy+'px)';x.classList.toggle('hot',near())};
  b.onpointerup=()=>{if(!s)return;if(s.m<8){n=Date.now()-last<700?n+1:1;last=Date.now();$('tuS').textContent=n<4?n+' of 4':'Blackout works. Now drag to ✕';if(n>=4){$('tuK').classList.add('on');n=0}}
    else if(near()){b.hidden=true;x.classList.remove('hot');$('tuS').textContent='Closed. You’ve got it.'}s=null}}

function show(n,dir=30){i=n;clearTimeout(timer);const P=PAGES[i];
  if(!only)save({...load(),page:i});
  root.querySelector('.tu-bar i').style.transform='scaleX('+(i+1)/PAGES.length+')';
  const body=root.querySelector('.tu-body');body.innerHTML='<span class="pl-ic tu-badge">'+ti(['spark','palette','shield','key','mic','grid','bubble'][i])+'</span><h1>'+P.h+'</h1><p>'+P.p+'</p>'+P.b();body.scrollTop=0;anim(body,dir);
  body.querySelectorAll('.tu-orb').forEach(orb);P.run&&P.run();
  root.querySelector('[data-tu=back]').hidden=only||!i;
  root.querySelector('[data-tu=next]').textContent=only?'Done':i===PAGES.length-1?'Show me around':'Continue'}

function flow(at=0,one=false){close();only=one;
  root=node('tu','<div class="tu-top"><div class="tu-bar"><i></i></div><button class="tu-link" data-tu="skip">Skip</button></div><div class="tu-body"></div><div class="tu-foot"><button class="btn g" data-tu="back">Back</button><button class="btn" data-tu="next">Continue</button></div>');
  poll=setInterval(async()=>{const box=$('tuP');if(!box)return;if(HAS)S.perms=await native('perms').catch(()=>S.perms);const h=permHtml();if(box.dataset.h!==h){box.dataset.h=h;box.innerHTML=h}},800);
  show(at)}
function close(){clearInterval(poll);clearTimeout(timer);root?.remove();root=null;spot?.remove();spot=null}
function finish(msg){close();save({done:true});tab('home');renderHome();renderSettings();toast(msg)}

const STEPS=[
 ['home','#orb','Talk to Tarx','Tap the orb, then speak.'],
 ['home','#nvfab','Live mode','Keeps the conversation going without tapping each time.'],
 ['home','#nv button[data-t=acts]','Your actions','Tap Actions to continue.',1],
 ['acts','#actTabs','Apps and controls','Saved tasks are under My apps. Quick switches are under Controls.'],
 ['acts','#nv button[data-t=chat]','Prefer typing?','Tap Chat.',1],
 ['chat','#chat .inp','Ask anything','Type a command, or use the mic beside it.'],
 ['chat','#nv button[data-t=set]','Settings','Tap Settings.',1],
 ['set','#setq','Find any setting','Search by name. You can replay this tour from the top of this screen.']];
let spot=null,k=0;
function tour(){close();k=0;
  spot=node('sp','<div id="spH"></div>'+'<div class="sp-b"></div>'.repeat(5)+'<div id="spC" role="dialog" aria-live="polite"></div>');step()}
function place(){if(!spot)return;const s=STEPS[k],t=document.querySelector(s[1]);if(!t)return;
  const a=t.getBoundingClientRect(),o=ph.getBoundingClientRect(),x=a.left-o.left-6,y=a.top-o.top-6,w=a.width+12,h=a.height+12,H=$('spH');
  H.style.width=w+'px';H.style.height=h+'px';H.style.transform='translate('+x+'px,'+y+'px)';H.style.borderRadius=Math.min(32,h/2)+'px';
  [[0,0,o.width,y],[0,y+h,o.width,o.height-y-h],[0,y,x,h],[x+w,y,o.width-x-w,h],s[4]?[0,0,0,0]:[x,y,w,h]].forEach((r,j)=>Object.assign(spot.querySelectorAll('.sp-b')[j].style,{left:r[0]+'px',top:r[1]+'px',width:Math.max(0,r[2])+'px',height:Math.max(0,r[3])+'px'}));
  const c=$('spC');c.style.top=Math.max(20,y+h/2<o.height/2?y+h+16:y-c.offsetHeight-16)+'px'}
function step(){const s=STEPS[k];tab(s[0]);const c=$('spC');
  c.innerHTML='<h3>'+s[2]+'</h3><p>'+s[3]+'</p><div class="row"><button class="tu-link" data-tu="end">End tour</button><span class="sp mut">'+(k+1)+' of '+STEPS.length+'</span>'+(k?'<button class="tu-link" data-tu="prev">Back</button>':'')+'<button class="btn" data-tu="fwd">'+(k===STEPS.length-1?'Finish':'Next')+'</button></div>';
  anim(c,0);const n=k;[30,240,520].forEach(ms=>setTimeout(()=>{if(n===k)place()},ms))}
const fwd=()=>{if(k===STEPS.length-1)return finish('You’re ready');k++;step()};
addEventListener('resize',place);
document.addEventListener('click',e=>{if(spot&&STEPS[k][4]&&e.target.closest(STEPS[k][1]))setTimeout(fwd,60)},true);

const DO={
 hello:el=>{el.classList.add('hot');$('tuS').textContent='Hello! I’m Tarx.';timer=setTimeout(()=>el.classList.remove('hot'),1400)},
 theme:(el,v)=>{setPref('theme',v);applyTheme();show(i,0)},
 accent:(el,v)=>{applyAccent(v);setPref('accent',v);root.querySelectorAll('.tu-dots button').forEach(b=>b.classList.toggle('on',b===el))},
 perm:(el,v)=>{if(!HAS){fake[v]=!fake[v];return}ACT.perm({id:v})},
 key:async()=>{const key=$('tuKey').value.trim(),out=$('tuS');if(!key){out.textContent='Paste a key first';return}out.textContent='Testing…';
   try{const r=await native('saveKey',{key});S.models=r.models;S.prefs=await native('prefs');out.textContent=r.status}catch(e){out.textContent=e.message}},
 get:()=>ACT.getKey(),
 say:(el,v)=>{clearTimeout(timer);const o=root.querySelector('.tu-orb'),out=$('tuS');o.classList.add('hot');out.textContent='Listening… “'+v+'”';
   timer=setTimeout(()=>{out.textContent='Working…';timer=setTimeout(()=>{o.classList.remove('hot');out.textContent='✓ '+DEMO[v]},900)},1000)},
 wake:el=>el.classList.remove('on'),
 next:()=>{if(only){close();return}i<PAGES.length-1?show(i+1):(save({done:false,tour:true}),tour())},
 back:()=>show(i-1,-30),
 skip:()=>only?close():finish('Replay it any time in Settings'),
 fwd,prev:()=>{k--;step()},end:()=>finish('Replay it any time in Settings')};
ph.addEventListener('click',e=>{const t=e.target.closest('[data-tu]');if(!t)return;const f=DO[t.dataset.tu];if(f)f(t,t.dataset.v)});

/* replay entry at the top of Settings */
DO.replay=()=>flow();DO.tour=tour;DO.bubble=()=>flow(PAGES.length-1,true);
const render=renderSettings;renderSettings=function(){render();const b=$('setb');if(S.sq||S.ovPage||!b||b.querySelector('.tu-re'))return;
  b.insertAdjacentHTML('afterbegin','<div class="tu-re chips"><button class="chip" data-tu="replay">Replay tutorial</button><button class="chip" data-tu="tour">Screen tour</button><button class="chip" data-tu="bubble">Bubble practice</button></div>')};
const back=window.__back;window.__back=()=>{if(sheetOpen())return back();if(spot){finish('Tour closed');return true}if(root){if(only)close();else if(i)show(i-1,-30);return true}return back()};

/* first launch: wait for boot to load preferences */
const wait=setInterval(()=>{if(!S.prefs||!S.prefs.model)return;clearInterval(wait);const st=load();renderSettings();if(st.done)return;st.tour?tour():flow(Math.min(st.page||0,PAGES.length-1))},60);
})();
