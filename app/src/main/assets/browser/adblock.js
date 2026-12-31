/* Tarx page guard: hides ad boxes and stops pop-ups / pop-unders. Runs at document start in Tarx's browser. */
(function(){
  if(window.__tarxGuard)return;window.__tarxGuard=1;
  var O=window.__tarxAd||{ads:1,pop:1};
  var H=(location.hostname||'').toLowerCase();
  var SAFE=/(^|\.)(google\.com|googleusercontent\.com|openai\.com|chatgpt\.com|claude\.ai|anthropic\.com|microsoft\.com|live\.com|microsoftonline\.com|apple\.com|paypal\.com|github\.com)$/;

  if(O.ads&&!SAFE.test(H)){
    var SEL=['ins.adsbygoogle','.adsbygoogle','[id^="google_ads_"]','[id^="div-gpt-ad"]','iframe[id^="google_ads_iframe"]',
      'iframe[src*="doubleclick.net"]','iframe[src*="googlesyndication.com"]','iframe[src*="adnxs.com"]','[data-google-query-id]',
      '[aria-label="Advertisement"]','[id^="taboola-"]','.OUTBRAIN','.trc_related_container','.advertisement'];
    var css=function(){
      if(document.getElementById('tarx-cos'))return;
      var h=document.head||document.documentElement;if(!h)return;
      var s=document.createElement('style');s.id='tarx-cos';s.textContent=SEL.join(',')+'{display:none!important}';h.appendChild(s)};
    css();document.addEventListener('DOMContentLoaded',css);
  }

  if(O.pop&&!SAFE.test(H)){
    var lastTap=0,lastEl=null;
    var mark=function(e){if(e.isTrusted){lastTap=Date.now();lastEl=e.target}};
    addEventListener('click',mark,true);addEventListener('touchend',mark,true);addEventListener('keydown',mark,true);
    var root=function(h){var p=String(h||'').split('.');return p.slice(-2).join('.')};
    var dummy=function(){return{closed:true,focus:function(){},blur:function(){},close:function(){},postMessage:function(){},location:{href:'about:blank'},document:{write:function(){},close:function(){}}}};
    var realOpen=window.open;
    window.open=function(u){
      var url=null;try{url=new URL(u||'about:blank',location.href)}catch(x){}
      var same=url&&root(url.hostname)===root(H);
      var fresh=Date.now()-lastTap<1000;
      var onLink=lastEl&&lastEl.closest&&lastEl.closest('a,button,[role=button],input,summary,label');
      if(fresh&&(onLink||same))return realOpen.apply(this,arguments);
      return dummy()};
    /* a script clicking a hidden link (pop-under trick) is not a real tap */
    var realClick=HTMLElement.prototype.click;
    HTMLElement.prototype.click=function(){
      if(this.tagName==='A'&&this.target==='_blank'&&Date.now()-lastTap>1000){
        try{var u=new URL(this.href,location.href);if(root(u.hostname)!==root(H))return}catch(x){}}
      return realClick.apply(this,arguments)};
    /* alert / confirm / prompt spam: the first one in a few seconds shows, the rest are dropped */
    var stamp=0,wrap=function(n,ret){var f=window[n];if(!f)return;
      window[n]=function(){var t=Date.now();if(t-stamp<4000&&t-lastTap>1000)return ret;stamp=t;return f.apply(window,arguments)}};
    wrap('alert');wrap('confirm',false);wrap('prompt',null);
  }
})();
