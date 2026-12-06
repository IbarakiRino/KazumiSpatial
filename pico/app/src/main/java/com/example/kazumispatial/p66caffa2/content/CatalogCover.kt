package com.example.kazumispatial.p66caffa2.content

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import com.pico.spatial.ui.foundation.hover.spatialHoverEffectGroup
import com.pico.spatial.ui.foundation.hover.tween
import com.pico.spatial.ui.foundation.layout.offset
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

private const val COVER_HOST = "lain.bgm.tv"
private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
private const val MAX_SOURCE_PIXELS = 16_777_216L
private const val COVER_LOAD_TIMEOUT_MS = 5_000L
private const val COVER_IO_TIMEOUT_MS = 2_500

private val coverPath = Regex(
    """/(?:r/[1-9][0-9]{0,3}(?:x[1-9][0-9]{0,3})?/)?pic/cover/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*\.(?:jpe?g|png|webp)""",
    RegexOption.IGNORE_CASE,
)
private val coverTypes = setOf("image/jpeg", "image/png", "image/webp")

@Composable
internal fun CatalogCover(coverUrl: String?, modifier: Modifier = Modifier) {
    val uri = remember(coverUrl) { catalogCoverUri(coverUrl) }
    var targetEdge by remember { mutableIntStateOf(0) }
    val request = remember(uri, targetEdge) {
        if (uri == null || targetEdge == 0) null else CoverRequest(uri, targetEdge)
    }
    var bitmap by remember(request) { mutableStateOf(request?.let(CoverCache::get)) }
    LaunchedEffect(request) {
        if (request != null && bitmap == null) bitmap = CoverCache.load(request)
    }
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    val hover = remember { SpatialHoverEffectGroup.obtain() }
    val shape = RoundedCornerShape(6.dp)
    val colors = PicoTheme.colorScheme

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 72.dp)
            .onSizeChanged { size ->
                targetEdge = when (maxOf(size.width, size.height)) {
                    0 -> 0
                    in 1..160 -> 160
                    in 161..360 -> 360
                    else -> 720
                }
            }
            .background(colors.labelPrimary.copy(alpha = 0.16f), shape)
            .then(if (image != null) Modifier.spatialHoverTrigger(hover) else Modifier),
    ) {
        val face = Modifier.matchParentSize().padding(end = 2.dp, bottom = 2.dp)
        if (image == null) {
            Box(face.clip(shape).background(colors.fillTertiary))
        } else {
            // PICO toggles between two physical depths in the compositor. Both faces share the decoded bitmap.
            val responder = hover.behavior(SpatialHoverEffectGroup.Behavior.Responder)
            for (raised in listOf(false, true)) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = face.offset(z = if (raised) 12.dp else 2.dp)
                        .spatialHoverEffectGroup(responder)
                        .spatialHoverEffect { state ->
                            animation(tween(durationMillis = 170, delayMillis = if (state.isActive) 55 else 0)) {
                                alpha(if (state.isActive == raised) 1f else 0f)
                            }
                        }
                        .clip(shape)
                        .border(Dp.Hairline, Color.White.copy(alpha = 0.25f), shape),
                )
            }
        }
    }
}

internal fun catalogCoverUri(rawUrl: String?): URI? {
    val input = rawUrl?.trim() ?: return null
    if (input.length > 2_048) return null
    val uri = try {
        URI(input)
    } catch (_: URISyntaxException) {
        return null
    }
    if (!uri.scheme.equals("https", ignoreCase = true) ||
        !uri.host.equals(COVER_HOST, ignoreCase = true) ||
        uri.rawUserInfo != null ||
        uri.port != -1 && uri.port != 443 ||
        uri.rawQuery != null || uri.rawFragment != null
    ) {
        return null
    }
    val path = uri.rawPath?.takeIf(coverPath::matches) ?: return null
    return URI("https", COVER_HOST, path, null)
}

private data class CoverRequest(val uri: URI, val edgePixels: Int)

private object CoverCache {
    private val entries = object : LruCache<CoverRequest, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: CoverRequest, value: Bitmap): Int = value.allocationByteCount
    }
    private val downloads = Semaphore(3)

    fun get(request: CoverRequest): Bitmap? = entries.get(request)

    suspend fun load(request: CoverRequest): Bitmap? = try {
        withTimeoutOrNull(COVER_LOAD_TIMEOUT_MS) {
            downloads.withPermit {
                get(request) ?: runInterruptible(Dispatchers.IO) {
                    downloadCover(request)
                }?.also { entries.put(request, it) }
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun downloadCover(request: CoverRequest): Bitmap? {
    val connection = request.uri.toURL().openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = COVER_IO_TIMEOUT_MS
        connection.readTimeout = COVER_IO_TIMEOUT_MS
        val deadline = SystemClock.elapsedRealtime() + COVER_LOAD_TIMEOUT_MS
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
        val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (type !in coverTypes || connection.contentLengthLong > MAX_DOWNLOAD_BYTES) return null
        val data = connection.inputStream.use { it.readBoundedCover(deadline) } ?: return null
        if (Thread.currentThread().isInterrupted || SystemClock.elapsedRealtime() >= deadline) return null

        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, info, _ ->
            val width = info.size.width
            val height = info.size.height
            require(width > 0 && height > 0 && width.toLong() * height <= MAX_SOURCE_PIXELS)
            require(info.mimeType in coverTypes)
            val edge = maxOf(width, height)
            if (edge > request.edgePixels) {
                // Widen the arithmetic before scaling, since encoded dimensions are untrusted.
                val targetWidth = (width.toLong() * request.edgePixels / edge).toInt().coerceAtLeast(1)
                val targetHeight = (height.toLong() * request.edgePixels / edge).toInt().coerceAtLeast(1)
                decoder.setTargetSize(targetWidth, targetHeight)
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } finally {
        connection.disconnect()
    }
}

private fun InputStream.readBoundedCover(deadline: Long): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (!Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime() < deadline) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        if (count > MAX_DOWNLOAD_BYTES - output.size()) return null
        output.write(buffer, 0, count)
    }
    return null
}
