/* Learn more: short side quests, each with one thing to try. */
(()=>{
const Q=[['Calls and messages','Say “draft a message to …”. Turn on Confirm before sending in Settings first, then cancel.'],
['Instant mode','Turn it on in Settings, then say “open YouTube”, “search lofi”, “go home” back to back.'],
['Offline voice','Turn on Offline only and ask it to open an app.'],
['Sound triggers','In Settings, record a clap five times and map it to the torch.'],
['Shortcuts','Try the floating mic button, or press Volume Down twice.'],
['Gestures','Record your own touches in Settings, then say “zoom in” on a photo.'],
['Humour','Say “humour extreme”, ask something, then say “be serious”.'],
['It didn’t hear me','Check the mic permission, then tap the orb and speak again.'],
['It tapped the wrong thing','Say “no, wrong” or “galat”.'],
['Something stopped working','Open Settings, then App health.']];
let el;
const close=()=>{el?.remove();el=null};
window.tarxGuide=()=>{close();el=document.createElement('div');el.id='day';el.style.setProperty('--sky','#1d2147');
  el.innerHTML='<h1>Learn more</h1>'+Q.map(q=>`<details><summary>${q[0]}</summary><p>${q[1]}</p></details>`).join('')+'<div class="row"><button>Close</button></div>';
  el.querySelector('.row button').onclick=close;document.body.append(el)};
const back=window.__back;window.__back=()=>{if(el){close();return true}return back()};
})();
