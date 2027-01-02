package com.tarx.app.executor

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Pre-seeded semantic element atlas for top Android apps and websites.
 * Stores spoken concepts -> live semantic label synonyms (never brittle pixel coordinates or viewId paths),
 * so streaming voice commands can queue & fire in real time even before an app or website finishes rendering,
 * and survive UI redesigns automatically.
 */
object AppAtlas {
    private val WS = Regex("\\s+")
    private val NON_WORD = Regex("[^a-z0-9 ]")
    private val POSSESSIVE = Regex("^(?:my|the|this|that|mera|meri|mere|apna|apni|apne)\\s+")

    private fun norm(s: String): String =
        s.lowercase().replace(NON_WORD, " ").replace(WS, " ").trim().replace(POSSESSIVE, "").trim()

    /** Universal semantic concepts that work across almost any app or website. */
    private val UNIVERSAL: Map<String, List<String>> = mapOf(
        "search" to listOf("Search", "Search and explore", "Explore", "Find", "Search bar"),
        "profile" to listOf("Profile", "Account", "My Profile", "You", "Me"),
        "home" to listOf("Home", "Feed", "For you"),
        "back" to listOf("Back", "Navigate up"),
        "close" to listOf("Close", "Dismiss", "Skip", "No thanks", "Not now"),
        "accept" to listOf("Accept", "Accept all", "Allow", "Got it", "OK", "Continue"),
        "share" to listOf("Share", "Share video", "Share post"),
        "copy link" to listOf("Copy link", "Copy URL", "Copy"),
        "comment" to listOf("Comment", "Comments", "Add a comment", "Write a comment"),
        "comments" to listOf("Comments", "Comment", "Add a comment"),
        "post" to listOf("Post", "Publish"),
        "reply" to listOf("Reply", "Write a reply", "Add a reply"),
        "like" to listOf("Like", "Heart", "Thumbs up"),
        "save" to listOf("Save", "Bookmark", "Save video"),
        "follow" to listOf("Follow", "Subscribe", "Follow back"),
        "subscribe" to listOf("Subscribe", "Follow"),
        "download" to listOf("Download", "Download MP3", "Download video"),
        "convert" to listOf("Convert"),
        "settings" to listOf("Settings", "More options", "Options", "Menu"),
        "menu" to listOf("Menu", "More options", "Options", "More"),
        "notifications" to listOf("Notifications", "Activity", "Alerts"),
        "messages" to listOf("Messages", "Chats", "Direct", "Inbox", "DM"),
        "next" to listOf("Next", "Continue", "Proceed"),
        "add to cart" to listOf("Add to Cart", "Add to Basket", "Add to Bag"),
        "buy now" to listOf("Buy Now", "Proceed to Buy", "Checkout"),
        "cart" to listOf("Cart", "Basket", "Bag", "Shopping Cart"),
        "sign in" to listOf("Sign in", "Log in", "Login", "Continue with Google"),
    )

