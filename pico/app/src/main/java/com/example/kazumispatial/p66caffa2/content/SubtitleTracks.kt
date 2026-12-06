package com.example.kazumispatial.p66caffa2.content

import android.content.Context
import android.util.Pair
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.MappingTrackSelector.MappedTrackInfo

internal sealed interface SubtitleSelection {
    data object Auto : SubtitleSelection
    data object Off : SubtitleSelection
    data class Track(val group: TrackGroup, val index: Int) : SubtitleSelection
}

internal enum class SubtitleTrackIssue { Bitmap, Format }

internal data class SubtitleTrackOption(
    val selection: SubtitleSelection.Track,
    val label: String?,
    val language: String?,
    val selectedInPlayer: Boolean,
    val issue: SubtitleTrackIssue?,
)

internal fun SubtitleSelection.forNewMedia(): SubtitleSelection =
    if (this is SubtitleSelection.Track) SubtitleSelection.Auto else this

internal fun SubtitleSelection.forAvailableTracks(options: List<SubtitleTrackOption>?): SubtitleSelection {
    // Null denotes a transient Tracks.EMPTY before Media3 has reported the media's tracks.
    return if (this is SubtitleSelection.Track && options != null && options.none { it.selection == this && it.issue == null }) {
        SubtitleSelection.Auto
    } else {
        this
    }
}

private val bitmapSubtitleTypes = setOf(
    MimeTypes.APPLICATION_PGS,
    MimeTypes.APPLICATION_VOBSUB,
    MimeTypes.APPLICATION_DVBSUBS,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal fun subtitleTrackIssue(mimeType: String?, codecs: String?, supported: Boolean): SubtitleTrackIssue? {
    // The 1.6.1 extractors report most subtitles as Media3 cues and retain the original MIME in codecs.
    val sourceMimeType = if (mimeType == MimeTypes.APPLICATION_MEDIA3_CUES) codecs?.substringBefore(' ') else mimeType
    if (sourceMimeType in bitmapSubtitleTypes) return SubtitleTrackIssue.Bitmap
    if (!supported) return SubtitleTrackIssue.Format
    // The default TextRenderer accepts transcoded cues and has exceptions for raw CEA captions.
    return when (mimeType) {
        MimeTypes.APPLICATION_MEDIA3_CUES,
        MimeTypes.APPLICATION_CEA608,
        MimeTypes.APPLICATION_MP4CEA608,
        MimeTypes.APPLICATION_CEA708 -> null
        else -> SubtitleTrackIssue.Format
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun Tracks.embeddedSubtitleTracks(): List<SubtitleTrackOption> = buildList {
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (index in 0 until group.length) {
            val format = group.getTrackFormat(index)
            add(
                SubtitleTrackOption(
                    selection = SubtitleSelection.Track(group.mediaTrackGroup, index),
                    label = format.label?.trim()?.take(100)?.takeIf(String::isNotEmpty),
                    language = format.language?.takeUnless { it == C.LANGUAGE_UNDETERMINED },
                    selectedInPlayer = group.isTrackSelected(index),
                    issue = subtitleTrackIssue(format.sampleMimeType, format.codecs, group.isTrackSupported(index)),
                ),
            )
        }
    }
}

/** Keeps Media3's language/default choice in Auto among tracks that the text overlay can present. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class SubtitleTrackSelector(context: Context) : DefaultTrackSelector(context) {
    override fun selectTextTrack(
        mappedTrackInfo: MappedTrackInfo,
        rendererFormatSupports: Array<Array<IntArray>>,
        params: Parameters,
        selectedAudioLanguage: String?,
    ): Pair<ExoTrackSelection.Definition, Int>? {
        val eligible = rendererFormatSupports.copyOf()
        for (renderer in 0 until mappedTrackInfo.rendererCount) {
            if (mappedTrackInfo.getRendererType(renderer) != C.TRACK_TYPE_TEXT) continue
            val groups = mappedTrackInfo.getTrackGroups(renderer)
            eligible[renderer] = Array(groups.length) { groupIndex ->
                val group = groups[groupIndex]
                IntArray(group.length) { index ->
                    val capabilities = rendererFormatSupports[renderer][groupIndex][index]
                    val supported = RendererCapabilities.getFormatSupport(capabilities) == C.FORMAT_HANDLED
                    val format = group.getFormat(index)
                    if (subtitleTrackIssue(format.sampleMimeType, format.codecs, supported) == null) capabilities
                    else RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)
                }
            }
        }
        return super.selectTextTrack(mappedTrackInfo, eligible, params, selectedAudioLanguage)
    }
}
