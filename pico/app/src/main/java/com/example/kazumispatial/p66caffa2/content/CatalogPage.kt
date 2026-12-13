package com.example.kazumispatial.p66caffa2.content

import android.content.Intent
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.platform.DiagnosticsActivity
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.VerticalDivider
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import java.time.LocalDate
import kotlinx.coroutines.ensureActive

private val surplusSynopsisLines = Regex("\\r?\\n(?:[ \\t]*\\r?\\n){2,}")

internal class KazumiHomeState {
    val catalog = CatalogPresenter()
    val library = CatalogLibraryPresenter(LocalDate.now().dayOfWeek.value.toLong())
    val playback = PlaybackFeatures()
    var pane by mutableStateOf<KazumiPane>(KazumiPane.Catalog)

    fun requestSourceSwitch(session: PlaybackSession) {
        val selection = playback.currentSelection ?: return
        if (pane != KazumiPane.Player || playback.changingEpisode) return
        val clock = session.currentClock()
        val position = if (clock.ended) 0L else clock.positionMs
        playback.setSourcePickerOpen(true)
        pane = KazumiPane.Sources(
            WatchRequest(
                subject = selection.subject,
                episode = null,
                sourceSwitch = WatchSourceSwitch(selection, position, session.playRequested),
                initialQuery = selection.title.takeIf { selection.subject == null },
            ),
        )
    }
}

internal sealed interface KazumiPane {
    data object Catalog : KazumiPane
    data object Player : KazumiPane
    data object History : KazumiPane
    data class Sources(val request: WatchRequest) : KazumiPane
    data class Settings(val previous: KazumiPane, val section: SettingsSection = SettingsSection.General) : KazumiPane
    data class BuiltInRules(val previous: KazumiPane) : KazumiPane
    data class WebDav(val previous: Settings) : KazumiPane
}

