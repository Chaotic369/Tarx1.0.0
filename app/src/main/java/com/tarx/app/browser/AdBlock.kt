package com.tarx.app.browser

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ad, tracker and pop-up blocking for Tarx's own web views.
 * - ads: known ad and tracker hosts are dropped before they load, ad boxes are hidden, YouTube ads are skipped
 * - popups: window.open without a real tap, hidden-link pop-unders and redirects to ad hosts are stopped
 * Network blocking follows the switch at once; the page scripts follow it for pages opened afterwards.
 */
object AdBlock {
    private val count = AtomicInteger()
    val blocked: Int get() = count.get()

    private fun prefs(c: Context) = c.getSharedPreferences("tarx_browser", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("ads", true)
    fun popups(c: Context) = prefs(c).getBoolean("popups", true)
    fun set(c: Context, key: String, v: Boolean) { prefs(c).edit().putBoolean(key, v).apply() }

    // Hosts that only ever serve ads or trackers. A host matches itself and every subdomain.
    private val HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com", "2mdn.net",
        "adnxs.com", "adsrvr.org", "advertising.com", "amazon-adsystem.com", "criteo.com", "criteo.net",
        "pubmatic.com", "rubiconproject.com", "openx.net", "casalemedia.com", "smartadserver.com", "adform.net",
        "moatads.com", "scorecardresearch.com", "quantserve.com", "zedo.com", "yieldmo.com", "sharethrough.com",
        "teads.tv", "33across.com", "lijit.com", "indexww.com", "bidswitch.net", "contextweb.com", "adition.com",
        "serving-sys.com", "flashtalking.com", "tremorhub.com", "spotxchange.com", "springserve.com",
        "undertone.com", "connatix.com", "adblade.com", "content.ad",
        "taboola.com", "outbrain.com", "revcontent.com", "mgid.com", "media.net",
        "popads.net", "popcash.net", "propellerads.com", "onclickads.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com", "hilltopads.net", "clickadu.com", "adcash.com",
        "bidvertiser.com", "yllix.com", "admaven.com", "ad-maven.com", "a-ads.com", "richads.com",
        "google-analytics.com", "hotjar.com", "mouseflow.com", "fullstory.com",
    )

    // Needed by working players even though they sit on an ad domain.
    private val ALLOW = setOf("static.doubleclick.net", "imasdk.googleapis.com")

    private fun isAd(host: String?): Boolean {
        var h = host?.lowercase() ?: return false
        if (h in ALLOW) return false
        while (h.contains('.')) {
            if (h in HOSTS) return true
            h = h.substringAfter('.')
        }
        return false
    }

    /** A harmless empty answer for an ad or tracker request, or null to let the request go through. */
    fun intercept(c: Context, request: WebResourceRequest): WebResourceResponse? {
        if (request.isForMainFrame || !enabled(c) || !isAd(request.url.host)) return null
        count.incrementAndGet()
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    /** True for a page that tries to send the tab to an ad host without the person tapping anything. */
    fun blocksNav(c: Context, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame || request.hasGesture() || !popups(c) || !isAd(request.url.host)) return false
        count.incrementAndGet()
        return true
    }

    private val YT = """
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

    @Volatile private var pageJs: String? = null
    private fun pageScript(c: Context): String? = pageJs ?: runCatching {
        c.assets.open("browser/adblock.js").bufferedReader().use { it.readText() }
    }.getOrNull()?.also { pageJs = it }

    fun install(web: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val c = web.context
        val ads = enabled(c)
        val pop = popups(c)
        if (ads) runCatching { WebViewCompat.addDocumentStartJavaScript(web, YT, setOf("https://youtube.com", "https://*.youtube.com")) }
        if (!ads && !pop) return
        val body = pageScript(c) ?: return
        val js = "window.__tarxAd={ads:" + (if (ads) 1 else 0) + ",pop:" + (if (pop) 1 else 0) + "};\n" + body
        runCatching { WebViewCompat.addDocumentStartJavaScript(web, js, setOf("*")) }
            .onFailure { runCatching { WebViewCompat.addDocumentStartJavaScript(web, js, setOf("https://*", "http://*")) } }
    }
}