    /** Per-app semantic overrides/additions (packageName -> concept -> ordered live label synonyms). */
    private val APPS: Map<String, Map<String, List<String>>> = mapOf(
        "com.alphainventor.filemanager" to mapOf(
            "downloads" to listOf("Downloads", "Download"),
            "download" to listOf("Downloads", "Download"),
            "new" to listOf("New", "More options", "Add", "Create"),
            "new folder" to listOf("New folder", "Folder", "Create folder"),
            "new file" to listOf("New file", "File", "Create file"),
            "folder" to listOf("Folder", "New folder"),
            "file" to listOf("File", "New file"),
            "ok" to listOf("OK", "Create", "Save"),
        ),
        "com.instagram.android" to mapOf(
            "profile" to listOf("Profile", "Account"),
            "reels" to listOf("Reels", "Reel", "Reels tab"),
            "reel" to listOf("Reels", "Reel"),
            "search" to listOf("Search and explore", "Search", "Explore"),
            "explore" to listOf("Search and explore", "Explore", "Search"),
            "create" to listOf("Create", "New post", "Add"),
            "messages" to listOf("Messages", "Messenger", "Direct", "Send message"),
            "dm" to listOf("Messages", "Messenger", "Direct"),
            "activity" to listOf("Notifications", "Activity"),
            "comment" to listOf("Comment", "Comments", "Add a comment"),
            "post" to listOf("Post"),
            "like" to listOf("Like"),
            "share" to listOf("Share"),
            "copy link" to listOf("Copy link"),
            "save" to listOf("Save", "Add to saved"),
            "story" to listOf("Your story", "Add to story", "Story"),
            "following" to listOf("Following"),
            "followers" to listOf("Followers"),
        ),
        "com.whatsapp" to mapOf(
            "chats" to listOf("Chats"),
            "updates" to listOf("Updates", "Status"),
            "status" to listOf("Updates", "Status"),
            "calls" to listOf("Calls"),
            "communities" to listOf("Communities"),
            "search" to listOf("Search", "Ask Meta AI or Search"),
            "new chat" to listOf("New chat", "Start chat"),
            "attach" to listOf("Attach", "Attachment"),
            "camera" to listOf("Camera"),
            "send" to listOf("Send"),
            "voice call" to listOf("Voice call", "Call"),
            "video call" to listOf("Video call"),
            "more" to listOf("More options"),
        ),
        "com.google.android.youtube" to mapOf(
            "home" to listOf("Home"),
            "shorts" to listOf("Shorts"),
            "subscriptions" to listOf("Subscriptions"),
            "you" to listOf("You", "Library", "Profile"),
            "profile" to listOf("You", "Account", "Profile"),
            "library" to listOf("You", "Library"),
            "history" to listOf("History", "View all"),
            "search" to listOf("Search", "Search YouTube"),
            "share" to listOf("Share"),
            "copy link" to listOf("Copy link"),
            "like" to listOf("Like this video", "Like", "like this video"),
            "subscribe" to listOf("Subscribe"),
            "comment" to listOf("Comments", "Add a comment", "Comment"),
            "comments" to listOf("Comments", "Add a comment"),
            "skip" to listOf("Skip", "Skip Ad", "Skip Ads"),
            "fullscreen" to listOf("Enter fullscreen", "Full screen"),
        ),
        "com.android.chrome" to mapOf(
            "new tab" to listOf("New tab", "Open new tab"),
            "tabs" to listOf("Switch or close tabs", "Tabs"),
            "menu" to listOf("More options", "Customize and control Google Chrome"),
            "downloads" to listOf("Downloads"),
            "history" to listOf("History"),
            "bookmarks" to listOf("Bookmarks"),
            "incognito" to listOf("New Incognito tab", "Incognito"),
            "reload" to listOf("Refresh", "Reload"),
        ),
        "com.brave.browser" to mapOf(
            "new tab" to listOf("New tab", "Open new tab"),
            "tabs" to listOf("Switch or close tabs", "Tabs"),
            "menu" to listOf("More options", "Menu"),
            "downloads" to listOf("Downloads"),
            "history" to listOf("History"),
            "bookmarks" to listOf("Bookmarks"),
            "reload" to listOf("Refresh", "Reload"),
        ),
        "com.amazon.mShop.android.shopping" to mapOf(
            "search" to listOf("Search Amazon.in", "Search Amazon", "Search"),
            "cart" to listOf("Cart", "Shopping Cart"),
            "orders" to listOf("Your Orders", "Orders"),
            "add to cart" to listOf("Add to Cart"),
            "buy now" to listOf("Buy Now"),
            "filters" to listOf("Filters", "Filter"),
        ),
        "com.flipkart.android" to mapOf(
            "search" to listOf("Search for Products, Brands and More", "Search"),
            "cart" to listOf("Cart"),
            "account" to listOf("Account"),
            "orders" to listOf("Orders", "My Orders"),
            "add to cart" to listOf("Add to cart", "Go to cart"),
            "buy now" to listOf("Buy now"),
        ),
        "com.spotify.music" to mapOf(
            "home" to listOf("Home"),
            "search" to listOf("Search"),
            "library" to listOf("Your Library", "Library"),
            "like" to listOf("Add to Liked Songs", "Like"),
        ),
        "com.twitter.android" to mapOf(
            "home" to listOf("Home"),
            "search" to listOf("Search and Explore", "Search"),
            "notifications" to listOf("Notifications"),
            "messages" to listOf("Messages"),
            "profile" to listOf("Show navigation drawer", "Profile"),
            "post" to listOf("New post", "Post"),
            "like" to listOf("Like"),
            "repost" to listOf("Repost", "Retweet"),
            "reply" to listOf("Reply"),
        ),
    )

    /** Per-website semantic overrides keyed by "web:<domain>". */
    private val WEBSITES: Map<String, Map<String, List<String>>> = mapOf(
        "web:amazon.in" to mapOf(
            "add to cart" to listOf("Add to Cart", "Add to Basket"),
            "buy now" to listOf("Buy Now"),
            "cart" to listOf("Cart", "Shopping Cart"),
            "filters" to listOf("Filters", "Filter"),
            "search" to listOf("Search Amazon.in", "Search"),
        ),
        "web:flipkart.com" to mapOf(
            "add to cart" to listOf("Add to cart", "ADD TO CART"),
            "buy now" to listOf("Buy now", "BUY NOW"),
            "cart" to listOf("Cart"),
            "search" to listOf("Search for Products, Brands and More", "Search"),
        ),
        "web:github.com" to mapOf(
            "repositories" to listOf("Repositories", "Repos"),
            "issues" to listOf("Issues"),
            "pull requests" to listOf("Pull requests", "PRs"),
            "actions" to listOf("Actions"),
            "code" to listOf("Code"),
            "search" to listOf("Search or jump to", "Search"),
            "sign in" to listOf("Sign in"),
        ),
        "web:youtube.com" to mapOf(
            "share" to listOf("Share"),
            "copy link" to listOf("Copy link", "Copy"),
            "subscribe" to listOf("Subscribe"),
            "like" to listOf("Like", "like this video"),
            "comments" to listOf("Comments"),
            "search" to listOf("Search YouTube", "Search"),
        ),
    )

