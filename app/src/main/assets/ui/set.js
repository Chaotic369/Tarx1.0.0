/* every settings section: summaries, attention dots, one open at a time, short descriptions, undo */
(()=>{
let snap={},timer=0;
const bar=document.createElement('button');bar.id='undo';bar.hidden=true;document.body.appendChild(bar);
const save=sp;
sp=function(k,v){const prev=snap[k]??(typeof v==='boolean'?!v:undefined);
  if(prev!==undefined&&prev!==v&&['boolean','number','string'].includes(typeof prev)&&!/key|pin|pass|accent|overlay/i.test(k)){
    const name=document.querySelector('#setb [data-k="'+k+'"]')?.closest('.row')?.querySelector('.sp>div')?.textContent||'Setting';
    bar.textContent=name+' changed · Undo';bar.hidden=false;clearTimeout(timer);timer=setTimeout(()=>bar.hidden=true,5000);
    bar.onclick=()=>{bar.hidden=true;S.prefs[k]=prev;snap[k]=prev;save(k,prev).then(()=>{applyTheme();renderSettings()});renderSettings()}}
  return save(k,v)};
function decorate(){const p=S.prefs||{};snap={...p};
  const warn={Gemini:!p.hasGeminiKey,Permissions:(S.perms||[]).some(x=>x.group==='core'&&!x.granted),'Service health':S.health&&S.health.show};
  document.querySelectorAll('#setb .acch').forEach(h=>{h.classList.toggle('warn',!!warn[h.dataset.s]);
    if(h.querySelector('.accv'))return;const c=h.parentElement,n=c.querySelectorAll('.sw').length;
    const v=n?c.querySelectorAll('.sw.on').length+'/'+n+' on':c.querySelector('.chips .chip.p')?.textContent;
    if(v){const e=document.createElement('span');e.className='accv';e.textContent=v;h.querySelector('b').after(e)}})}
const render=renderSettings;
renderSettings=function(){render();try{decorate()}catch(e){}};
const open=ACT.sec;
ACT.sec=(d,el)=>{const opening=!S.sec.has(d.s);
  if(opening&&!S.sq){S.sec.clear();document.querySelectorAll('#setb .acc.open').forEach(c=>c.classList.remove('open'))}
  open(d,el);if(opening)setTimeout(()=>el.parentElement?.scrollIntoView({block:'nearest',behavior:'smooth'}),120)};
addEventListener('click',e=>{e.target.closest('#setb .mut')?.classList.toggle('all')});
try{renderSettings()}catch(e){}
})();
