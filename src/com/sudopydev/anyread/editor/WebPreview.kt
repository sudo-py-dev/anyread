package com.sudopydev.anyread

import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/**
 * Locked-down WebView: no JavaScript, no storage, no file/content access,
 * no network (every request intercepted), CSP + sanitizer upstream.
 * The only way out is a confirmed external-link tap to the browser.
 */
/** Sanitize off the UI thread (caller), load into a reused WebView. */
fun prepareSafeHtml(source: String, kind: Detect.Kind,
                    darkReader: Boolean): HtmlSafe.Result {
    val capped = PreviewPolicy.cap(source)
    return if (kind == Detect.Kind.SVG)
        HtmlSafe.sanitizeSvg(capped.text, darkReader)
    else HtmlSafe.sanitize(capped.text, darkReader)
}

fun MainActivity.buildSafeWebView(): WebView {
    val web = WebView(this)
    configureSafeWebView(web, 100)
    return web
}

fun MainActivity.configureSafeWebView(web: WebView, zoomPercent: Int) {
    with(web.settings) {
        javaScriptEnabled = false
        domStorageEnabled = false
        databaseEnabled = false
        @Suppress("DEPRECATION") saveFormData = false
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
        setGeolocationEnabled(false)
        mediaPlaybackRequiresUserGesture = true
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        safeBrowsingEnabled = true
        builtInZoomControls = true
        displayZoomControls = false
        setSupportZoom(true)
        loadWithOverviewMode = true
        useWideViewPort = true
        textZoom = zoomPercent
        defaultTextEncodingName = "UTF-8"
        cacheMode = WebSettings.LOAD_NO_CACHE
    }
    web.setBackgroundColor(pal.bg)
    web.isVerticalScrollBarEnabled = false
    web.isHorizontalScrollBarEnabled = false
    web.overScrollMode = View.OVER_SCROLL_NEVER
    web.setDownloadListener { _, _, _, _, _ -> toast(Strings["downloadBlocked"]) }
    web.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView, request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.url?.toString() ?: return emptyResponse()
            return if (url.startsWith("data:") || url == "about:blank") null
            else emptyResponse()
        }

        @Deprecated("deprecated")
        override fun shouldInterceptRequest(view: WebView, url: String): WebResourceResponse? =
            if (url.startsWith("data:") || url == "about:blank") null else emptyResponse()

        override fun shouldOverrideUrlLoading(
            view: WebView, request: WebResourceRequest
        ): Boolean {
            val url = request.url?.toString() ?: return true
            return handleNav(url)
        }

        @Deprecated("deprecated")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            handleNav(url)

        private fun handleNav(url: String): Boolean {
            val lower = url.lowercase()
            return when {
                lower.startsWith("about:blank#") || lower.startsWith("#") -> false // anchor scroll
                lower.startsWith("http://") || lower.startsWith("https://") ||
                    lower.startsWith("mailto:") || lower.startsWith("tel:") -> {
                    confirmOpenLink(url); true
                }
                else -> { toast(Strings["linkBlocked"]); true }
            }
        }

        private fun emptyResponse() = WebResourceResponse(
            "text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
    }
}

fun loadSafeHtml(web: WebView, prepared: HtmlSafe.Result) {
    web.loadDataWithBaseURL("about:blank", prepared.html, "text/html", "UTF-8", null)
}

/** Full teardown: stop, detach, destroy (leaving the editor). */
fun destroySafeWebView(web: WebView?) {
    if (web == null) return
    try {
        web.stopLoading()
        web.webViewClient = WebViewClient()
        (web.parent as? ViewGroup)?.removeView(web)
        web.removeAllViews()
        web.destroy()
    } catch (e: Exception) { }
}
