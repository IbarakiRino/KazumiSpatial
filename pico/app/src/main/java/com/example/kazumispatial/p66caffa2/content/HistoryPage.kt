package com.example.kazumispatial.p66caffa2.content

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.Delete
import java.net.URI
import java.net.URISyntaxException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal suspend fun resolveHistoryPlayback(
    entry: WatchHistoryEntry,
    source: CatalogDataSource,
): WatchPlayback? {
    val previous = entry.selection
    val refreshed = source.ruleEpisodes(previous.ruleId, previous.source)
    val episode = findHistoryEpisode(previous.episode, refreshed) ?: return null
    val selection = previous.copy(episode = episode)
    val position = source.savedPosition(previous)
    return WatchPlayback(source.resolveRuleEpisode(previous.ruleId, episode.url), selection, position, refreshed)
}

internal fun findHistoryEpisode(saved: WatchEpisode, candidates: List<WatchEpisode>): WatchEpisode? {
    val indexed = candidates.firstOrNull { it.roadIndex == saved.roadIndex && it.number == saved.number }
    if (saved.url.isBlank()) return indexed
    if (indexed?.url == saved.url) return indexed
    candidates.firstOrNull { it.url == saved.url }?.let { return it }

    // A direct source can issue fresh signed query values for the same episode.
    return indexed?.takeIf {
        it.road == saved.road && it.title == saved.title && sameMediaEndpoint(it.url, saved.url)
    }
}

private fun sameMediaEndpoint(first: String, second: String): Boolean = try {
    val left = URI(first)
    val right = URI(second)
    left.host != null && left.scheme.equals(right.scheme, ignoreCase = true) &&
        left.host.equals(right.host, ignoreCase = true) && left.port == right.port &&
        left.rawPath == right.rawPath
} catch (_: URISyntaxException) {
    false
}

@Composable
internal fun HistoryPage(
    source: CatalogDataSource,
    awaitSavedProgress: suspend () -> Unit,
    onBack: () -> Unit,
    onResume: (WatchPlayback) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var entries by remember(source) { mutableStateOf<List<WatchHistoryEntry>?>(null) }
    var loading by remember(source) { mutableStateOf(false) }
    var opening by remember(source) { mutableStateOf(false) }
    var removing by remember(source) { mutableStateOf(false) }
    var pendingRemoval by remember(source) { mutableStateOf<WatchHistoryEntry?>(null) }
    var loadFailed by remember(source) { mutableStateOf(false) }
    var openFailed by remember(source) { mutableStateOf(false) }
    var removeFailed by remember(source) { mutableStateOf(false) }

    suspend fun refresh() {
        loading = true
        loadFailed = false
        try {
            awaitSavedProgress()
            val records = source.history()
            currentCoroutineContext().ensureActive()
            entries = records
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            loadFailed = true
        } finally {
            loading = false
        }
    }

    fun confirmRemoval(selection: WatchSelection) {
        removing = true
        removeFailed = false
        scope.launch {
            try {
                awaitSavedProgress()
                val remaining = source.removeHistory(selection.ruleId, selection.subject.id)
                ensureActive()
                entries = remaining
                pendingRemoval = null
            } catch (_: Exception) {
                ensureActive()
                pendingRemoval = null
                removeFailed = true
            } finally {
                removing = false
            }
        }
    }

    LaunchedEffect(source) { refresh() }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerIconButton(PicoIcons.Outlined.ArrowLeft, R.string.watch_back, enabled = !removing, onClick = onBack)
            Text(stringResource(R.string.watch_history), style = PicoTheme.typography.headlineMedium)
        }
        if (loading || opening || removing) {
            val status = when {
                removing -> R.string.history_removing
                opening -> R.string.history_opening
                else -> R.string.history_loading
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text(stringResource(status))
            }
        }
        if (loadFailed) {
            Text(stringResource(R.string.history_load_failed))
            Button(enabled = !loading && !removing, onClick = { scope.launch { refresh() } }) {
                Text(stringResource(R.string.catalog_retry))
            }
        }
        if (openFailed) Text(stringResource(R.string.history_resume_failed))
        if (removeFailed) Text(stringResource(R.string.history_remove_failed))
        val records = entries.orEmpty()
        if (entries != null && records.isEmpty()) {
            Text(stringResource(R.string.history_empty))
        }
        val canSelect = !opening && !loading && !removing && pendingRemoval == null
        LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(records, key = { it.selection.ruleId + ":" + it.selection.subject.id }) { entry ->
                val selection = entry.selection
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ListItem(
                            modifier = Modifier.weight(1f).clickable(enabled = canSelect, role = Role.Button) {
                                opening = true
                                openFailed = false
                                removeFailed = false
                                scope.launch {
                                    try {
                                        val playback = resolveHistoryPlayback(entry, source)
                                        ensureActive()
                                        openFailed = playback == null || !onResume(playback)
                                    } catch (_: Exception) {
                                        ensureActive()
                                        openFailed = true
                                    } finally {
                                        opening = false
                                    }
                                }
                            },
                            headlineContent = {
                                Text(localizedCatalogTitle(selection.subject), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                val seconds = entry.positionMs.coerceAtLeast(0) / 1_000
                                val watchedAt = remember(context, entry.updatedAtMs) {
                                    entry.updatedAtMs.takeIf { it > 0 }?.let {
                                        DateUtils.formatDateTime(
                                            context,
                                            it,
                                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
                                        )
                                    }
                                }
                                Column {
                                    Text(
                                        stringResource(R.string.history_episode_progress, selection.episode.title, seconds / 60, seconds % 60),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (watchedAt != null) {
                                        Text(stringResource(R.string.history_watched_at, watchedAt))
                                    }
                                }
                            },
                        )
                        PlayerIconButton(PicoIcons.Outlined.Delete, R.string.history_remove, enabled = canSelect) {
                            pendingRemoval = entry
                            openFailed = false
                            removeFailed = false
                        }
                    }
                    if (pendingRemoval == entry) {
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .background(PicoTheme.colorScheme.fillTertiary, RoundedCornerShape(12.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(stringResource(R.string.history_confirm_remove, localizedCatalogTitle(selection.subject)))
                            Row(
                                modifier = Modifier.align(Alignment.End),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    enabled = !removing,
                                    colors = ButtonDefaults.buttonColors(Color.Transparent, PicoTheme.colorScheme.labelPrimary),
                                    onClick = { pendingRemoval = null },
                                ) { Text(stringResource(R.string.settings_cancel)) }
                                Button(
                                    enabled = !removing,
                                    colors = ButtonDefaults.buttonColors(Color(0xFFA4262C), Color.White),
                                    onClick = { confirmRemoval(selection) },
                                ) { Text(stringResource(R.string.history_remove)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
