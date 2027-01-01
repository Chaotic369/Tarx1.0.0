/* Home music card: the same layout and look as the overlay card (browser/MusicCard.kt). */
(()=>{
const old=document.querySelector('#home .np');
if(!old)return;
const svg=(d,fill)=>'<svg viewBox="0 0 24 24" fill="'+(fill?'currentColor':'none')+'" stroke="currentColor" stroke-width="'+(fill?1.2:2)+'" stroke-linecap="round" stroke-linejoin="round"><path d="'+d+'"/></svg>';
const LOOP='M17,3 L20,6 L17,9 M4,11 V10 A4,4 0 0 1 8,6 H20 M7,21 L4,18 L7,15 M20,13 V14 A4,4 0 0 1 16,18 H4',ONCE=LOOP+' M10.8,10.6 L12.4,9.6 V14.6';
const PLAY='M8 5 L19 12 L8 19 Z',PAUSE='M8 5 H10 V19 H8 Z M14 5 H16 V19 H14 Z',PREV='M18 6 L9 12 L18 18 Z M6 6 V18',NEXT='M6 6 L15 12 L6 18 Z M18 6 V18';
const NOTE='M9 18 V5 L20 3 V16 M9 18 a3 2.5 0 1 1 -3 -2.5 a3 2.5 0 0 1 3 2.5 M20 16 a3 2.5 0 1 1 -3 -2.5 a3 2.5 0 0 1 3 2.5';
const FULL='M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15',SHUT='M6 6 L18 18 M18 6 L6 18';
const btn=(id,label,d,fill)=>'<button id="'+id+'" aria-label="'+label+'">'+svg(d,fill)+'</button>';
const box=document.createElement('div');box.id='mc';box.hidden=true;
box.innerHTML='<img id="mcbg" alt="" hidden><i id="mcshade"></i><div id="mchead"><div id="mcart"></div><div id="mcmeta"><div id="mcname"></div><div id="mcby"></div></div>'+btn('mcx','Close',SHUT)+'</div>'
  +'<div id="mcbar"><i></i></div><div id="mcrow">'+btn('mcrep','Repeat: off, loop, once',LOOP)+btn('mcprev','Previous',PREV,1)+btn('mcplay','Play or pause',PLAY,1)+btn('mcnext','Next',NEXT,1)+btn('mcfull','Full screen',FULL)+'</div>';
old.after(box);
/* tap the card to minimise or open it; the choice is remembered */
let big=false;try{big=localStorage.getItem('tarx.mcBig')==='1'}catch(e){}
const size=()=>box.classList.toggle('mini',!big);size();
const $m=id=>box.querySelector('#'+id),fill=$m('mcbar').firstChild;
/* the old card keeps doing the song polling; this one shows what it found */
let key='',art='';
function paint(){
  const show=!old.hidden;
  if(box.hidden===show)box.hidden=!show;
  if(!show)return;
  const img=old.querySelector('#npa img'),src=img?img.getAttribute('src'):'';
  const name=old.querySelector('#npn').textContent,by=old.querySelector('#nps').textContent;
  const playing=!!ph.classList.contains('musicon');
  const k=name+'|'+by;
  if(k!==key){key=k;$m('mcname').textContent=name;$m('mcby').textContent=by}
  if(src!==art||!$m('mcart').firstChild){art=src;$m('mcart').innerHTML=src?'<img alt="" src="'+src+'">':svg(NOTE);box.classList.toggle('art',!!src);const bg=$m('mcbg');bg.hidden=!src;if(src)bg.src=src;else bg.removeAttribute('src')}
  fill.style.width=old.querySelector('#nppg').style.width||'0%';
  /* the old play button holds the latest play / pause state */
  const paused=old.querySelector('#npp').dataset.pl!=='1';
  if($m('mcplay').dataset.p!==String(paused)){$m('mcplay').dataset.p=paused;$m('mcplay').innerHTML=svg(paused?PLAY:PAUSE,1)}
}
const ph=document.getElementById('ph');
function repeat(mode){const b=$m('mcrep');b.innerHTML=svg(mode===2?ONCE:LOOP);b.classList.toggle('off',!mode)}
let shown=0;
const askRepeat=tap=>{if(HAS)native('mediaRepeat',{tap}).then(repeat).catch(()=>{});else if(tap){shown=(shown+1)%3;repeat(shown)}else repeat(shown)};
box.addEventListener('click',e=>{
  const b=e.target.closest('button');e.stopPropagation();
  if(!b){big=!big;try{localStorage.setItem('tarx.mcBig',big?'1':'0')}catch(x){}
    const from=box.offsetHeight;size();const to=box.offsetHeight;
    if(box.animate)box.animate([{height:from+'px'},{height:to+'px'}],{duration:220,easing:'ease-out'});return}
  if(b.id==='mcx')ACT.mClose();
  else if(b.id==='mcprev')ACT.mPrev();
  else if(b.id==='mcnext')ACT.mNext();
  else if(b.id==='mcplay')ACT.mPlay();
  else if(b.id==='mcrep')askRepeat(true);
  else if(b.id==='mcfull'&&HAS)native('mediaFull').then(ok=>{if(!ok)toast('Full screen needs a playing song and the overlay permission')}).catch(fail);
  paint();
});
askRepeat(false);
setInterval(()=>{if(!document.hidden){paint();if(!box.hidden&&HAS)askRepeat(false)}},500);
paint();
})();
