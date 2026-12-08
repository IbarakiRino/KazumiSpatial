package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Log as Media3Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.video.Anime4kPlaybackOutput
import com.example.kazumispatial.p66caffa2.video.Anime4kPlaybackState
import com.example.kazumispatial.p66caffa2.video.Anime4kProfile
import com.example.kazumispatial.p66caffa2.video.StereoPlaybackState
import com.example.kazumispatial.p66caffa2.video.anime4kProfile
import com.example.kazumispatial.p66caffa2.video.isAnime4kAvailable
import java.io.IOException

internal const val PLAYBACK_TAG = "KazumiSpatialPoC"
private const val CLOCK_SAMPLE_MS = 150L
private const val PLAYER_CONTROL_PREFERENCES = "player_controls"
private const val VOLUME_PREFERENCE = "volume"
private const val SPEED_PREFERENCE = "speed"
private const val SKIP_POINT_PREFERENCES = "playback_skip_points"

internal data class PlaybackClock(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    val ready: Boolean = false,
    val ended: Boolean = false,
)

internal enum class VideoSpace { Shared, Cinema }

internal enum class VideoSample(val uri: String, @StringRes val title: Int) {
    M01("asset:///poc_m01.mp4", R.string.poc_fixture_m01),
    M02("asset:///poc_m02/stream.m3u8", R.string.poc_fixture_m02),
}

internal class VideoOutputRoute<T : Any>(val space: VideoSpace) {
    var surface: T? = null
    var visible = false
    var setStereoLayout: ((Boolean) -> Unit)? = null
}

internal class VideoOutputRoutes<T : Any> {
    private val routes = linkedSetOf<VideoOutputRoute<T>>()
    val isEmpty: Boolean get() = routes.isEmpty()

    fun add(route: VideoOutputRoute<T>) {
        routes.add(route)
    }

    fun remove(route: VideoOutputRoute<T>) {
        routes.remove(route)
    }

    fun preferred(): VideoOutputRoute<T>? = available(VideoSpace.Cinema) ?: available(VideoSpace.Shared)

    private fun available(space: VideoSpace): VideoOutputRoute<T>? =
        routes.lastOrNull { it.space == space && it.visible && it.surface != null }
}

