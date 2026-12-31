/* Icons on settings toggle rows */
(()=>{const MAP=[[/volume|audio|speak/i,'vol'],[/mic|listen|wake|voice/i,'mic'],[/pin|pass|lock|confirm|ask/i,'lock'],[/block|safe|ad/i,'shield'],[/float|overlay|button|bubble/i,'layers'],[/screen|stream/i,'grid'],[/time|log|silence/i,'clock'],[/save|learn|memory/i,'book'],[/fast|turbo|speed/i,'zap']];
function deco(){document.querySelectorAll('#setb .row>.sw').forEach(w=>{const r=w.parentElement;if(r.querySelector('.pl-ic'))return;
  const t=r.querySelector('.sp>div')?.textContent||r.textContent,n=(MAP.find(m=>m[0].test(t))||[0,'sliders'])[1];
  r.insertAdjacentHTML('afterbegin','<span class="pl-ic">'+ic(n)+'</span>')})}
const b=document.getElementById('setb');if(b){new MutationObserver(deco).observe(b,{childList:true,subtree:true});deco()}})();
