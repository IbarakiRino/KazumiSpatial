package com.example.kazumispatial.p66caffa2.content

import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.Message
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement

internal data class DanmakuAnime(val id: Long, val title: String, val type: String)

internal data class DanmakuAnimeResults(val animes: List<DanmakuAnime>, val hasMore: Boolean)

internal data class DanmakuEpisode(val id: Long, val title: String)

internal sealed interface DanmakuMatchPage {
    data object LinkedEpisodes : DanmakuMatchPage
    data object Search : DanmakuMatchPage
    data class AnimeEpisodes(val anime: DanmakuAnime) : DanmakuMatchPage
}

internal data class DanmakuMatchState(
    val page: DanmakuMatchPage,
    val query: String,
    val searchResults: DanmakuAnimeResults? = null,
    val episodes: List<DanmakuEpisode> = emptyList(),
    val loading: Boolean = false,
    @StringRes val message: Int = 0,
)

@Composable
internal fun DanmakuMatchControls(features: PlaybackFeatures, hitSize: Dp = 44.dp) {
    val match = features.danmakuMatch
    val context = LocalContext.current
    val selection = features.currentSelection
    var pickingFor by remember(selection) { mutableStateOf<WatchSelection?>(null) }
    var pickerFailed by remember(selection, match != null) { mutableStateOf(false) }
    val picker = rememberDocumentPicker(remember { ActivityResultContracts.OpenDocument() }) { uri ->
        val requestedSelection = pickingFor
        pickingFor = null
        if (uri != null && requestedSelection != null) {
            features.importLocalDanmaku(requestedSelection) {
                readLocalDanmaku(context.applicationContext, uri)
            }
        }
    }
    Box {
        val label = when {
            features.danmakuLoading -> R.string.player_danmaku_loading
            match != null -> R.string.danmaku_close_match
            features.danmakuEnabled -> R.string.player_danmaku_hide
            else -> R.string.player_danmaku_show
        }
        PlayerIconButton(
            PicoIcons.Outlined.Message,
            label,
            enabled = !features.danmakuLoading,
            selected = features.danmakuEnabled || match != null,
            hitSize = hitSize,
            onClick = features::toggleDanmaku,
        )
        if (match != null) {
            val position = if (hitSize > 44.dp) {
                rememberMenuPositionProvider(
                    horizontalPlacement = HorizontalPlacement.alignEnd(),
                    verticalPlacement = VerticalPlacement.above(offset = 8.dp),
                )
            } else {
                rememberMenuPositionProvider()
            }
            Menu(onDismissRequest = features::dismissDanmakuMatch, positionProvider = position) {
                DanmakuMatchMenu(
                    features = features,
                    match = match,
                    pickerAvailable = picker != null,
                    pickerFailed = pickerFailed,
                    onImport = {
                        if (picker != null && selection != null && pickingFor == null) {
                            pickerFailed = false
                            pickingFor = selection
                            try {
                                picker.launch(arrayOf("application/xml", "text/xml", "text/plain", "application/octet-stream"))
                            } catch (_: ActivityNotFoundException) {
                                pickingFor = null
                                pickerFailed = true
                            } catch (_: SecurityException) {
                                pickingFor = null
                                pickerFailed = true
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun DanmakuMatchMenu(
    features: PlaybackFeatures,
    match: DanmakuMatchState,
    pickerAvailable: Boolean,
    pickerFailed: Boolean,
    onImport: () -> Unit,
) {
    val selection = features.currentSelection ?: return
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    val onlineUnavailable = match.message == R.string.danmaku_not_configured
    LaunchedEffect(match.page, onlineUnavailable) { listState.scrollToItem(0) }
    LazyColumn(
        state = listState,
        // PICO Menu measures intrinsic size. Bound the lazy list before that query.
        modifier = Modifier.size(width = 360.dp, height = 320.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val title = if (onlineUnavailable) R.string.danmaku_local_source else R.string.danmaku_choose_match
                Text(stringResource(title), modifier = Modifier.weight(1f))
                Button(onClick = features::dismissDanmakuMatch) {
                    Text(stringResource(R.string.settings_cancel))
                }
            }
        }
        item {
            Text(
                stringResource(R.string.danmaku_watch_context, selection.subject.displayTitle, selection.episode.title),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (pickerAvailable) {
            item {
                MenuItem(
                    title = { Text(stringResource(R.string.danmaku_import_xml)) },
                    onClick = onImport,
                )
            }
        } else {
            item { Text(stringResource(R.string.danmaku_import_shared_space)) }
        }
        if (pickerFailed) item { Text(stringResource(R.string.danmaku_import_picker_failed)) }
        if (onlineUnavailable) {
            item { Text(stringResource(R.string.danmaku_online_unavailable_import)) }
            return@LazyColumn
        }
        val page = match.page
        when (page) {
            DanmakuMatchPage.LinkedEpisodes -> item {
                MenuItem(
                    title = { Text(stringResource(R.string.danmaku_search_another)) },
                    onClick = features::showDanmakuSearch,
                )
            }
            DanmakuMatchPage.Search -> {
                item { DanmakuSearchInput(features, match) { focus.clearFocus() } }
                match.searchResults?.let { result ->
                    if (result.animes.isEmpty()) item { Text(stringResource(R.string.danmaku_anime_empty)) }
                    if (result.hasMore) item { Text(stringResource(R.string.danmaku_search_more)) }
                    items(result.animes, key = { "anime-${it.id}" }) { anime ->
                        MenuItem(
                            title = { Text(anime.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            subtitle = if (anime.type.isBlank()) null else ({ Text(anime.type) }),
                            onClick = { features.selectDanmakuAnime(anime) },
                        )
                    }
                }
            }
            is DanmakuMatchPage.AnimeEpisodes -> {
                item { Text(page.anime.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                item {
                    MenuItem(title = { Text(stringResource(R.string.watch_back)) }, onClick = features::showDanmakuSearch)
                }
            }
        }
        if (match.loading) {
            item { CatalogLoading(stringResource(R.string.danmaku_match_loading)) }
        } else if (match.message != 0) {
            item { Text(stringResource(match.message)) }
            item { MenuItem(title = { Text(stringResource(R.string.catalog_retry)) }, onClick = features::retryDanmakuMatch) }
        } else if (page != DanmakuMatchPage.Search) {
            if (match.episodes.isEmpty()) item { Text(stringResource(R.string.danmaku_episode_empty)) }
            items(match.episodes, key = { "episode-${it.id}" }) { episode ->
                MenuItem(
                    title = { Text(episode.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = { features.selectDanmakuEpisode(episode) },
                )
            }
        }
    }
}

@Composable
private fun DanmakuSearchInput(features: PlaybackFeatures, match: DanmakuMatchState, clearFocus: () -> Unit) {
    val canSubmit = match.query.isNotBlank() && !match.loading
    val submit = {
        if (canSubmit) {
            clearFocus()
            features.searchDanmakuAnime()
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SearchField(
            value = match.query,
            onValueChange = features::editDanmakuQuery,
            onSearch = { submit() },
            placeholder = { Text(stringResource(R.string.danmaku_search_title)) },
            modifier = Modifier.weight(1f),
        )
        Button(enabled = canSubmit, onClick = submit) {
            Text(stringResource(R.string.catalog_search))
        }
    }
}