    /** Spoken website name -> direct URL (used for instant "open <site>" without typing in address bar). */
    val SITE_URLS: Map<String, String> = mapOf(
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "github" to "https://github.com",
        "wikipedia" to "https://en.wikipedia.org",
        "chatgpt" to "https://chatgpt.com",
        "claude" to "https://claude.ai",
        "google" to "https://www.google.com",
        "irctc" to "https://www.irctc.co.in",
        "ytmp3" to "https://ytmp3.cc",
    )

    private val seenVersions = ConcurrentHashMap<String, Long>()
    @Volatile var predictedKey: String? = null
    @Volatile var predictedAt: Long = 0L

    fun predict(pkgOrWeb: String?) {
        if (pkgOrWeb.isNullOrBlank()) return
        predictedKey = pkgOrWeb
        predictedAt = System.currentTimeMillis()
    }

    fun activePrediction(): String? =
        predictedKey?.takeIf { System.currentTimeMillis() - predictedAt < 8_000L }

    /** Records installed versionCode so UI-update changes can be detected without hardcoding pixels. */
    fun checkAppVersion(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank() || pkg.startsWith("web:")) return false
        val ver = runCatching {
            val pi = ctx.packageManager.getPackageInfo(pkg, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrNull() ?: return false
        val prev = seenVersions.put(pkg, ver)
        return prev != null && prev != ver
    }

    fun isBrowserPkg(pkg: String?): Boolean {
        val p = pkg?.lowercase().orEmpty()
        return p.contains("chrome") || p.contains("browser") || p.contains("firefox") || p.contains("brave") || p.contains("edge") || p.contains("opera")
    }

    /** Extracts a normalized host ("amazon.in", "github.com") from an address bar text or URL. */
    fun extractHost(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.contains(' ')) return null
        val cleaned = s.removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("m.")
        val host = cleaned.substringBefore('/').substringBefore('?').substringBefore('#').lowercase()
        if (host.length < 3 || !host.contains('.')) return null
        return host
    }

    /** Returns "web:<host>" when a browser is in front and its URL bar is readable in RAM HotCache, else [pkg]. */
    fun contextKey(pkg: String?): String? {
        val p = pkg?.takeIf { it.isNotBlank() && it != "?" } ?: return activePrediction()
        if (!isBrowserPkg(p)) return p
        val snap = ScreenIndex.snapshot
        for (n in snap.nodes) {
            val id = n.target.viewId?.substringAfterLast('/').orEmpty()
            if (id in setOf("url_bar", "url_field", "location_bar_edit_text", "mozac_browser_toolbar_edit_url_view", "omnibarTextInput")) {
                extractHost(n.target.text ?: n.label)?.let { return "web:$it" }
            }
        }
        return activePrediction()?.takeIf { it.startsWith("web:") } ?: p
    }

    /** True when [query] is a known semantic concept for [pkgOrWeb] or in the universal atlas. */
    fun knows(pkgOrWeb: String?, query: String): Boolean {
        val q = norm(query)
        if (q.length < 2) return false
        if (q in UNIVERSAL) return true
        val key = pkgOrWeb ?: return false
        if (APPS[key]?.containsKey(q) == true) return true
        if (WEBSITES[key]?.containsKey(q) == true) return true
        if (key.startsWith("web:")) {
            val host = key.removePrefix("web:")
            if (WEBSITES.entries.any { (k, v) -> host.endsWith(k.removePrefix("web:")) && q in v }) return true
        }
        return false
    }

    /** Returns ordered live label candidates for [query] in [pkgOrWeb] (exact query first, then app/web synonyms, then universal). */
    fun synonyms(pkgOrWeb: String?, query: String): List<String> {
        val q = norm(query)
        val out = LinkedHashSet<String>()
        if (query.isNotBlank()) out += query.trim()
        if (q.isNotBlank() && !q.equals(query.trim(), true)) out += q
        val key = pkgOrWeb.orEmpty()
        if (IconBook.isCamera(key)) out.addAll(IconBook.labels(key, q))
        out.addAll(IconBook.inApp(key, q))
        APPS[key]?.get(q)?.let { out.addAll(it) }
        WEBSITES[key]?.get(q)?.let { out.addAll(it) }
        if (key.startsWith("web:")) {
            val host = key.removePrefix("web:")
            WEBSITES.entries.firstOrNull { (k, _) -> host.endsWith(k.removePrefix("web:")) }?.value?.get(q)?.let { out.addAll(it) }
        }
        UNIVERSAL[q]?.let { out.addAll(it) }
        out.addAll(IconBook.labels(key, q))
        return out.toList()
    }
}