@Composable
internal fun KazumiHome(session: PlaybackSession, state: KazumiHomeState) {
    val appContext = LocalContext.current.applicationContext
    val source = remember(appContext) { createCatalogDataSource(appContext) }
    val discoverCache = remember(appContext) { DiskDiscoverCache(appContext) }
    val sourceFollows = remember(appContext) { SourceFollows(appContext) }
    val webDav = source as? WebDavSync
    SideEffect { session.enableQaTracing(appContext) }
    DisposableEffect(source) {
        onDispose {
            state.catalog.stopRequests()
            source?.close()
        }
    }

    if (source == null) {
        LaunchedEffect(state) { state.playback.showSamplePreview() }
        HomePage(session, state.playback)
        return
    }

    val locale = LocalConfiguration.current.locales[0]
    val episodeTitle: (WatchSelection) -> String = { selection ->
        appContext.getString(
            R.string.watch_now_playing,
            selection.subject?.titleForLanguage(locale.language) ?: selection.title,
            selection.episode.title,
        )
    }
    val openPlayback: (WatchPlayback) -> Boolean = { playback ->
        val keepDanmaku = (state.pane as? KazumiPane.Sources)?.request?.sourceSwitch != null &&
            state.playback.danmakuEnabled
        session.openMedia(
            media = playback.media,
            title = episodeTitle(playback.selection),
            startPositionMs = playback.startPositionMs,
            startPlaying = playback.startPlaying,
            beforeReplace = state.playback::finish,
        ).also { opened ->
            if (opened) {
                state.playback.startPlayback(playback, session, { createCatalogDataSource(appContext) }, episodeTitle)
                if (keepDanmaku) state.playback.toggleDanmaku()
                state.pane = KazumiPane.Player
            }
        }
    }

    when (val pane = state.pane) {
        KazumiPane.Player -> HomePage(
            session,
            state.playback,
            onChangeSource = { state.requestSourceSwitch(session) },
            onOpenCatalog = {
                state.playback.finish()
                session.beginSamples()
                state.pane = KazumiPane.Catalog
            },
        )
        KazumiPane.History -> HistoryPage(
            source,
            state.playback::awaitSavedProgress,
            onBack = { state.pane = KazumiPane.Catalog },
            onResume = openPlayback,
        )
        is KazumiPane.Settings -> SettingsPage(
            source = source,
            initialSection = pane.section,
            onBack = { state.pane = pane.previous },
            onOpenDiagnostics = {
                appContext.startActivity(
                    Intent(appContext, DiagnosticsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
            onOpenSamples = {
                state.catalog.stopRequests()
                state.playback.showSamplePreview()
                session.beginSamples()
                state.pane = KazumiPane.Player
            },
            onOpenBuiltInRules = { state.pane = KazumiPane.BuiltInRules(pane.copy(section = SettingsSection.Rules)) },
            onOpenWebDav = webDav?.let { { state.pane = KazumiPane.WebDav(pane.copy(section = SettingsSection.Tools)) } },
        )
        is KazumiPane.BuiltInRules -> BuiltInRulesPage(source) { state.pane = pane.previous }
        is KazumiPane.WebDav -> if (webDav != null) {
            WebDavPage(webDav, state.playback::awaitSavedProgress) { state.pane = pane.previous }
        } else {
            LaunchedEffect(pane) { state.pane = pane.previous }
        }
        is KazumiPane.Sources -> WatchPage(
            pane.request,
            source,
            state.playback::awaitSavedProgress,
            sourceFollows = sourceFollows,
            onBack = {
                state.playback.setSourcePickerOpen(false)
                state.pane = if (pane.request.sourceSwitch == null) KazumiPane.Catalog else KazumiPane.Player
            },
            onManageRules = { state.pane = KazumiPane.Settings(pane, SettingsSection.Rules) },
            onOpenBuiltInRules = { state.pane = KazumiPane.BuiltInRules(pane) },
            onPlay = openPlayback,
        )
        KazumiPane.Catalog -> CatalogPage(
            state.catalog,
            state.library,
            source,
            discoverCache = discoverCache,
            sourceFollows = sourceFollows,
            awaitSavedProgress = state.playback::awaitSavedProgress,
            onResume = openPlayback,
            onOpenHistory = {
                state.catalog.stopRequests()
                state.pane = KazumiPane.History
            },
            onOpenSettings = {
                state.catalog.stopRequests()
                state.pane = KazumiPane.Settings(KazumiPane.Catalog)
            },
            onWatch = { request ->
                state.catalog.stopRequests()
                state.pane = KazumiPane.Sources(request)
            },
        )
    }
}

@Composable
private fun CatalogPage(
    presenter: CatalogPresenter,
    library: CatalogLibraryPresenter,
    source: CatalogDataSource,
    discoverCache: DiscoverCache,
    sourceFollows: SourceFollows,
    awaitSavedProgress: suspend () -> Unit,
    onResume: (WatchPlayback) -> Boolean,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onWatch: (WatchRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var pendingHistory by remember { mutableStateOf<WatchHistoryEntry?>(null) }
    var openHistoryFailed by remember { mutableStateOf(false) }
    var picoPlayerOpen by rememberSaveable { mutableStateOf(false) }
    val readySubject = (presenter.details as? CatalogDetails.Ready)?.subject
    DisposableEffect(library) { onDispose { library.stopRequests() } }
    LaunchedEffect(source) {
        if (!PlaybackQaLog.enabled(context)) return@LaunchedEffect
        try {
            val storageReadyAt = source.localStorageReadyAtMs() ?: return@LaunchedEffect
            withFrameNanos { }
            withFrameNanos { }
            PlaybackQaLog.homeReady(SystemClock.elapsedRealtime() - storageReadyAt)
        } catch (_: Exception) {
            ensureActive()
        }
    }
    LaunchedEffect(library.section, library.showSourceFollows, source) {
        when (library.section) {
            CatalogSection.Discover -> {
                if (!library.discovery.loaded) library.discover(scope, source, refresh = true, cache = discoverCache)
                library.loadContinueWatching(scope, source, awaitSavedProgress)
            }
            CatalogSection.Search -> Unit
            CatalogSection.Schedule -> if (library.schedule !is LibraryResult.Ready) library.loadSchedule(scope, source)
            CatalogSection.Collection -> if (!library.showSourceFollows) library.loadCollections(scope, source)
        }
    }
    LaunchedEffect(readySubject?.id, source) {
        library.loadStatus(readySubject?.id, scope, source)
        if (readySubject != null && presenter.episodes == CatalogEpisodes.Idle) {
            presenter.loadEpisodes(readySubject.id, scope, source)
        }
    }
    LaunchedEffect(pendingHistory, source, library.section) {
        val entry = pendingHistory ?: return@LaunchedEffect
        if (library.section != CatalogSection.Discover) return@LaunchedEffect
        try {
            awaitSavedProgress()
            val playback = resolveHistoryPlayback(entry, source)
            ensureActive()
            openHistoryFailed = playback == null || !onResume(playback)
        } catch (_: Exception) {
            ensureActive()
            openHistoryFailed = true
        } finally {
            if (pendingHistory == entry) pendingHistory = null
        }
    }
    val focus = LocalFocusManager.current
    val canSearch = presenter.query.isNotBlank() && presenter.search != CatalogSearch.Loading
    val selected = presenter.details.selection()
    val showingSourceFollows = library.section == CatalogSection.Collection && library.showSourceFollows
    val openSourceSearch: (String?) -> Unit = { initialQuery ->
        focus.clearFocus()
        onWatch(WatchRequest(initialQuery = initialQuery))
    }
    val submit = {
        if (canSearch) {
            focus.clearFocus()
            presenter.submit(scope, source)
        }
    }
    val select: (CatalogSubject) -> Unit = { presenter.select(it, scope, source) }
    val retryEpisodes: (Long) -> Unit = { presenter.loadEpisodes(it, scope, source) }
    val details: @Composable (Modifier) -> Unit = { modifier ->
        CatalogDetail(
            details = presenter.details,
            episodes = presenter.episodes,
            library = library,
            retry = select,
            retryEpisodes = retryEpisodes,
            retryStatus = { library.loadStatus(it, scope, source) },
            onSetStatus = { subject, status -> library.setStatus(subject, status, scope, source) },
            onWatch = onWatch,
            onClose = presenter::clearDetails,
            modifier = modifier,
        )
    }
    val results: @Composable (Modifier) -> Unit = { modifier ->
        CatalogBrowseResults(
            search = presenter.search,
            library = library,
            selectedId = selected?.id,
            onChoose = select,
            onDiscover = { library.discover(scope, source, refresh = it, cache = discoverCache) },
            openingHistory = pendingHistory != null,
            openHistoryFailed = openHistoryFailed,
            onContinueWatching = { entry ->
                if (pendingHistory == null) {
                    openHistoryFailed = false
                    pendingHistory = entry
                }
            },
            onRetrySchedule = { library.loadSchedule(scope, source) },
            onRetryCollection = { library.loadCollections(scope, source) },
            modifier = modifier,
        )
    }

    val selectSection: (CatalogSection) -> Unit = { next ->
        if (next != library.section) {
            focus.clearFocus()
            pendingHistory = null
            openHistoryFailed = false
            presenter.clearDetails()
            library.section = next
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(20.dp)) {
        val showRail = maxWidth >= 900.dp
        val sourceSearchBesideField = maxWidth >= 480.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            if (showRail) {
                CatalogNavigationRail(
                    library.section,
                    selectSection,
                    onOpenHistory,
                    onOpenSettings,
                    onOpenPicoPlayer = { picoPlayerOpen = !picoPlayerOpen },
                )
            }
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (!showRail) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) { CatalogSectionTabs(library.section, selectSection) }
                        LibraryActionMenu(R.string.catalog_options) {
                            listOf(
                                R.string.watch_history to onOpenHistory,
                                R.string.settings_title to onOpenSettings,
                                R.string.pico_player_open to { picoPlayerOpen = !picoPlayerOpen },
                            )
                        }
                    }
                }
                if (picoPlayerOpen) PicoPlayerInputs()
                when (library.section) {
                    CatalogSection.Discover -> SourceSearchButton { openSourceSearch(null) }
                    CatalogSection.Search -> {
                        val sourceSearchButton: @Composable () -> Unit = {
                            SourceSearchButton { openSourceSearch(presenter.query.trim()) }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SearchField(
                                    value = presenter.query,
                                    onValueChange = presenter::editQuery,
                                    onSearch = { submit() },
                                    placeholder = { Text(stringResource(R.string.catalog_search_placeholder)) },
                                    modifier = Modifier.weight(1f),
                                )
                                Button(enabled = canSearch, onClick = submit) {
                                    Text(stringResource(R.string.catalog_search))
                                }
                                if (sourceSearchBesideField) sourceSearchButton()
                            }
                            if (!sourceSearchBesideField) sourceSearchButton()
                        }
                    }
                    CatalogSection.Schedule -> CatalogWeekdays(library.selectedDay) { day ->
                        if (day != library.selectedDay) {
                            presenter.clearDetails()
                            library.selectedDay = day
                        }
                    }
                    CatalogSection.Collection -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CatalogCollectionTabs(library.showSourceFollows) { showSourceFollows ->
                            if (showSourceFollows != library.showSourceFollows) {
                                presenter.clearDetails()
                                library.showSourceFollows = showSourceFollows
                            }
                        }
                        if (!library.showSourceFollows) {
                            CatalogCollectionFilters(library.collectionFilter) { library.collectionFilter = it }
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    if (showingSourceFollows) {
                        SourceFollowRows(
                            sourceFollows.entries,
                            onOpen = { onWatch(WatchRequest(follow = it)) },
                            onUnfollow = sourceFollows::remove,
                            onSearch = { openSourceSearch(null) },
                        )
                    } else if (selected == null) {
                        results(Modifier.fillMaxSize())
                    } else if (maxWidth >= 700.dp) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            results(Modifier.weight(1f))
                            VerticalDivider(modifier = Modifier.fillMaxHeight())
                            details(Modifier.weight(1.2f))
                        }
                    } else {
                        details(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceSearchButton(onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            PicoTheme.colorScheme.fillTertiary,
            PicoTheme.colorScheme.labelPrimary,
        ),
    ) {
        Text(stringResource(R.string.watch_search_sources))
    }
}

@Composable
private fun CatalogDetail(
    details: CatalogDetails,
    episodes: CatalogEpisodes,
    library: CatalogLibraryPresenter,
    retry: (CatalogSubject) -> Unit,
    retryEpisodes: (Long) -> Unit,
    retryStatus: (Long) -> Unit,
    onSetStatus: (CatalogSubject, Long) -> Unit,
    onWatch: (WatchRequest) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val subject = details.selection()
    key(subject?.id) {
        LazyColumn(
            modifier = modifier.fillMaxHeight().padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (subject != null) {
                item {
                    val title = localizedCatalogTitle(subject)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerIconButton(PicoIcons.Outlined.ArrowLeft, R.string.catalog_back_results, onClick = onClose)
                            Text(
                                title,
                                modifier = Modifier.weight(1f),
                                style = PicoTheme.typography.headlineSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CatalogCover(subject.coverUrl, Modifier.size(92.dp, 132.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (subject.title.isNotBlank() && subject.title != title) {
                                    Text(
                                        subject.title,
                                        style = PicoTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (details is CatalogDetails.Ready) {
                                    Button(
                                        onClick = { onWatch(WatchRequest(details.subject, null)) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = PicoTheme.colorScheme.interaction,
                                            contentColor = Color.White,
                                        ),
                                    ) { Text(stringResource(R.string.watch_find_sources)) }
                                    CatalogCollectionStatus(
                                        subject = details.subject,
                                        library = library,
                                        onRetry = { retryStatus(details.subject.id) },
                                        onChange = { onSetStatus(details.subject, it) },
                                    )
                                } else if (details is CatalogDetails.Failed) {
                                    Button(onClick = { retry(details.preview) }) {
                                        Text(stringResource(R.string.catalog_retry))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            when (details) {
                CatalogDetails.Idle -> item { Text(stringResource(R.string.catalog_select_title)) }
                is CatalogDetails.Loading -> item { CatalogLoading(stringResource(R.string.catalog_detail_loading)) }
                is CatalogDetails.Failed -> item {
                    if (details.preview.summary.isNotBlank()) {
                        Text(details.preview.summary.replace(surplusSynopsisLines, "\n\n"), style = PicoTheme.typography.bodyLargeMultiline)
                    }
                    Text(stringResource(R.string.catalog_detail_failed))
                }
                is CatalogDetails.Ready -> {
                    item {
                        Text(
                            details.subject.summary.replace(surplusSynopsisLines, "\n\n")
                                .ifBlank { stringResource(R.string.catalog_no_summary) },
                            style = PicoTheme.typography.bodyLargeMultiline,
                        )
                    }
                    item { Text(stringResource(R.string.catalog_episodes), style = PicoTheme.typography.titleMedium) }
                    when (episodes) {
                        CatalogEpisodes.Idle, CatalogEpisodes.Loading -> item {
                            CatalogLoading(stringResource(R.string.catalog_episodes_loading))
                        }
                        CatalogEpisodes.Failed -> item {
                            Text(stringResource(R.string.catalog_episodes_failed))
                            Button(onClick = { retryEpisodes(details.subject.id) }) {
                                Text(stringResource(R.string.catalog_retry))
                            }
                        }
                        is CatalogEpisodes.Ready -> {
                            if (episodes.entries.isEmpty()) item { Text(stringResource(R.string.catalog_no_episodes)) }
                            items(episodes.entries, key = CatalogEpisode::id) { episode ->
                                ListItem(
                                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                        onWatch(WatchRequest(details.subject, episode))
                                    },
                                    headlineContent = {
                                        Text(catalogEpisodeTitle(episode), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryActionMenu(
    @StringRes label: Int,
    enabled: Boolean = true,
    actions: () -> List<Pair<Int, () -> Unit>>,
) {
    var open by remember(enabled) { mutableStateOf(false) }
    val position = rememberMenuPositionProvider(
        horizontalPlacement = HorizontalPlacement.alignEnd(),
        verticalPlacement = VerticalPlacement.below(offset = 6.dp),
    )
    Box {
        PlayerIconButton(PicoIcons.Outlined.Ellipsis, label, enabled = enabled) { open = !open }
        if (open && enabled) {
            Menu(onDismissRequest = { open = false }, positionProvider = position) {
                for ((actionLabel, action) in actions()) {
                    MenuItem(title = { Text(stringResource(actionLabel)) }, onClick = {
                        open = false
                        action()
                    })
                }
            }
        }
    }
}

@Composable
internal fun catalogEpisodeTitle(episode: CatalogEpisode): String = when {
    episode.label.isBlank() -> episode.title
    episode.title.isBlank() || episode.title == episode.label -> episode.label
    else -> stringResource(R.string.catalog_episode_label, episode.label, episode.title)
}
