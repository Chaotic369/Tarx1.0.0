/* One day with Tarx: first-run tutorial. Scenes are data; the engine is below. */
(()=>{
const KEY='tarxDay';
const perms=async()=>await native('perms')||[];
const granted=async id=>(await perms()).some(p=>p.id===id&&p.granted);
const live=async()=>!!(await native('liveState'));
const playing=async()=>!!(await native('media',{fresh:true}))?.playing;
const timing=async()=>!!(await native('timerState'))?.active;
/* t time, c sky, h title, p line, s command, ok auto check, need permission, hook, ms orb frame time */
const SC=[
{t:'Before sunrise',c:'#1d2147',h:'Get me ready',p:'Allow what you’re comfortable with and add your Gemini key. You can change both later.',setup:1,hook:'',ms:130},
{t:'Wake',c:'#3b2a63',h:'Say hello',p:'I’m Tarx (say “tars”). Wake me.',s:'',ok:live,need:'mic',hook:'There you are. Now see how I listen.',ms:130},
{t:'Sunrise',c:'#8a4a66',h:'I’m listening',p:'Ask out loud and watch the words appear.',s:'What can you do?',need:'mic',hook:'Hearing is easy. Doing is better.',ms:70},
{t:'Morning',c:'#b26a3c',h:'Watch my hands',p:'A bolt shows every touch. Say “stop” or press Stop at any time.',s:'Open settings and scroll down slowly',need:'accessibility',hook:'You’re the boss. Music while we carry on?',ms:35},
{t:'Commute',c:'#3d7f8f',h:'Morning music',p:'Start a song, open lyrics on the music card, then drag the seek bar.',s:'Play a morning song',ok:playing,hook:'Do you need an umbrella today?',ms:50},
{t:'Noon',c:'#2f74b5',h:'Answers you can touch',p:'Slide a finger along the weather curve. Then ask for “cafes near me”.',s:'What’s the weather today?',hook:'Found something worth keeping? Put it somewhere.',ms:50},
{t:'Afternoon',c:'#2c6e63',h:'Your files',p:'I’ll make one new folder. Nothing of yours is moved or deleted.',s:'Make a folder called Tarx practice in Downloads',hook:'Now two things at once.',ms:35},
{t:'Evening',c:'#7a4b8c',h:'Two at once',p:'Watch the screen split, then say “swap them”.',s:'Split screen with Chrome and Settings',need:'accessibility',hook:'Now teach me something of yours.',ms:35},
{t:'Dusk',c:'#8c3f55',h:'Teach me',p:'Give three steps one at a time, then say “save it as my morning”. Now say “my morning” and watch.',s:'I am gonna teach you',need:'accessibility',hook:'That one was yours.',ms:70},
{t:'Night',c:'#171b45',h:'Wind down',p:'Watch the timer beside the orb. Then say “don’t say anything until I call you”.',s:'Set a two minute timer',ok:timing,need:'overlay',hook:'That was one day. What’s first tomorrow?',ms:130}];
const N=SC.length-1;
let el,i=0,poll,anim,frame=0,tried=false,base=false,won=false,busy=false,min=false;
const $q=s=>el&&el.querySelector(s),say=t=>{const m=$q('.ok');if(m)m.textContent=t};
const save=o=>{try{localStorage.setItem(KEY,JSON.stringify(o))}catch(e){}};
const load=()=>{try{return JSON.parse(localStorage.getItem(KEY))||{}}catch(e){return {}}};
const arc=n=>{const a=Math.PI*(1-n/N),x=100+90*Math.cos(a),y=48-40*Math.sin(a);
  return `<svg viewBox="0 0 200 56" role="img" aria-label="Scene ${n+1} of ${N+1}"><path d="M10 48A90 40 0 0 1 190 48" fill="none" stroke="#fff4" stroke-dasharray="2 5"/><circle cx="${x}" cy="${y}" r="7" fill="${n>7?'#e8ecff':'#ffd79a'}"/></svg>`};
async function setup(){const box=$q('#setup');if(!box)return;
  try{const want=['mic','accessibility','overlay','notifications'],list=(await perms()).filter(p=>want.includes(p.id)),key=(await native('prefs'))?.hasGeminiKey;
    const html=list.map(p=>`<button data-p="${esc(p.id)}" ${p.granted?'disabled':''}><b>${p.granted?'✓ ':'Allow '}${esc(p.title)}</b><small>${esc(p.why||'')}</small></button>`).join('')+(key?'<p>✓ Gemini key saved</p>':'<input id="key" type="password" placeholder="Paste your Gemini key" autocomplete="off"><button id="saveKey">Save key</button>');
    if(box.dataset.h===html||document.activeElement?.id==='key'||$q('#key')?.value)return;box.dataset.h=html;box.innerHTML=html;
    box.querySelectorAll('[data-p]').forEach(b=>b.onclick=()=>native('requestPerm',{id:b.dataset.p}).catch(fail));
    const k=$q('#saveKey');if(k)k.onclick=async()=>{const v=$q('#key').value.trim();if(!v)return say('Paste the key first.');try{await native('saveKey',{key:v});$q('#key').value='';say('Key saved.');setup()}catch(e){say(e.message||'Could not save the key.')}}
  }catch(e){say('Could not read the permissions. Tap Next to carry on.')}}
function show(){const s=SC[i];tried=won=busy=false;save({i});el.style.setProperty('--sky',s.c);
  el.innerHTML=`${arc(i)}<div class="orb"><img alt="" src="../orb/000.webp"></div><small>${s.t}</small><h1>${s.h}</h1><p>${s.p}</p>
  ${s.setup?'<div id="setup"></div>':`<button class="say" id="try">${s.s?'Try it: “'+s.s+'”':'Wake Tarx'}</button>`}<p class="ok" role="status"></p>
  <div class="row"><button id="quit">Close</button>${s.setup?'':'<button id="stop">Stop</button>'}<button id="next">${s.setup?'Next':'Skip'}</button></div>`;
  $q('#next').onclick=()=>{if(i<N){i++;show()}else recap()};$q('#quit').onclick=()=>{save({done:true});close()};
  if(s.setup)setup();else{$q('#try').onclick=run;$q('#stop').onclick=()=>{native('stop').catch(fail);native('liveStop').catch(fail)}}}
async function run(){const s=SC[i],n=i,here=()=>el&&i===n;if(busy)return;busy=true;
  try{
    if(s.need&&!await granted(s.need)){say('Allow this first, then tap again.');await native('requestPerm',{id:s.need});return}
    if(!(await native('prefs'))?.hasGeminiKey){i=0;show();say('Add your Gemini key first.');return}
    base=s.ok?await s.ok():false;
    if(!await live()){say('Waking up…');await native('liveStart');for(let k=0;k<20&&!await live();k++)await new Promise(r=>setTimeout(r,300));await new Promise(r=>setTimeout(r,900))}
    if(!here())return;
    if(!await live()){say('Tarx did not wake. Tap to try again.');return}
    tried=true;
    if(s.s){const b=document.createElement('div');b.className='bolt';b.textContent='⚡';$q('.orb').append(b);await native('command',{text:s.s});say('Watch the phone, then come back here.');$q('#next').textContent='It worked';
      setTimeout(()=>{if(here()&&!won)pill(true)},900)}
  }catch(e){say((e&&e.message||'That did not work.')+' Tap to try again.')}finally{if(here())busy=false}}
function win(){won=true;pill(false);say(SC[i].hook);$q('#next').textContent=i<N?'Next':'Finish'}
function pill(on){min=on;document.getElementById('dayPill')?.remove();if(el)el.style.display=on?'none':'flex';
  if(on){const p=document.createElement('button');p.id='dayPill';p.textContent='Back to your day';p.onclick=()=>pill(false);document.body.append(p)}}
function recap(){save({done:true});clearInterval(poll);el.innerHTML=`${arc(N)}<h1>Your day with Tarx</h1><div class="tiles">${SC.slice(1).map((s,n)=>`<button data-n="${n+1}"><small>${s.t}</small>${s.h}</button>`).join('')}</div><div class="row"><button id="more">Learn more</button><button id="done">Start using Tarx</button></div>`;
  el.querySelectorAll('[data-n]').forEach(b=>b.onclick=()=>open(+b.dataset.n));$q('#done').onclick=()=>{close();tab('home')};$q('#more').onclick=()=>{close();window.tarxGuide?.()}}
function close(){clearInterval(anim);clearInterval(poll);pill(false);el?.remove();el=null}
function open(at){close();i=Math.min(at||0,N);el=document.createElement('div');el.id='day';el.setAttribute('role','dialog');document.body.append(el);show();
  anim=setInterval(()=>{if(!min){const m=$q('.orb img');frame=(frame+1)%49;if(m&&frame%Math.max(1,Math.round(SC[i].ms/35))===0)m.src='../orb/'+String(frame).padStart(3,'0')+'.webp'}},35);
  poll=setInterval(async()=>{const s=SC[i],n=i;if(s.setup)return setup();if(s.ok&&tried&&!won){try{const v=await s.ok();if(!v)base=false;else if(!base&&el&&n===i)win()}catch(e){}}},1500)}
window.tarxDay=()=>open(0);
const back=window.__back;window.__back=()=>{if(el&&!min&&!sheetOpen()){if(i){i--;show()}else{save({done:true});close()}return true}return back()};
const home=document.getElementById('home');
if(home){const row=document.createElement('div');row.style.cssText='display:flex;gap:8px;justify-content:center;margin:8px';
  [['Replay your day',()=>open(0)],['Learn more',()=>window.tarxGuide?.()]].forEach(([t,f])=>{const b=document.createElement('button');b.className='chip';b.textContent=t;b.onclick=f;row.append(b)});home.append(row)}
/* the tutorial owns the first launch: stop the automatic gesture pad from covering it */
try{localStorage.tgSeen=1}catch(e){}
const was=load();if(!was.done)open(was.i);
})();
