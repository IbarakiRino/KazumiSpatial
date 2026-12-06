package com.example.kazumispatial.p66caffa2.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.menu.BasicMenuItem
import com.pico.spatial.ui.design.menu.MenuItem
import java.util.Locale

@Composable
internal fun SubtitleOverlay(lines: List<String>, modifier: Modifier = Modifier) {
    if (lines.isEmpty()) return
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.BottomCenter) {
        val fontSize = with(LocalDensity.current) { (maxHeight * 0.05f).toSp() }
        Text(
            text = lines.joinToString("\n"),
            modifier = Modifier
                .padding(bottom = maxHeight * 0.045f)
                .widthIn(max = maxWidth * 0.9f)
                .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            color = Color.White,
            style = PicoTheme.typography.bodyMedium.copy(fontSize = fontSize, lineHeight = fontSize * 1.25f),
            textAlign = TextAlign.Center,
            maxLines = 5,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal val PlaybackSession.hasSubtitleOptions: Boolean
    get() = subtitleTracks.isNotEmpty() || subtitleSelectionUnavailable || subtitleSelection == SubtitleSelection.Off

@Composable
internal fun SubtitleTrackOptions(session: PlaybackSession, onSelected: () -> Unit) {
    val tracks = session.subtitleTracks
    fun select(selection: SubtitleSelection) {
        if (session.selectSubtitles(selection)) onSelected()
    }

    if (session.subtitleSelectionUnavailable) {
        SubtitleMenuNotice(stringResource(R.string.subtitle_choice_unavailable))
    }
    if (tracks.isNotEmpty() && tracks.all { it.issue != null }) {
        SubtitleMenuNotice(stringResource(R.string.subtitle_no_supported_tracks))
    } else if (session.subtitleContainsImages) {
        SubtitleMenuNotice(stringResource(R.string.subtitle_image_cues_hidden))
    }
    SubtitleMenuItem(
        title = stringResource(R.string.subtitle_auto),
        selected = session.subtitleSelection == SubtitleSelection.Auto,
        onClick = { select(SubtitleSelection.Auto) },
    )
    SubtitleMenuItem(
        title = stringResource(R.string.subtitle_off),
        selected = session.subtitleSelection == SubtitleSelection.Off,
        onClick = { select(SubtitleSelection.Off) },
    )
    tracks.forEachIndexed { index, option ->
        val name = option.label ?: option.language?.let { tag ->
            Locale.forLanguageTag(tag).displayLanguage.takeIf(String::isNotBlank)
        }
        val title = if (name == null) {
            stringResource(R.string.subtitle_track, index + 1)
        } else {
            stringResource(R.string.subtitle_named_track, index + 1, name)
        }
        if (option.issue == null) {
            SubtitleMenuItem(title, session.subtitleSelection == option.selection) {
                select(option.selection)
            }
        } else {
            val reason = when (option.issue) {
                SubtitleTrackIssue.Bitmap -> R.string.subtitle_bitmap_unsupported
                SubtitleTrackIssue.Format -> R.string.subtitle_format_unsupported
            }
            BasicMenuItem {
                Column {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(reason), style = PicoTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SubtitleMenuNotice(message: String) {
    BasicMenuItem(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(message, style = PicoTheme.typography.bodySmall)
    }
}

@Composable
private fun SubtitleMenuItem(title: String, selected: Boolean, onClick: () -> Unit) {
    MenuItem(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        subtitle = if (selected) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
        onClick = onClick,
    )
}
