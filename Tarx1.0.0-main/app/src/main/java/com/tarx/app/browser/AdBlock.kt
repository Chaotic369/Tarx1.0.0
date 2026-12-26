package com.tarx.app.browser

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** YouTube ad blocking for Tarx's own web views: drops ad data before the player reads it, and skips any ad that still starts. */
object AdBlock {
    private val JS = """
(function(){
  if(window.__tarxAds)return;window.__tarxAds=1;
  var KEYS=['adPlacements','adSlots','playerAds','adBreakHeartbeatParams'];
  function clean(o){
    if(o&&typeof o==='object'){
      KEYS.forEach(function(k){delete o[k]});
      if(o.playerResponse)KEYS.forEach(function(k){delete o.playerResponse[k]});
    }
    return o}
  var parse=JSON.parse;JSON.parse=function(){return clean(parse.apply(this,arguments))};
  var json=Response.prototype.json;Response.prototype.json=function(){return json.apply(this,arguments).then(clean)};
  var first;Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,get:function(){return first},set:function(x){first=clean(x)}});
  var muted=false;
  setInterval(function(){
    var p=document.querySelector('.html5-video-player'),v=document.querySelector('video');
    if(v&&p&&p.classList.contains('ad-showing')){
      if(!v.muted){v.muted=true;muted=true}
      if(isFinite(v.duration))v.currentTime=v.duration;
      var s=document.querySelector('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-skip-ad-button');if(s)s.click();
    }else if(v&&muted){v.muted=false;muted=false}
    if(!document.getElementById('tarx-noads')&&document.head){
      var c=document.createElement('style');c.id='tarx-noads';
      c.textContent='ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,ytm-promoted-video-renderer,ad-slot-renderer,ytd-ad-slot-renderer,.ytp-ad-overlay-container,#masthead-ad{display:none!important}';
      document.head.appendChild(c)}
  },200);
})();
"""

    fun install(web: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching { WebViewCompat.addDocumentStartJavaScript(web, JS, setOf("https://youtube.com", "https://*.youtube.com")) }
    }
}
