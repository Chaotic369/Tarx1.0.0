/* Startup tutorial + spotlight tour. State lives in localStorage 'tarx.tour'. */
(()=>{
const ph=$('ph'),KEY='tarx.tour';
const load=()=>{try{return JSON.parse(localStorage.getItem(KEY))||{}}catch(e){return{}}};
const save=o=>{try{localStorage.setItem(KEY,JSON.stringify(o))}catch(e){}};
let root=null,i=0,poll=0;
const node=(id,html)=>{const d=document.createElement('div');d.id=id;d.innerHTML=html;
  ['pointerdown','pointermove','pointerup','touchstart','touchmove','touchend'].forEach(n=>d.addEventListener(n,e=>e.stopPropagation(),{passive:true}));ph.appendChild(d);return d};
const setPref=(k,v)=>{S.prefs[k]=v;native('setPref',{key:k,value:v}).catch(fail)};
const fake={};
const PERM={mic:['Microphone','So Tarx can hear you'],accessibility:['Accessibility','So Tarx can tap, type and scroll'],overlay:['Show over apps','For the floating bubble'],notifications:['Notifications','For replies and reminders']};
const perms=()=>Object.keys(PERM).map(id=>({id,granted:HAS?!!(S.perms.find(x=>x.id===id)||{}).granted:!!fake[id],has:!HAS||S.perms.some(x=>x.id===id)})).filter(x=>x.has);
const permHtml=()=>perms().map(x=>'<div class="tu-row"><span class="pl-ic">'+ti({mic:'mic',accessibility:'tap',overlay:'layers',notifications:'bell'}[x.id])+'</span><div><b>'+PERM[x.id][0]+'</b><small>'+PERM[x.id][1]+'</small></div><button class="sw'+(x.granted?' on':'')+'" role="switch" aria-checked="'+x.granted+'" aria-label="'+PERM[x.id][0]+'" data-tu="perm" data-v="'+x.id+'"></button></div>').join('');
const TI={spark:'M12 3l2 5.6L20 11l-6 2.4L12 19l-2-5.600L4 11l6-2.400zM19 3v4M17 5h4',palette:'M12 3a9 9 0 100 18c2 0 2-1.500 1.400-2.600-.7-1.400.2-2.900 1.800-2.900H18a3 3 0 003-3C21 6.800 17 3 12 3zM7.500 11h.01M10 7.500h.01M14.500 7.500h.01',shield:'M12 3l7.500 3v5.500c0 4.600-3.200 8-7.500 9.500-4.300-1.500-7.500-4.900-7.500-9.500V6zM8.800 12l2.200 2.200 4.200-4.400',key:'M8 11a4 4 0 100 8 4 4 0 000-8zM11 12l8-8M16 7l3 3M14 9l2 2',mic:'M12 3a3 3 0 00-3 3v5a3 3 0 006 0V6a3 3 0 00-3-3zM5.500 11a6.500 6.500 0 0013 0M12 17.500V21M9 21h6',grid:'M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM17 14v6M14 17h6',bubble:'M12 3a9 9 0 11-4.500 16.800L3 21l1.200-4.500A9 9 0 0112 3zM9 12h.01M12 12h.01M15 12h.01',tap:'M9 12V5.500a1.800 1.800 0 013.600 0V11l4.500 1a2 2 0 011.500 2.300L17.500 21h-7L6 15.500c-.8-1.200.7-2.600 1.800-1.600L9 15',layers:'M12 3l9 5-9 5-9-5zM3 13l9 5 9-5',bell:'M6 16v-5a6 6 0 0112 0v5l1.500 2h-15zM10 21h4',play:'M3 7a3 3 0 013-3h12a3 3 0 013 3v10a3 3 0 01-3 3H6a3 3 0 01-3-3zM10 9l5 3-5 3z',search:'M11 4a7 7 0 100 14 7 7 0 000-14zM16 16l4.500 4.500',timer:'M12 6a7.500 7.500 0 100 15 7.500 7.500 0 000-15zM12 9.500v4l2.500 1.500M9.500 3h5',home:'M4 11l8-7 8 7v9h-5v-6H9v6H4z',sun:'M12 8a4 4 0 100 8 4 4 0 000-8zM12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.500 1.500M17.500 17.500L19 19M19 5l-1.500 1.500M6.500 17.500L5 19',moon:'M20 14.500A8.500 8.500 0 019.500 4 8.500 8.500 0 1020 14.500z',phone:'M7 3h10a1 1 0 011 1v16a1 1 0 01-1 1H7a1 1 0 01-1-1V4a1 1 0 011-1zM11 18h2'};
const ti=n=>'<svg class="t" viewBox="0 0 24 24" aria-hidden="true"><path d="'+TI[n]+'"/></svg>';
const line=(icon,h,p)=>'<div class="tu-row"><span class="pl-ic">'+ti(icon)+'</span><div><b>'+h+'</b><small>'+p+'</small></div></div>';
const live='<div class="tu-live"><canvas class="tu-orbcv" aria-hidden="true"></canvas></div>';
const say=(q,p)=>'<li><b>“'+q+'”</b><span>'+p+'</span></li>';
const PAGES=[
 {h:'Hi, I’m Tarx',p:'Your phone, run by your voice. Just say it.',hero:1,b:()=>'<ul class="tu-say">'+say('Open camera','Opens apps and taps for you')+say('5 minute timer lagao','Understands Hindi and English')+say('Play my favourite song','Finds and plays music')+'</ul>'},
 {h:'Talk to Tarx',p:'Three things to know.',orb:1,b:()=>live+line('mic','Tap the ring','Speak after you tap it')+line('play','Say what you want done','“Open YouTube” or “Set a 5 minute timer”')+line('bubble','Floating bubble','Drag it onto ✕ to close it')},
 {h:'Allow access',p:'Turn on only what you want. You can change this in Settings.',b:()=>'<div id="tuP">'+permHtml()+'</div>'},
 {h:'Connect Gemini',p:'Paste your API key. It is saved encrypted on your phone.',b:()=>'<input class="f" id="tuKey" type="password" placeholder="'+(S.prefs.hasGeminiKey?'Key saved. Paste to replace':'Gemini API key')+'"><div class="tu-chips"><button class="chip p" data-tu="key">Save key</button><button class="chip" data-tu="get">Get a free key</button></div><div class="tu-said" id="tuS"></div>'},
 {h:'Choose a look',p:'That is all. Start when ready.',b:()=>'<div class="tu-chips">'+['light','dark','system'].map(m=>'<button class="chip'+(themeMode()===m?' p':'')+'" data-tu="theme" data-v="'+m+'">'+ti({light:'sun',dark:'moon',system:'phone'}[m])+m[0].toUpperCase()+m.slice(1)+'</button>').join('')+'</div>'}];
function show(n){i=n;const P=PAGES[i];save({...load(),page:i});
  root.querySelector('.tu-bar i').style.transform='scaleX('+(i+1)/PAGES.length+')';
  root.classList.toggle('hero',!!P.hero);
  const b=root.querySelector('.tu-body');b.innerHTML=(P.hero?live:'<small class="tu-n">Step '+i+' of '+(PAGES.length-1)+'</small>')+'<h1>'+P.h+'</h1><p>'+P.p+'</p>'+P.b();b.scrollTop=0;
  root.querySelector('[data-tu=back]').hidden=!i;
  root.querySelector('[data-tu=next]').textContent=i===PAGES.length-1?'Start using Tarx':i?'Continue':'Set up Tarx'}
function close(){clearInterval(poll);root?.remove();root=null}
function flow(at=0){close();
  root=node('tu','<div class="tu-top"><div class="tu-bar"><i></i></div><button class="tu-link" data-tu="skip">Skip</button></div><div class="tu-body"></div><div class="tu-foot"><button class="btn g" data-tu="back">Back</button><button class="btn" data-tu="next">Continue</button></div>');
  poll=setInterval(async()=>{const box=$('tuP');if(!box)return;if(HAS)S.perms=await native('perms').catch(()=>S.perms);const h=permHtml();if(box.dataset.h!==h){box.dataset.h=h;box.innerHTML=h}},800);
  show(at)}
function finish(){close();save({done:true});tab('home');renderHome();renderSettings()}
const DO={
 theme:(el,v)=>{setPref('theme',v);applyTheme();show(i)},
 perm:(el,v)=>{if(!HAS){fake[v]=!fake[v];return}ACT.perm({id:v})},
 key:async()=>{const key=$('tuKey').value.trim(),out=$('tuS');if(!key){out.textContent='Paste a key first';return}out.textContent='Testing…';
   try{const r=await native('saveKey',{key});S.models=r.models;S.prefs=await native('prefs');out.textContent=r.status}catch(e){out.textContent=e.message}},
 get:()=>ACT.getKey(),
 next:()=>i<PAGES.length-1?show(i+1):finish(),
 back:()=>show(i-1),
 skip:finish,
 replay:()=>flow()};
ph.addEventListener('click',e=>{const t=e.target.closest('[data-tu]');if(!t)return;const f=DO[t.dataset.tu];if(f)f(t,t.dataset.v)});
const render=renderSettings;renderSettings=function(){render();const b=$('setb');if(S.sq||S.ovPage||!b||b.querySelector('.tu-re'))return;
  b.insertAdjacentHTML('afterbegin','<div class="tu-re chips"><button class="chip" data-tu="replay">Replay tutorial</button></div>')};
const back=window.__back;window.__back=()=>{if(!sheetOpen()&&root){if(i)show(i-1);return true}return back()};
const wait=setInterval(()=>{if(!S.prefs||!S.prefs.model)return;clearInterval(wait);const st=load();renderSettings();if(!st.done)flow(Math.min(st.page||0,PAGES.length-1))},60);
})();
