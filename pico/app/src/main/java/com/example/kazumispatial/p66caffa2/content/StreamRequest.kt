package com.example.kazumispatial.p66caffa2.content

import androidx.media3.common.MimeTypes
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

internal class StreamRequest private constructor(
    val url: String,
    val mimeType: String?,
    val headers: Map<String, String>,
) {
    companion object {
        fun from(media: WatchMedia): StreamRequest? {
            val uri = parseWebUri(media.url) ?: return null
            val scheme = uri.scheme.lowercase(Locale.ROOT)
            if (scheme == "http" && uri.host != "127.0.0.1") return null

            val headers = buildMap {
                media.userAgent?.safeHeaderValue()?.let { put("User-Agent", it) }
                media.referer?.let(::parseWebUri)?.let { referer ->
                    // A page's query or fragment can contain session parameters.
                    val publicReferrer = referer.asRequestUrl().substringBefore('?')
                    publicReferrer.safeHeaderValue()?.let { put("Referer", it) }
                }
            }

            val isHls = media.isHls || uri.path?.endsWith(".m3u8", ignoreCase = true) == true
            return StreamRequest(
                url = uri.asRequestUrl(),
                mimeType = if (isHls) MimeTypes.APPLICATION_M3U8 else null,
                headers = headers,
            )
        }

        private fun String.safeHeaderValue(): String? {
            if (length > 4_096 || any { it !in ' '..'~' }) return null
            return trim().takeIf(String::isNotEmpty)
        }
    }
}

internal fun parseWebUri(input: String): URI? {
    val uri = try {
        URI(input.trim())
    } catch (_: URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme != "https" && scheme != "http") return null
    if (uri.host.isNullOrEmpty() || uri.rawUserInfo != null) return null
    if (uri.port != -1 && uri.port !in 1..65_535) return null
    return uri
}

internal fun URI.asRequestUrl(): String =
    toASCIIString().substringBefore('#').replaceRange(0, scheme.length, scheme.lowercase(Locale.ROOT))