/** The spatial app keeps one player while either window owns a video output. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackSession {
    init {
        // Media3 source errors can include signed URLs. Log only app-owned timing and error codes.
        Media3Log.setLogLevel(Media3Log.LOG_LEVEL_OFF)
    }

    private data class PlaybackBookmark(val item: MediaItem, val positionMs: Long)
    private class StreamSelection(
        val request: StreamRequest,
        val title: String?,
        val startPositionMs: Long,
    )

    private val routes = VideoOutputRoutes<Surface>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val releaseIfUnused = Runnable { if (routes.isEmpty) releasePlayer() }
    private val clockTick = Runnable { publishClock() }
    private var player: ExoPlayer? = null
    private var videoOutput: Anime4kPlaybackOutput? = null
    private var boundSurface: Surface? = null
    private var presentation by mutableStateOf<VideoSpace?>(null)
    private var firstFrameRequestedAt = 0L
    private var returningToShared = false
    private var releasedPlayback: PlaybackBookmark? = null
    private var stream by mutableStateOf<StreamSelection?>(null)
    private var queuedStream = false
    private var streamSeekable by mutableStateOf(false)
    private var activeSubtitle: SubtitleSelection.Track? = null
    private var playbackContext: Context? = null
    private var controlPreferences: SharedPreferences? = null
    private var qaProbe: PlaybackQaProbe? = null
    private var skipPointPreferences: SharedPreferences? = null
    private var skipPointKey: String? = null

    var stereoEnabled by mutableStateOf(false)
        private set
    var stereoState by mutableStateOf(StereoPlaybackState.Off)
        private set
    var anime4kAvailable by mutableStateOf(false)
        private set
    var currentAnime4kProfile by mutableStateOf<Anime4kProfile?>(null)
        private set
    var anime4kState by mutableStateOf(Anime4kPlaybackState.Off)
        private set

    var mediaGeneration by mutableLongStateOf(0L)
        private set
    var appVolume by mutableFloatStateOf(1f)
        private set
    var playbackSpeed by mutableFloatStateOf(1f)
        private set
    var hasRenderedOutputFrame by mutableStateOf(false)
        private set
    var skipPoints by mutableStateOf(PlaybackSkipPoints())
        private set
    var audioTracks by mutableStateOf<List<AudioTrackOption>>(emptyList())
        private set
    var audioTrackChoice by mutableStateOf<AudioTrackChoice?>(null)
        private set
    var videoAspectRatio by mutableFloatStateOf(DEFAULT_VIDEO_ASPECT)
        private set

    var sample by mutableStateOf(VideoSample.M01)
        private set
    var playRequested by mutableStateOf(false)
        private set
    var clock by mutableStateOf(PlaybackClock())
        private set
    var danmakuStartMs by mutableLongStateOf(0L)
        private set
    var clockSampledAtMs = 0L
        private set
    var clockPlaybackSpeed = 1f
        private set
    var subtitleSelection by mutableStateOf<SubtitleSelection>(SubtitleSelection.Auto)
        private set
    var subtitleTracks by mutableStateOf<List<SubtitleTrackOption>>(emptyList())
        private set
    var subtitleSelectionUnavailable by mutableStateOf(false)
        private set
    var subtitleContainsImages by mutableStateOf(false)
        private set
    var subtitleLines by mutableStateOf<List<String>>(emptyList())
        private set
    val isRuleMedia: Boolean get() = stream != null
    val picoPlayerUrl: String? get() = stream?.request?.picoPlayerUrl()
    val watchTitle: String? get() = stream?.title
    private val sourceLabel: String get() = if (isRuleMedia) "rule media" else sample.name
    private var mediaStatus by mutableIntStateOf(R.string.poc_waiting_play)
    val status: Int get() = if (presentation == null) R.string.poc_waiting_surface else mediaStatus
    val canSeek: Boolean get() = if (isRuleMedia) {
        streamSeekable && mediaStatus == R.string.stream_ready
    } else {
        mediaStatus == R.string.poc_ready
    }

    val canScrub: Boolean get() = streamSeekable && clock.durationMs > 0L &&
        (clock.ready || mediaStatus == R.string.poc_buffering)
    val canSetSkipPoints: Boolean get() = canScrub && clock.ready && skipPointKey != null

    private val qaAnalyticsListener = object : AnalyticsListener {
        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            val space = presentation ?: return
            val current = player ?: return
            if (output !== boundSurface || videoOutput?.decodingIntoRenderer == true ||
                eventTime.mediaPeriodId == null || eventTime.mediaPeriodId != eventTime.currentMediaPeriodId
            ) return
            qaProbe?.firstFrame(space, mediaGeneration, renderTimeMs, current.currentPosition)
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            videoCadence(eventTime, "decoder=${sanitizeDiagnosticLabel(decoderName)} initMs=$initializationDurationMs")
        }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            videoCadence(eventTime, "decoderDropped=$droppedFrames elapsedMs=$elapsedMs")
        }

        override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
            videoCadence(eventTime, "decoderError=${videoCodecError.javaClass.simpleName}")
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            videoCadence(eventTime, "loadError=${error.javaClass.simpleName} canceled=$wasCanceled")
        }

        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            when (state) {
                Player.STATE_BUFFERING -> videoCadence(eventTime, "buffering")
                Player.STATE_READY -> videoCadence(eventTime, "ready")
            }
        }

        private fun videoCadence(eventTime: AnalyticsListener.EventTime, event: String) {
            Log.i(
                "KazumiVideoCadence",
                "$event positionMs=${eventTime.currentPlaybackPositionMs} " +
                    "space=$presentation anime4k=$anime4kState stereo=$stereoState",
            )
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            streamSeekable = player.isCurrentMediaItemSeekable
            publishClock()
        }

        override fun onVolumeChanged(volume: Float) {
            appVolume = volume
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (playbackSpeed != playbackParameters.speed) qaProbe?.cancelSwitch()
            playbackSpeed = playbackParameters.speed
        }

        override fun onTracksChanged(tracks: Tracks) {
            val video = tracks.groups.asSequence()
                .filter { it.type == C.TRACK_TYPE_VIDEO }
                .flatMap { group ->
                    (0 until group.length).asSequence().filter(group::isTrackSelected).map(group::getTrackFormat)
                }
                .firstOrNull()
            videoOutput?.setVideoFormat(video?.let { it.drmInitData == null && !ColorInfo.isTransferHdr(it.colorInfo) })
            val options = tracks.embeddedSubtitleTracks()
            val rendered = options.firstOrNull { it.selectedInPlayer && it.issue == null }?.selection
            if (rendered != activeSubtitle) {
                subtitleLines = emptyList()
                subtitleContainsImages = false
            }
            subtitleTracks = options
            activeSubtitle = rendered
            val choice = subtitleSelection.forAvailableTracks(if (tracks.isEmpty) null else options)
            if (choice != subtitleSelection) {
                selectSubtitles(choice)
                subtitleSelectionUnavailable = true
            }
            audioTracks = tracks.embeddedAudioTracks()
            if (audioTrackChoice != null && audioTracks.isNotEmpty() && audioTracks.none { it.choice == audioTrackChoice }) {
                selectAudioTrack(null)
            }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            videoAspectRatio = videoDisplayAspect(videoSize.width, videoSize.height, videoSize.pixelWidthHeightRatio)
            videoOutput?.setVideoSize(videoSize)
        }

        override fun onCues(cueGroup: CueGroup) {
            val active = activeSubtitle
            val choice = subtitleSelection
            if (active == null || choice == SubtitleSelection.Off ||
                choice is SubtitleSelection.Track && choice != active
            ) {
                return
            }
            if (cueGroup.cues.any { it.bitmap != null }) subtitleContainsImages = true
            subtitleLines = cueGroup.cues.takeLast(8).mapNotNull { cue ->
                cue.text?.toString()?.trim()?.take(500)?.takeIf(String::isNotEmpty)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
            ) {
                qaProbe?.cancelSwitch()
                videoOutput?.resetTimeline()
                danmakuStartMs = newPosition.positionMs.coerceAtLeast(0L)
                subtitleLines = emptyList()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            mediaStatus = when (playbackState) {
                Player.STATE_BUFFERING -> R.string.poc_buffering
                Player.STATE_READY -> if (isRuleMedia) R.string.stream_ready else R.string.poc_ready
                Player.STATE_ENDED -> {
                    playRequested = false
                    subtitleLines = emptyList()
                    if (isRuleMedia) R.string.stream_ended else R.string.poc_ended
                }
                else -> mediaStatus
            }
        }

        override fun onRenderedFirstFrame() {
            if (videoOutput?.decodingIntoRenderer != true) recordFirstFrame()
        }

        override fun onPlayerError(error: PlaybackException) {
            firstFrameRequestedAt = 0L
            hasRenderedOutputFrame = false
            qaProbe?.reset()
            playRequested = false
            mediaStatus = when (error.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> R.string.player_media_timeout
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
                PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE -> R.string.player_source_unreachable
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
                PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> R.string.player_format_unsupported
                else -> R.string.poc_playback_failed
            }
            subtitleLines = emptyList()
            PlaybackDiagnostics.playbackError(error.errorCode)
            Log.e(PLAYBACK_TAG, "$sourceLabel $presentation playback failed: ${error.errorCodeName}")
        }
    }

    fun enableQaTracing(context: Context) {
        if (qaProbe == null && PlaybackQaLog.enabled(context)) qaProbe = PlaybackQaProbe(PlaybackQaLog::playback)
    }

    fun beginQaSpaceSwitch(destination: VideoSpace) {
        val probe = qaProbe ?: return
        val current = presentation ?: return
        val state = currentClock()
        if (!state.playing || !state.ready) return
        probe.beginSwitch(current, destination, mediaGeneration, SystemClock.elapsedRealtime(), state.positionMs, playbackSpeed)
    }

    fun cancelQaSpaceSwitch(destination: VideoSpace) {
        qaProbe?.cancelSwitch(destination)
    }

    fun attach(context: Context, route: VideoOutputRoute<Surface>) {
        mainHandler.removeCallbacks(releaseIfUnused)
        enableQaTracing(context)
        if (playbackContext == null) {
            playbackContext = context.applicationContext
            anime4kAvailable = isAnime4kAvailable(context)
        }
        if (player == null) {
            if (releasedPlayback == null) restoreAnime4kDefault()
            val activePlayer = ExoPlayer.Builder(context.applicationContext)
                .setTrackSelector(SubtitleTrackSelector(context.applicationContext))
                .setSeekBackIncrementMs(10_000L)
                .setSeekForwardIncrementMs(10_000L)
                .build()
            player = activePlayer
            val preferences = context.getSharedPreferences(PLAYER_CONTROL_PREFERENCES, Context.MODE_PRIVATE)
            controlPreferences = preferences
            skipPointPreferences = context.getSharedPreferences(SKIP_POINT_PREFERENCES, Context.MODE_PRIVATE)
            val savedVolume = preferences.getFloat(VOLUME_PREFERENCE, 1f)
            val savedSpeed = preferences.getFloat(SPEED_PREFERENCE, 1f)
            activePlayer.volume = if (savedVolume.isFinite()) savedVolume.coerceIn(0f, 1f) else 1f
            activePlayer.setPlaybackSpeed(if (savedSpeed in playbackSpeeds) savedSpeed else 1f)
            appVolume = activePlayer.volume
            playbackSpeed = activePlayer.playbackParameters.speed
            val traceStereoTiming = PlaybackQaLog.enabled(context)
            val output = Anime4kPlaybackOutput(
                context.applicationContext,
                activePlayer::setVideoSurface,
                ::recordFirstFrame,
                onStereoState = { stereoState = it },
                onStereoTiming = { mediaUs, outputNs, releaseNs ->
                    if (traceStereoTiming && stereoState == StereoPlaybackState.Active && player === activePlayer && activePlayer.isPlaying) {
                        val postDelayMs = ((System.nanoTime() - outputNs).coerceAtLeast(0L)) / 1_000_000L
                        val clockAtSwap = activePlayer.currentPosition - (postDelayMs * playbackSpeed).toLong()
                        val offsetMs = clockAtSwap - mediaUs / 1_000L
                        val renderLagMs = (outputNs - releaseNs) / 1_000_000L
                        Log.i("KazumiStereo", "timing media_us=$mediaUs clock_video_ms=$offsetMs codec_release_to_swap_ms=$renderLagMs")
                    }
                },
                onAnime4kState = { if (player === activePlayer) anime4kState = it },
            )
            videoOutput = output
            output.setAnime4kProfile(currentAnime4kProfile)
            activePlayer.setVideoFrameMetadataListener { presentationTimeUs, releaseTimeNs, _, _ ->
                output.recordFrameMetadata(presentationTimeUs, releaseTimeNs)
            }
            applySubtitleSelection(activePlayer)
            applyAudioSelection(activePlayer)
            activePlayer.addListener(listener)
            if (qaProbe != null) activePlayer.addAnalyticsListener(qaAnalyticsListener)
            releasedPlayback?.let { bookmark ->
                setMedia(activePlayer, bookmark.item, bookmark.positionMs)
                activePlayer.prepare()
            }
            releasedPlayback = null
        }
        routes.add(route)
        if (route.space == VideoSpace.Shared) returningToShared = false
        updateOutput()
    }

    fun expectSharedWindow() {
        returningToShared = true
    }

    fun detach(route: VideoOutputRoute<Surface>, releaseWindow: () -> Unit) {
        routes.remove(route)
        updateOutput()
        val current = videoOutput
        if (current == null) releaseWindow() else current.releaseWindow(releaseWindow)
        if (routes.isEmpty) {
            // Allow a short gap before releasing the decoder when neither window owns it.
            mainHandler.postDelayed(releaseIfUnused, 2_000L)
        }
    }

    fun updateOutput() {
        val preferred = routes.preferred()
        val nextSurface = preferred?.surface
        val previousPresentation = presentation
        presentation = preferred?.space
        if (presentation != previousPresentation) PlaybackDiagnostics.surfaceChanged(presentation)
        if (boundSurface === nextSurface) return

        boundSurface = nextSurface
        hasRenderedOutputFrame = false
        val activePlayer = player ?: return
        Log.i(
            PLAYBACK_TAG,
            "$sourceLabel output $previousPresentation -> $presentation " +
                "at position=${activePlayer.currentPosition}ms playRequested=$playRequested",
        )
        firstFrameRequestedAt = if (nextSurface != null && playRequested) SystemClock.elapsedRealtime() else 0L
        videoOutput?.setOutput(nextSurface, stereoEnabled && nextSurface != null, preferred?.setStereoLayout)
        startQueuedStream()
        activePlayer.playWhenReady = playRequested && nextSurface != null
        publishClock()
    }

    fun changeStereoEnabled(enabled: Boolean) {
        stereoEnabled = enabled
        videoOutput?.setStereoRequested(enabled && boundSurface != null)
    }

    fun changeAnime4kProfile(profile: Anime4kProfile?) {
        if (!anime4kAvailable) return
        currentAnime4kProfile = profile
        videoOutput?.setAnime4kProfile(profile)
    }

    private fun restoreAnime4kDefault() {
        val context = playbackContext ?: return
        changeAnime4kProfile(anime4kProfile(context))
    }

    private fun recordFirstFrame() {
        if (boundSurface == null) return
        hasRenderedOutputFrame = true
        if (firstFrameRequestedAt == 0L) return
        val elapsedMs = SystemClock.elapsedRealtime() - firstFrameRequestedAt
        firstFrameRequestedAt = 0L
        PlaybackDiagnostics.firstFrame(presentation, elapsedMs)
        Log.i(
            PLAYBACK_TAG,
            "$sourceLabel $presentation first frame after ${elapsedMs}ms at position=${player?.currentPosition}ms",
        )
    }

    fun openMedia(
        media: WatchMedia,
        title: String,
        startPositionMs: Long = 0L,
        startPlaying: Boolean = true,
        beforeReplace: () -> Unit = {},
    ): Boolean {
        val request = StreamRequest.from(media) ?: return false
        val submittedAtMs = qaProbe?.let { SystemClock.elapsedRealtime() }
        beforeReplace()
        resetSelection()
        if (startPlaying && submittedAtMs != null) {
            qaProbe?.beginPlayback(qaMediaFormat(request), mediaGeneration, submittedAtMs)
        }
        val start = startPositionMs.coerceAtLeast(0L)
        stream = StreamSelection(request, title.trim().takeIf(String::isNotEmpty), start)
        danmakuStartMs = start
        queuedStream = true
        playRequested = startPlaying
        startQueuedStream()
        publishClock()
        return true
    }

    fun beginSamples() {
        if (stream == null) {
            restoreAnime4kDefault()
            return
        }
        resetSelection()
        stream = null
        sample = VideoSample.M01
    }

    private fun startQueuedStream() {
        val activePlayer = player ?: return
        val selection = stream ?: return
        if (!queuedStream || boundSurface == null) return
        queuedStream = false
        setMedia(activePlayer, buildMediaItem(selection), selection.startPosition())
        firstFrameRequestedAt = SystemClock.elapsedRealtime()
        activePlayer.prepare()
        activePlayer.playWhenReady = playRequested
    }

    private fun buildMediaItem(selection: StreamSelection?): MediaItem =
        if (selection == null) {
            MediaItem.Builder().setUri(sample.uri).setMediaId(sample.name).build()
        } else {
            MediaItem.Builder()
                .setUri(selection.request.url)
                .setMimeType(selection.request.mimeType)
                .setMediaId("rule-media")
                .build()
        }

    private fun setMedia(activePlayer: ExoPlayer, item: MediaItem, positionMs: Long = C.TIME_UNSET) {
        val key = item.localConfiguration?.uri?.toString()?.let(::playbackSkipKey)
        skipPointKey = key
        val storage = skipPointPreferences
        skipPoints = if (key != null && storage != null) {
            PlaybackSkipPoints(
                durationMs = storage.getLong("${key}_duration", 0),
                introEndMs = storage.getLong("${key}_intro", 0),
                creditsStartMs = storage.getLong("${key}_credits", 0),
            )
        } else PlaybackSkipPoints()
        val request = stream?.request
        if (request == null) {
            activePlayer.setMediaItem(item, positionMs)
        } else {
            val network = DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(request.headers)
            val source = DefaultMediaSourceFactory(network).createMediaSource(item)
            activePlayer.setMediaSource(source, positionMs)
        }
    }

    fun togglePlayback() {
        val activePlayer = player ?: return
        if (playRequested) {
            playRequested = false
            activePlayer.pause()
            publishClock()
            return
        }

        if (boundSurface == null) return
        if (activePlayer.mediaItemCount == 0) {
            setMedia(activePlayer, buildMediaItem(stream), stream?.startPosition() ?: C.TIME_UNSET)
        }
        playRequested = true
        when (activePlayer.playbackState) {
            Player.STATE_IDLE -> {
                firstFrameRequestedAt = SystemClock.elapsedRealtime()
                activePlayer.prepare()
            }
            Player.STATE_ENDED -> activePlayer.seekTo(0L)
        }
        activePlayer.play()
        publishClock()
    }

    fun handOffPlayback(launch: () -> Boolean): Boolean {
        val wasPlaying = playRequested && player != null
        if (wasPlaying) togglePlayback()
        val launched = launch()
        if (!launched && wasPlaying) togglePlayback()
        return launched
    }

    fun seekFromTimeline(generation: Long, fraction: Float) {
        val activePlayer = player ?: return
        if (generation != mediaGeneration || boundSurface == null || !canScrub ||
            !activePlayer.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        ) return
        val position = playbackPosition(fraction, activePlayer.duration) ?: return
        activePlayer.playWhenReady = playRequested
        activePlayer.seekTo(position)
        publishClock()
    }

    fun changeAppVolume(value: Float) {
        val activePlayer = player ?: return
        if (!value.isFinite() || !activePlayer.isCommandAvailable(Player.COMMAND_SET_VOLUME)) return
        activePlayer.volume = value.coerceIn(0f, 1f)
        appVolume = activePlayer.volume
        controlPreferences?.edit { putFloat(VOLUME_PREFERENCE, appVolume) }
    }

    fun changePlaybackSpeed(value: Float) {
        val activePlayer = player ?: return
        if (value !in playbackSpeeds || !activePlayer.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) return
        activePlayer.setPlaybackSpeed(value)
        playbackSpeed = activePlayer.playbackParameters.speed
        controlPreferences?.edit { putFloat(SPEED_PREFERENCE, playbackSpeed) }
        publishClock()
    }

    fun seekToPreview() {
        player?.seekTo(5_000L)
        publishClock()
    }

    fun seekBack() {
        player?.seekBack()
        publishClock()
    }

    fun seekForward() {
        player?.seekForward()
        publishClock()
    }

    fun selectSubtitles(choice: SubtitleSelection): Boolean {
        if (choice is SubtitleSelection.Track && subtitleTracks.none { it.selection == choice && it.issue == null }) {
            subtitleSelectionUnavailable = true
            return false
        }
        subtitleSelectionUnavailable = false
        if (subtitleSelection == choice) return true
        subtitleSelection = choice
        subtitleLines = emptyList()
        subtitleContainsImages = false
        player?.let(::applySubtitleSelection)
        return true
    }

    fun selectAudioTrack(choice: AudioTrackChoice?) {
        if (audioTrackChoice == choice || (choice != null && audioTracks.none { it.choice == choice })) return
        audioTrackChoice = choice
        player?.let(::applyAudioSelection)
    }

    private fun applyAudioSelection(activePlayer: ExoPlayer) {
        val parameters = activePlayer.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        audioTrackChoice?.let { parameters.setOverrideForType(TrackSelectionOverride(it.group, it.index)) }
        activePlayer.trackSelectionParameters = parameters.build()
    }

    fun markSkipPoint(point: SkipPoint, positionMs: Long = currentClock().positionMs): Boolean {
        if (!canSetSkipPoints) return false
        val key = skipPointKey ?: return false
        val updated = skipPoints.withPoint(point, positionMs, currentClock().durationMs) ?: return false
        skipPointPreferences?.edit()
            ?.putLong("${key}_duration", updated.durationMs)
            ?.putLong("${key}_intro", updated.introEndMs)
            ?.putLong("${key}_credits", updated.creditsStartMs)
            ?.apply()
        skipPoints = updated
        return true
    }

    fun clearSkipPoints() {
        val key = skipPointKey ?: return
        skipPointPreferences?.edit()
            ?.remove("${key}_duration")
            ?.remove("${key}_intro")
            ?.remove("${key}_credits")
            ?.apply()
        skipPoints = PlaybackSkipPoints()
    }

    fun skip(point: SkipPoint) {
        if (!canSetSkipPoints) return
        val clock = currentClock()
        val position = skipPoints.target(point, clock.positionMs, clock.durationMs) ?: return
        player?.seekTo(position)
        publishClock()
    }

    private fun applySubtitleSelection(activePlayer: ExoPlayer) {
        val choice = subtitleSelection
        val parameters = activePlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, choice == SubtitleSelection.Off)
        if (choice is SubtitleSelection.Track) {
            parameters.setOverrideForType(TrackSelectionOverride(choice.group, choice.index))
        }
        activePlayer.trackSelectionParameters = parameters.build()
    }

    fun currentClock(): PlaybackClock {
        val activePlayer = player
        if (activePlayer == null || activePlayer.currentMediaItem == null) {
            if (queuedStream) return PlaybackClock(positionMs = stream?.startPositionMs ?: 0L)
            return if (releasedPlayback == null) PlaybackClock() else clock
        }
        val playbackState = activePlayer.playbackState
        return PlaybackClock(
            positionMs = activePlayer.currentPosition.coerceAtLeast(0L),
            durationMs = activePlayer.duration.coerceAtLeast(0L),
            playing = boundSurface != null && activePlayer.isPlaying,
            ready = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED,
            ended = playbackState == Player.STATE_ENDED,
        )
    }

    private fun publishClock() {
        mainHandler.removeCallbacks(clockTick)
        clockSampledAtMs = SystemClock.elapsedRealtime()
        clockPlaybackSpeed = player?.playbackParameters?.speed ?: 1f
        clock = currentClock()
        if (clock.playing) mainHandler.postDelayed(clockTick, CLOCK_SAMPLE_MS)
    }

    private fun StreamSelection.startPosition(): Long = startPositionMs.takeIf { it > 0L } ?: C.TIME_UNSET

    fun switchSample() {
        if (stream != null) return
        resetSelection()
        sample = if (sample == VideoSample.M01) VideoSample.M02 else VideoSample.M01
    }

    private fun resetSelection() {
        mediaGeneration++
        qaProbe?.reset()
        videoAspectRatio = DEFAULT_VIDEO_ASPECT
        queuedStream = false
        playRequested = false
        streamSeekable = false
        danmakuStartMs = 0L
        firstFrameRequestedAt = 0L
        hasRenderedOutputFrame = false
        skipPointKey = null
        skipPoints = PlaybackSkipPoints()
        audioTrackChoice = null
        audioTracks = emptyList()
        releasedPlayback = null
        subtitleSelection = subtitleSelection.forNewMedia()
        clearSubtitleOutput()
        videoOutput?.resetVideo()
        restoreAnime4kDefault()
        player?.let { activePlayer ->
            activePlayer.pause()
            activePlayer.stop()
            activePlayer.clearMediaItems()
            applySubtitleSelection(activePlayer)
            applyAudioSelection(activePlayer)
        }
        mediaStatus = R.string.poc_waiting_play
        publishClock()
    }

    private fun releasePlayer() {
        val activePlayer = player ?: return
        val lastClock = currentClock()
        if (returningToShared || stream != null) {
            releasedPlayback = activePlayer.currentMediaItem?.let { item ->
                PlaybackBookmark(item, activePlayer.currentPosition)
            }
        }
        activePlayer.removeListener(listener)
        if (qaProbe != null) activePlayer.removeAnalyticsListener(qaAnalyticsListener)
        activePlayer.release()
        player = null
        hasRenderedOutputFrame = false
        stereoState = StereoPlaybackState.Off
        anime4kState = Anime4kPlaybackState.Off
        audioTracks = emptyList()
        videoOutput?.close()
        videoOutput = null
        clearSubtitleOutput()
        clock = lastClock.copy(playing = false, ended = false)
        publishClock()
        if (releasedPlayback == null && stream == null) {
            sample = VideoSample.M01
            mediaGeneration++
            videoAspectRatio = DEFAULT_VIDEO_ASPECT
            playRequested = false
            mediaStatus = R.string.poc_waiting_play
        }
    }

    private fun clearSubtitleOutput() {
        activeSubtitle = null
        subtitleTracks = emptyList()
        subtitleSelectionUnavailable = false
        subtitleContainsImages = false
        subtitleLines = emptyList()
    }
}
