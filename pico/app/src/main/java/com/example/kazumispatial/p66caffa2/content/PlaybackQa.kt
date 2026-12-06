package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.util.Log
import org.json.JSONObject
import java.net.URI
import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class QaMediaFormat(val label: String) { Mp4("mp4"), Hls("hls"), Other("other") }

internal fun qaMediaFormat(request: StreamRequest): QaMediaFormat = when {
    request.mimeType != null -> QaMediaFormat.Hls
    URI(request.url).path?.endsWith(".mp4", ignoreCase = true) == true -> QaMediaFormat.Mp4
    else -> QaMediaFormat.Other
}

internal sealed interface QaPlaybackSample {
    data class FirstFrame(val format: QaMediaFormat, val space: VideoSpace, val elapsedMs: Long) : QaPlaybackSample
    data class SpaceSwitch(
        val from: VideoSpace,
        val to: VideoSpace,
        val elapsedMs: Long,
        val positionErrorMs: Long,
    ) : QaPlaybackSample
}

/** On the main thread, couple each sample to a request and its original media generation. */
internal class PlaybackQaProbe(private val emit: (QaPlaybackSample) -> Unit) {
    private data class Start(val format: QaMediaFormat, val generation: Long, val atMs: Long)
    private data class Switch(
        val from: VideoSpace,
        val to: VideoSpace,
        val generation: Long,
        val atMs: Long,
        val positionMs: Long,
        val speed: Float,
    )

    private var start: Start? = null
    private var switch: Switch? = null

    fun reset() {
        start = null
        switch = null
    }

    fun beginPlayback(format: QaMediaFormat, generation: Long, nowMs: Long) {
        switch = null
        start = Start(format, generation, nowMs)
    }

    fun beginSwitch(from: VideoSpace, to: VideoSpace, generation: Long, nowMs: Long, positionMs: Long, speed: Float) {
        if (from == to || !speed.isFinite() || speed <= 0f) return
        switch = Switch(from, to, generation, nowMs, positionMs, speed)
    }

    fun cancelSwitch(destination: VideoSpace? = null) {
        if (destination == null || switch?.to == destination) switch = null
    }

    fun firstFrame(space: VideoSpace, generation: Long, nowMs: Long, positionMs: Long) {
        val pendingStart = start
        if (pendingStart != null && pendingStart.generation == generation && nowMs >= pendingStart.atMs) {
            start = null
            emit(QaPlaybackSample.FirstFrame(pendingStart.format, space, nowMs - pendingStart.atMs))
        }
        val pendingSwitch = switch ?: return
        if (pendingSwitch.to != space || pendingSwitch.generation != generation || nowMs < pendingSwitch.atMs) return
        switch = null
        val elapsed = nowMs - pendingSwitch.atMs
        val expectedPosition = pendingSwitch.positionMs + (elapsed * pendingSwitch.speed.toDouble()).roundToLong()
        emit(QaPlaybackSample.SpaceSwitch(pendingSwitch.from, space, elapsed, abs(expectedPosition - positionMs)))
    }
}

/** Debug-only, local logcat evidence. Payloads never contain media identifiers or URLs. */
internal object PlaybackQaLog {
    private const val TAG = "KazumiQa"
    private var homeRecorded = false

    fun enabled(context: Context): Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    fun homeReady(elapsedMs: Long) {
        if (homeRecorded || elapsedMs < 0) return
        homeRecorded = true
        write("home_ready", elapsedMs)
    }

    fun playback(sample: QaPlaybackSample) {
        when (sample) {
            is QaPlaybackSample.FirstFrame -> write("first_frame", sample.elapsedMs) {
                put("format", sample.format.label)
                put("space", sample.space.qaLabel())
            }
            is QaPlaybackSample.SpaceSwitch -> write("space_switch", sample.elapsedMs) {
                put("from", sample.from.qaLabel())
                put("to", sample.to.qaLabel())
                put("position_error_ms", sample.positionErrorMs)
            }
        }
    }

    private fun write(event: String, elapsedMs: Long, fields: JSONObject.() -> Unit = {}) {
        val payload = JSONObject().put("event", event).put("elapsed_ms", elapsedMs).put("process_id", Process.myPid())
        payload.fields()
        Log.i(TAG, payload.toString())
    }

    private fun VideoSpace.qaLabel(): String = when (this) {
        VideoSpace.Shared -> "shared"
        VideoSpace.Cinema -> "cinema"
    }
}
