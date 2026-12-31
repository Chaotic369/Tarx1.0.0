/* Feature guide: every feature by category. Seen items are kept in localStorage 'tarx.seen'. */
(()=>{
const ph=$('ph');
/* [icon, colour, title, "name~what it does~what to say or where to find it"] */
const CATS=[
['mic','violet','Talking to Tarx',['Tap to talk~Tap the orb and speak~Tap the orb','Live mode~A continuous conversation~The wave button beside the menu','Instant mode~Commands run the moment you finish~“Open YouTube”','On-device voice~Uses your phone’s recogniser and voice~Settings › Live mode','Wake word~Call Tarx by name~“Tarx”','Triggers~Volume keys, Quick Settings tile, floating button or assistant~Settings › Triggers','Sound triggers~Map a recorded sound to an action~Settings › Sound triggers','Voice and humour~Choose the voice and how funny it is~“Humour 75 percent”']],
['grid','blue','Phone control',['Open apps~Launch anything installed~“Open WhatsApp”','Tap, type and scroll~Works the screen for you~“Scroll down”','Gestures~Long-press, double-tap, pinch and drag~“Zoom in”','Read the screen~Looks at what is showing~“What’s on my screen?”','Copy and paste~Select, copy, cut and paste text~“Copy that”','System controls~Volume, brightness and more~“Brightness to 40 percent”','Settings shortcuts~Jump to a settings page~“Open Wi-Fi settings”','Split screen~Split, swap and float windows~“Split screen”']],
['chat','teal','Calls and messages',['Calls~Calls a contact or number at once~“Call Rahul”','Messages~Writes and sends in your apps~“Message Rahul I’m on my way”','Confirm before sending~Ask first, if you turn it on~Settings › Sending and speed']],
['play','rose','Music and video',['Play songs~In Tarx or your music app~“Play lofi”','Choose a player~Tarx, YouTube, YT Music, Spotify, Brave~“Use Tarx direct”','Playback~Pause and resume~“Pause”','Lyrics panel~Scrolling lyrics with seek bar~Lyrics button on the music card','Audio quality~Pick the bitrate~Settings › Music']],
['search','amber','Web and research',['Ask the web~Looks it up and answers~“Will it rain today?”','Smart cards~Graphs, timelines, steps and photos~“Show the graph”','Place research~Compares places and distances~“Research cafés near me”','Picture search~Tap a photo to enlarge~“Show photos of Hampi”','Ad and popup blocking~In Tarx’s browser~Settings › Ads and popups']],
['book','green','Tasks and time',['Timer and stopwatch~A small floating timer~“Set a 5 minute timer”','Blackout mode~Black screen with timer and to-dos~“Blackout”','To-do lists~Everyday, weekend and long-term~“Add milk to my list”','Life notebook~Remembers goals, plans and routine~“My goal this month is…”','Check-ins~An optional short line after unlock~Settings › Tarx check-ins']],
['spark','indigo','Teach and automate',['Saved skills~Repeat a task in one step~“Save this”','Fix a mistake~Drops the wrong steps~“No, wrong”','My apps actions~Your own commands per app~Actions › My apps','Human touch~Teach your own gestures~Settings › Human touch','Memory rules~Tell it how you like things~Settings › Safety']],
['folder','slate','Files and developer',['File manager~Browse, select and organise~“Open my downloads”','Smart folders~Images, videos, large files, APKs~File manager shortcuts','Dev mode~Edits code with an AI app, then builds~Developer feature']],
['layers','violet','Overlays and look',['Floating bubble~Stays over other apps~4 taps for blackout, drag to ✕','Overlay style~Colour, opacity, corners, size~Settings › Overlays','Widgets and pop-ups~Choose what shows~Settings › Overlays','Theme and accent~Light, dark and your colour~Settings › Look']],
['shield','green','Privacy and safety',['What leaves your phone~Screen text and screenshots may be sent to the AI when needed~Accessibility notice','Risky actions~Asks before delete or uninstall you didn’t request~Settings › Safety','Encrypted PIN~Optional auto-fill on pay screens~Settings › Safety','Backup and export~Keep your data~Settings › Cloud backup and Data','Permissions~Allow only what you use~Settings › Permissions']]];
const total=CATS.reduce((n,c)=>n+c[3].length,0);
let seen;try{seen=new Set(JSON.parse(localStorage.getItem('tarx.seen'))||[])}catch(e){seen=new Set()}
let el=null,cat=null,timer=0;
const calm=()=>matchMedia('(prefers-reduced-motion:reduce)').matches;
const count=c=>c[3].filter(f=>seen.has(f.split('~')[0])).length;
const ring=p=>'<svg class="gd-ring" viewBox="0 0 36 36"><circle cx="18" cy="18" r="15"/><circle class="v" cx="18" cy="18" r="15" pathLength="100" style="--p:'+Math.round(p*100)+'"/></svg>';
const stagger=()=>{if(!calm())el.querySelectorAll('.gd-in').forEach((n,j)=>n.animate([{opacity:0,transform:'translateY(18px) scale(.96)'},{opacity:1,transform:'none'}],{duration:420,delay:Math.min(j,9)*45,easing:'cubic-bezier(.2,1.2,.3,1)',fill:'backwards'}))};
const item=(f,j)=>{const[n,d,s]=f.split('~');return '<div class="gd-item gd-in'+(seen.has(n)?' seen':'')+'"><button data-gd="item" data-v="'+j+'" aria-expanded="false"><i></i><span><b>'+n+'</b><small>'+d+'</small></span>'+ic('chev')+'</button><div class="gd-more"><div><div class="gd-say">'+s+'</div>'+(s[0]==='“'?'<button class="chip p" data-gd="try" data-v="'+j+'">'+ic('play')+' See it</button>':'')+'</div></div></div>'};
function head(title){return '<div class="gd-head"><button class="chip icbtn" data-gd="back" aria-label="Back">'+ic('back')+'</button><h2>'+title+'</h2></div>'}
function hub(){cat=null;clearTimeout(timer);
  el.innerHTML=head('What Tarx can do')+'<div class="gd-body"><div class="gd-sum gd-in"><div class="gd-big">'+ring(seen.size/total)+'<b>'+seen.size+'</b></div><span>of '+total+' features explored</span></div><input class="f gd-in" id="gdQ" type="search" placeholder="Search features" aria-label="Search features"><div id="gdR" class="gd-list"></div><div class="gd-grid">'
  +CATS.map((c,j)=>'<button class="gd-card gd-in" style="--c:var(--c-'+c[1]+')" data-gd="cat" data-v="'+j+'"><span class="gd-ic">'+ic(c[0])+'</span><b>'+c[2]+'</b><small>'+count(c)+' of '+c[3].length+'</small><em style="transform:scaleX('+count(c)/c[3].length+')"></em></button>').join('')+'</div></div>';
  $('gdQ').oninput=e=>{const q=e.target.value.trim().toLowerCase();el.querySelector('.gd-grid').hidden=!!q;
    const hits=[];if(q)CATS.forEach((c,ci)=>c[3].forEach((f,j)=>{if(f.toLowerCase().includes(q))hits.push('<button class="gd-hit" data-gd="cat" data-v="'+ci+'" data-open="'+j+'"><b>'+f.split('~')[0]+'</b><small>'+c[2]+'</small></button>')}));
    $('gdR').innerHTML=q?hits.join('')||'<p class="mut">Nothing matches. Try “music” or “timer”.</p>':''};
  stagger()}
function view(j,from,open){cat=CATS[j];
  el.innerHTML=head(cat[2])+'<div class="gd-body" style="--c:var(--c-'+cat[1]+')"><div class="gd-stage gd-in"><i></i><i></i><span class="gd-ic">'+ic(cat[0])+'</span><p id="gdS" aria-live="polite">Tap a feature to learn it</p></div><div class="gd-list">'+cat[3].map(item).join('')+'</div>'
  +'<button class="btn gd-in" data-gd="cat" data-v="'+(j+1)%CATS.length+'">Next: '+CATS[(j+1)%CATS.length][2]+'</button></div>';
  if(from&&!calm()){const r=from.getBoundingClientRect(),o=ph.getBoundingClientRect(),at=(r.left+r.width/2-o.left)+'px '+(r.top+r.height/2-o.top)+'px';
    el.animate([{clipPath:'circle(0 at '+at+')'},{clipPath:'circle(150% at '+at+')'}],{duration:480,easing:'cubic-bezier(.4,0,.2,1)'})}
  stagger();if(open!=null)el.querySelector('[data-gd=item][data-v="'+open+'"]').click()}
function burst(){if(calm())return;for(let j=0;j<28;j++){const d=document.createElement('i');d.className='gd-dot';d.style.background=ACC[j%8][1];el.appendChild(d);const a=j/28*6.283,r=90+Math.random()*110;
  d.animate([{transform:'none',opacity:1},{transform:'translate('+Math.cos(a)*r+'px,'+Math.sin(a)*r+'px) scale(.2)',opacity:0}],{duration:800,easing:'cubic-bezier(.1,.8,.3,1)'}).onfinish=()=>d.remove()}}
function open(){if(el)return;el=document.createElement('div');el.id='gd';['pointerdown','pointermove','pointerup','touchstart','touchmove','touchend'].forEach(n=>el.addEventListener(n,e=>e.stopPropagation(),{passive:true}));ph.appendChild(el);hub()}
function close(){clearTimeout(timer);el?.remove();el=null}
ph.addEventListener('click',e=>{const t=e.target.closest('[data-gd]');if(!t)return;const a=t.dataset.gd,v=+t.dataset.v;
  if(a==='open')return open();if(a==='back')return cat?hub():close();if(a==='cat')return view(v,t,t.dataset.open);
  if(a==='item'){const box=t.parentNode,on=!box.classList.contains('open');el.querySelectorAll('.gd-item').forEach(n=>{n.classList.remove('open');n.firstChild.setAttribute('aria-expanded','false')});
    box.classList.toggle('open',on);t.setAttribute('aria-expanded',on);const n=cat[3][v].split('~')[0];
    if(!seen.has(n)){seen.add(n);box.classList.add('seen');try{localStorage.setItem('tarx.seen',JSON.stringify([...seen]))}catch(x){}if(count(cat)===cat[3].length){burst();$('gdS').textContent='You know all of '+cat[2]}}}
  if(a==='try'){clearTimeout(timer);const s=cat[3][v].split('~')[2],out=$('gdS'),stage=el.querySelector('.gd-stage');let k=0;stage.classList.add('live');el.querySelector('.gd-body').scrollTo({top:0,behavior:'smooth'});
    (function type(){out.textContent=s.slice(0,++k);if(k<s.length)timer=setTimeout(type,35);else timer=setTimeout(()=>{out.textContent='✓ Practice only, nothing ran';stage.classList.remove('live')},1100)})()}});
const back=window.__back;window.__back=()=>{if(el&&!sheetOpen()){cat?hub():close();return true}return back()};
const render=renderSettings;renderSettings=function(){render();const row=$('setb')?.querySelector('.tu-re');if(row&&!row.querySelector('[data-gd]'))row.insertAdjacentHTML('afterbegin','<button class="chip p" data-gd="open">Feature guide</button>')};
})();
