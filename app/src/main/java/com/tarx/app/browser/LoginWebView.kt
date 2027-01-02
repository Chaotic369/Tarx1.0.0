package com.tarx.app.browser

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Setup for WebViews that show websites you sign in to (Gemini, Claude, ChatGPT).
 * Call setup() BEFORE the first loadUrl, and flush() from the Activity's onPause.
 *
 * Never use this on the MainActivity WebView: that one exposes the TarxNative bridge,
 * which no website should be able to reach.
 */
object LoginWebView {

    @SuppressLint("SetJavaScriptEnabled")
    fun setup(
        web: WebView,
        client: WebViewClient = Client(),
        chrome: WebChromeClient = WebChromeClient(),
    ) {
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            // Sign-in popups load in this same view instead of being dropped.
            setSupportMultipleWindows(false)
            userAgentString = chromeUserAgent(web)
        }
        matchClientHints(web)
        AccountProfiles.cookies(web).apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(web, true)
        }
        web.webViewClient = client
        web.webChromeClient = chrome
    }

    /** Writes cookies to disk so the login survives the app being killed. */
    fun flush(web: WebView) = AccountProfiles.cookies(web).flush()

    /** Makes the sec-ch-ua headers name Chrome, to agree with the user agent. */
    private fun matchClientHints(web: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val old = WebSettingsCompat.getUserAgentMetadata(web.settings)
        val brands = old.brandVersionList.map {
            if (it.brand != "Android WebView") it
            else UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome")
                .setMajorVersion(it.majorVersion).setFullVersion(it.fullVersion).build()
        }
        WebSettingsCompat.setUserAgentMetadata(web.settings, UserAgentMetadata.Builder(old).setBrandVersionList(brands).build())
    }

    /** The default WebView user agent without the two markers that identify it as a WebView. */
    private fun chromeUserAgent(web: WebView): String =
        WebSettings.getDefaultUserAgent(web.context)
            .replace("; wv", "")
            .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")

    /** Extend this if you need more callbacks, and keep the super calls. */
    open class Client : WebViewClient() {
        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            (view.parent as? android.view.ViewGroup)?.removeView(view); view.destroy(); return true
        }

        // false = load inside the WebView. Web redirects during sign-in stay here;
        // other schemes (intent:, mailto:) are blocked.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return true
            return AdBlock.blocksNav(view.context, request)   // a page sending the tab to an ad host on its own
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? =
            AdBlock.intercept(view.context, request) ?: super.shouldInterceptRequest(view, request)

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            flush(view)
        }
    }
}
