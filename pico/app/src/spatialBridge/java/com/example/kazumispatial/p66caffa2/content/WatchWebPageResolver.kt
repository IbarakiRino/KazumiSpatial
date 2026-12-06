package com.example.kazumispatial.p66caffa2.content

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.security.NetworkSecurityPolicy
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONException

private const val PAGE_TIMEOUT_MS = 10_000L
private const val PAGE_POLL_MS = 250L
private const val LOOPBACK_HOST = "127.0.0.1"
private const val MAX_RESULT_CHARS = 140_000

// This only reads media elements in the main document. It does not enter frames or hook requests.
private val readVideoSources = """
    (() => {
        const urls = [];
        const add = (url) => {
            if (typeof url === 'string' && url.length > 0 && url.length <= 4096) {
                urls.push(url);
            }
        };
        const addSrc = (element) => {
            const attribute = element.getAttribute('src');
            if (attribute && attribute.trim()) add(element.src);
        };
        const videos = document.getElementsByTagName('video');
        for (let i = 0; i < 6 && videos[i]; i++) {
            const video = videos[i];
            add(video.currentSrc);
            addSrc(video);
            const sources = video.getElementsByTagName('source');
            for (let j = 0; j < 3 && sources[j]; j++) {
                addSrc(sources[j]);
            }
        }
        return urls;
    })()
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
internal suspend fun resolvePublicVideoPage(context: Context, episodeUrl: String): WatchMedia? =
    withContext(Dispatchers.Main.immediate) {
        val initial = allowedWebUri(episodeUrl) ?: return@withContext null
        val client = PublicVideoPageClient(initial)
        val browser = try {
            WebView(context.applicationContext)
        } catch (_: RuntimeException) {
            return@withContext null
        }

        try {
            browser.settings.apply {
                // Run the selected page's ordinary scripts without exposing an Android interface.
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
            }
            browser.webViewClient = client
            withTimeout(PAGE_TIMEOUT_MS) {
                browser.loadUrl(initial.toASCIIString())
                waitForVideo(browser, client)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            null
        } finally {
            try {
                if (!client.rendererGone) browser.stopLoading()
            } finally {
                browser.destroy()
            }
        }
    }

private suspend fun waitForVideo(browser: WebView, client: PublicVideoPageClient): WatchMedia? {
    val userAgent = browser.settings.userAgentString
    while (!client.failed) {
        val page = client.readyPage(browser.url)
        if (page != null) {
            val urls = browser.readVideoUrls()
            if (client.readyPage(browser.url) == page) {
                for (url in urls) {
                    directMedia(url, page, userAgent)?.let { return it }
                }
            }
        }
        delay(PAGE_POLL_MS)
    }
    return null
}

private suspend fun WebView.readVideoUrls(): List<String> {
    val json = suspendCancellableCoroutine<String?> { result ->
        evaluateJavascript(readVideoSources) { value ->
            if (result.isActive) result.resume(value)
        }
    }
    if (json == null || json.length > MAX_RESULT_CHARS) return emptyList()
    val values = try {
        JSONArray(json)
    } catch (_: JSONException) {
        return emptyList()
    }
    return (0 until values.length().coerceAtMost(30)).mapNotNull { values.opt(it) as? String }
}

private fun directMedia(url: String, page: URI, userAgent: String?): WatchMedia? {
    val media = allowedWebUri(url) ?: return null
    val sameOrigin = page.sameOrigin(media)
    if (media.scheme.equals("http", ignoreCase = true) && !sameOrigin) return null
    val referer = when {
        sameOrigin -> page.toASCIIString().substringBefore('#').substringBefore('?')
        page.scheme.equals("https", ignoreCase = true) -> "https://${page.rawAuthority}/"
        else -> null
    }
    val request = StreamRequest.from(WatchMedia(media.toASCIIString(), false, userAgent, referer)) ?: return null
    return WatchMedia(
        url = request.url,
        isHls = request.mimeType != null,
        userAgent = request.headers["User-Agent"],
        referer = request.headers["Referer"],
    )
}

private class PublicVideoPageClient(private val initial: URI) : WebViewClient() {
    private var ready = false
    var failed = false
        private set
    var rendererGone = false
        private set

    private fun acceptedPage(url: String?): URI? =
        url?.let(::allowedWebUri)?.takeIf(initial::sameOrigin)

    fun readyPage(url: String?): URI? =
        if (ready && !failed) acceptedPage(url) else null

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame || acceptedPage(request.url.toString()) != null) return false
        failed = true
        return true
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        ready = false
        if (acceptedPage(url) == null) {
            failed = true
            view.stopLoading()
        }
    }

    override fun onPageFinished(view: WebView, url: String) {
        ready = acceptedPage(url) != null
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) failed = true
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        if (request.isForMainFrame) failed = true
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        rendererGone = true
        failed = true
        return true
    }
}

private fun allowedWebUri(value: String): URI? {
    if (value.length > 4_096) return null
    val uri = try {
        URI(value.trim())
    } catch (_: URISyntaxException) {
        return null
    }
    val host = uri.host ?: return null
    if (uri.rawUserInfo != null || uri.port != -1 && uri.port !in 1..65_535) return null
    return when (uri.scheme?.lowercase(Locale.ROOT)) {
        "https" -> uri
        "http" -> uri.takeIf {
            host == LOOPBACK_HOST && NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)
        }
        else -> null
    }
}

private fun URI.sameOrigin(other: URI): Boolean =
    scheme.equals(other.scheme, ignoreCase = true) &&
        host.equals(other.host, ignoreCase = true) &&
        effectivePort() == other.effectivePort()

private fun URI.effectivePort(): Int =
    if (port != -1) port else if (scheme.equals("https", ignoreCase = true)) 443 else 80
