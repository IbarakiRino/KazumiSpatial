package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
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
import com.pico.spatial.ui.design.icons.outlined.Book
import com.pico.spatial.ui.design.icons.outlined.Clock
import com.pico.spatial.ui.design.icons.outlined.Hmd
import com.pico.spatial.ui.design.icons.outlined.Home
import com.pico.spatial.ui.design.icons.outlined.Parameter
import com.pico.spatial.ui.design.icons.outlined.RectangleList
import com.pico.spatial.ui.design.icons.outlined.Search
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.TemporalAdjusters

@StringRes
private fun CatalogSection.label(): Int = when (this) {
    CatalogSection.Discover -> R.string.catalog_discover
    CatalogSection.Search -> R.string.catalog_search
    CatalogSection.Schedule -> R.string.catalog_weekly
    CatalogSection.Collection -> R.string.catalog_collection
}

@Composable
internal fun CatalogSectionTabs(selected: CatalogSection, onSelect: (CatalogSection) -> Unit) {
    SegmentChoices(CatalogSection.entries, selected, { it.label() }, onSelect)
}

@Composable
internal fun CatalogNavigationRail(
    selected: CatalogSection,
    onSelect: (CatalogSection) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPicoPlayer: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = Modifier.width(140.dp).fillMaxHeight()
            .clip(RoundedCornerShape(18.dp)).background(PicoTheme.colorScheme.fillTertiary)
            .verticalScroll(rememberScrollState()).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.catalog_brand),
            style = PicoTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
        for (section in CatalogSection.entries) {
            val isSelected = selected == section
            val icon = when (section) {
                CatalogSection.Discover -> PicoIcons.Outlined.Home
                CatalogSection.Search -> PicoIcons.Outlined.Search
                CatalogSection.Schedule -> PicoIcons.Outlined.RectangleList
                CatalogSection.Collection -> PicoIcons.Outlined.Book
            }
            RailEntry(
                label = section.label(),
                icon = icon,
                selected = isSelected,
                modifier = Modifier.fillMaxWidth().clip(shape)
                    .then(if (isSelected) Modifier.background(PicoTheme.colorScheme.fillSecondary) else Modifier)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) }),
            )
        }
        Spacer(Modifier.weight(1f))
        val actions = listOf(
            Triple(R.string.watch_history, PicoIcons.Outlined.Clock, onOpenHistory),
            Triple(R.string.pico_player_open, PicoIcons.Outlined.Hmd, onOpenPicoPlayer),
            Triple(R.string.settings_title, PicoIcons.Outlined.Parameter, onOpenSettings),
        )
        for ((label, icon, action) in actions) {
            RailEntry(
                label = label,
                icon = icon,
                modifier = Modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClick = action),
            )
        }
    }
}

@Composable
private fun RailEntry(
    @StringRes label: Int,
    icon: ImageVector,
    modifier: Modifier,
    selected: Boolean = false,
) {
    val hover = remember { SpatialHoverEffectGroup.obtain() }
    Row(
        modifier = modifier.spatialHoverTrigger(hover).heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SpatialActionIcon(icon, size = 17.dp, raised = selected, hoverGroup = hover)
        Text(stringResource(label), style = if (selected) PicoTheme.typography.titleMedium else PicoTheme.typography.bodyMedium)
    }
}

@Composable
internal fun CatalogWeekdays(selected: Long, onSelect: (Long) -> Unit) {
    val labels = listOf(
        R.string.catalog_monday, R.string.catalog_tuesday, R.string.catalog_wednesday,
        R.string.catalog_thursday, R.string.catalog_friday, R.string.catalog_saturday,
        R.string.catalog_sunday,
    )
    val zone = ZoneId.systemDefault()
    val monday = LocalDate.now(zone).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val selectedDate = monday.plusDays(selected - 1)
    val locale = LocalConfiguration.current.locales[0]
    val formatted = selectedDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.catalog_schedule_date_zone, formatted, zone.id))
        SegmentChoices(1L..7L, selected, { labels[it.toInt() - 1] }, onSelect)
    }
}

@Composable
internal fun CatalogCollectionTabs(showSourceFollows: Boolean, onSelect: (Boolean) -> Unit) {
    SegmentChoices(
        listOf(false, true),
        showSourceFollows,
        { if (it) R.string.catalog_source_follows else R.string.catalog_bangumi_follows },
        onSelect,
    )
}

@Composable
internal fun CatalogCollectionFilters(selected: Long?, onSelect: (Long?) -> Unit) {
    SegmentChoices(
        listOf(null, 1L, 2L, 3L, 4L, 5L),
        selected,
        { if (it == null) R.string.catalog_collection_all else collectionLabel(it) },
        onSelect,
    )
}

@Composable
private fun <T> SegmentChoices(
    values: Iterable<T>,
    selected: T,
    label: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (value in values) {
            val isSelected = value == selected
            Text(
                stringResource(label(value)),
                modifier = Modifier.clip(shape)
                    .background(if (isSelected) PicoTheme.colorScheme.fillSecondary else PicoTheme.colorScheme.fillTertiary)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(value) })
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                style = PicoTheme.typography.bodyMedium,
            )
        }
    }
}

@StringRes
private fun collectionLabel(status: Long): Int = when (status) {
    1L -> R.string.catalog_collection_watching
    2L -> R.string.catalog_collection_planned
    3L -> R.string.catalog_collection_on_hold
    4L -> R.string.catalog_collection_watched
    5L -> R.string.catalog_collection_dropped
    else -> R.string.catalog_collection_none
}

@Composable
internal fun CatalogCollectionStatus(
    subject: CatalogSubject,
    library: CatalogLibraryPresenter,
    onRetry: () -> Unit,
    onChange: (Long) -> Unit,
) {
    var choosing by remember(subject.id) { mutableStateOf(false) }
    when (val result = library.status) {
        LibraryResult.Idle, LibraryResult.Loading -> CatalogLoading(stringResource(R.string.catalog_collection_loading))
        LibraryResult.Failed -> CatalogRetry(R.string.catalog_collection_status_failed, onRetry)
        is LibraryResult.Ready -> {
            val position = rememberMenuPositionProvider(
                horizontalPlacement = HorizontalPlacement.alignStart(),
                verticalPlacement = VerticalPlacement.below(offset = 6.dp),
            )
            Box {
                Button(
                    enabled = !library.savingStatus,
                    colors = ButtonDefaults.buttonColors(PicoTheme.colorScheme.fillTertiary, PicoTheme.colorScheme.labelPrimary),
                    onClick = { choosing = !choosing },
                ) {
                    Text(stringResource(R.string.catalog_collection_status, stringResource(collectionLabel(result.data))))
                }
                if (choosing && !library.savingStatus) {
                    Menu(onDismissRequest = { choosing = false }, positionProvider = position) {
                        for (next in 0L..5L) {
                            MenuItem(
                                title = { Text(stringResource(collectionLabel(next))) },
                                subtitle = if (next == result.data) ({ Text(stringResource(R.string.subtitle_selected)) }) else null,
                                onClick = {
                                    choosing = false
                                    if (next != result.data) onChange(next)
                                },
                            )
                        }
                    }
                }
            }
            if (library.statusSaveFailed) Text(stringResource(R.string.catalog_collection_save_failed))
        }
    }
}

@Composable
internal fun CatalogBrowseResults(
    search: CatalogSearch,
    library: CatalogLibraryPresenter,
    selectedId: Long?,
    onChoose: (CatalogSubject) -> Unit,
    onDiscover: (Boolean) -> Unit,
    openingHistory: Boolean,
    openHistoryFailed: Boolean,
    onContinueWatching: (WatchHistoryEntry) -> Unit,
    onRetrySchedule: () -> Unit,
    onRetryCollection: () -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (library.section) {
            CatalogSection.Search -> when (search) {
                CatalogSearch.Idle -> CatalogStateMessage(R.string.catalog_search_hint)
                CatalogSearch.Loading -> CatalogLoading(stringResource(R.string.catalog_search_loading))
                CatalogSearch.Failed -> CatalogStateMessage(R.string.catalog_search_failed)
                is CatalogSearch.Results -> if (search.subjects.isEmpty()) {
                    CatalogStateMessage(R.string.catalog_no_results)
                } else {
                    SubjectRows(search.subjects, selectedId, onChoose)
                }
            }
            CatalogSection.Discover -> {
                val discovery = library.discovery
                if (discovery.loading && discovery.entries.isEmpty()) {
                    CatalogLoading(stringResource(R.string.catalog_discover_loading))
                } else if (discovery.entries.isEmpty() && discovery.loaded && !discovery.failed) {
                    CatalogRetry(R.string.catalog_discover_empty) { onDiscover(true) }
                }
                if (discovery.fromCache) Text(stringResource(R.string.catalog_discover_cached))
                if (discovery.failed) CatalogRetry(R.string.catalog_discover_failed) { onDiscover(discovery.retryRefresh) }
                if (discovery.entries.isNotEmpty() || library.continueWatching.isNotEmpty()) {
                    DiscoverPosters(
                        discovery.entries,
                        selectedId,
                        onChoose,
                        header = {
                            ContinueWatchingRows(library.continueWatching, openingHistory, openHistoryFailed, onContinueWatching)
                        },
                        footer = {
                            if (discovery.hasMore && !discovery.failed) {
                                Button(enabled = !discovery.loading, onClick = { onDiscover(false) }) {
                                    Text(stringResource(if (discovery.loading) R.string.catalog_discover_loading else R.string.catalog_load_more))
                                }
                            }
                        },
                    )
                }
            }
            CatalogSection.Schedule -> when (val schedule = library.schedule) {
                LibraryResult.Idle, LibraryResult.Loading -> CatalogLoading(stringResource(R.string.catalog_schedule_loading))
                LibraryResult.Failed -> CatalogRetry(R.string.catalog_schedule_failed, onRetrySchedule)
                is LibraryResult.Ready -> {
                    val subjects = schedule.data.firstOrNull { it.weekday == library.selectedDay }?.subjects.orEmpty()
                    if (subjects.isEmpty()) CatalogStateMessage(R.string.catalog_schedule_empty)
                    else SubjectRows(subjects, selectedId, onChoose)
                }
            }
            CatalogSection.Collection -> when (val collection = library.collection) {
                LibraryResult.Idle, LibraryResult.Loading -> CatalogLoading(stringResource(R.string.catalog_collection_loading))
                LibraryResult.Failed -> CatalogRetry(R.string.catalog_collection_failed, onRetryCollection)
                is LibraryResult.Ready -> {
                    val entries = collection.data.filter { library.collectionFilter == null || it.status == library.collectionFilter }
                    if (entries.isEmpty()) {
                        CatalogStateMessage(R.string.catalog_collection_empty)
                    } else {
                        SubjectRows(
                            entries.map(CatalogCollectionEntry::subject),
                            selectedId,
                            onChoose,
                            statuses = entries.associate { it.subject.id to it.status },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SourceFollowRows(
    entries: List<SourceFollow>,
    onOpen: (SourceFollow) -> Unit,
    onUnfollow: (SourceFollow) -> Unit,
    onSearch: () -> Unit,
) {
    if (entries.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CatalogStateMessage(R.string.catalog_source_follows_empty)
            Button(onClick = onSearch) { Text(stringResource(R.string.watch_search_sources)) }
        }
        return
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(entries, key = SourceFollow::key) { entry ->
            ListItem(
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { onOpen(entry) }),
                headlineContent = { Text(entry.match.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = { Text(entry.ruleName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingContent = {
                    Button(
                        onClick = { onUnfollow(entry) },
                        colors = ButtonDefaults.buttonColors(
                            PicoTheme.colorScheme.fillTertiary,
                            PicoTheme.colorScheme.labelPrimary,
                        ),
                    ) {
                        Text(stringResource(R.string.watch_unfollow_source))
                    }
                },
            )
        }
    }
}

@Composable
private fun DiscoverPosters(
    subjects: List<CatalogSubject>,
    selectedId: Long?,
    onChoose: (CatalogSubject) -> Unit,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth >= 740.dp -> 5
            maxWidth >= 565.dp -> 4
            maxWidth >= 420.dp -> 3
            else -> 2
        }
        val rows = remember(subjects, columns) { subjects.distinctBy(CatalogSubject::id).chunked(columns) }
        val shape = RoundedCornerShape(12.dp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { header() }
            if (rows.isNotEmpty()) item {
                Text(stringResource(R.string.catalog_popular), style = PicoTheme.typography.titleMedium)
            }
            items(rows, key = { it.first().id }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (entry in row) {
                        val selected = selectedId == entry.id
                        Column(
                            modifier = Modifier.weight(1f).clip(shape)
                                .background(PicoTheme.colorScheme.fillTertiary)
                                .then(if (selected) Modifier.border(2.dp, PicoTheme.colorScheme.fillSecondary, shape) else Modifier)
                                .selectable(selected = selected, role = Role.Button, onClick = { onChoose(entry) })
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CatalogCover(entry.coverUrl, Modifier.fillMaxWidth().aspectRatio(0.70f))
                            Text(
                                localizedCatalogTitle(entry),
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                style = PicoTheme.typography.titleMedium,
                                minLines = 2,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            item { footer() }
        }
    }
}

@Composable
private fun SubjectRows(
    subjects: List<CatalogSubject>,
    selectedId: Long?,
    onChoose: (CatalogSubject) -> Unit,
    statuses: Map<Long, Long> = emptyMap(),
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items(subjects.distinctBy(CatalogSubject::id), key = CatalogSubject::id) { entry ->
            val title = localizedCatalogTitle(entry)
            val originalTitle = entry.title.takeIf { it.isNotBlank() && it != title }
            val status = statuses[entry.id]?.let { stringResource(collectionLabel(it)) }
            val subtitle = listOfNotNull(originalTitle, status).joinToString(" · ")
            ListItem(
                modifier = Modifier.fillMaxWidth().selectable(
                    selected = selectedId == entry.id,
                    role = Role.Button,
                    onClick = { onChoose(entry) },
                ),
                leadingContent = {
                    CatalogCover(entry.coverUrl, Modifier.size(46.dp, 66.dp))
                },
                headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                supportingContent = if (subtitle.isBlank()) null else {
                    { Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
            )
        }
    }
}

@Composable
private fun ContinueWatchingRows(
    entries: List<WatchHistoryEntry>,
    opening: Boolean,
    failed: Boolean,
    onContinue: (WatchHistoryEntry) -> Unit,
) {
    if (entries.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.catalog_continue_watching), style = PicoTheme.typography.titleMedium)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(entries) { entry ->
                Row(
                    Modifier.width(245.dp).clip(RoundedCornerShape(12.dp))
                        .background(PicoTheme.colorScheme.fillTertiary)
                        .clickable(enabled = !opening, role = Role.Button, onClick = { onContinue(entry) })
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CatalogCover(entry.subject.coverUrl, Modifier.size(46.dp, 66.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(localizedCatalogTitle(entry.subject), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            entry.selection.episode.title,
                            style = PicoTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(formatPlaybackTime(entry.positionMs), style = PicoTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (opening) Text(stringResource(R.string.history_opening))
        if (failed) Text(stringResource(R.string.history_resume_failed))
    }
}

@Composable
private fun CatalogStateMessage(@StringRes message: Int) {
    Text(
        stringResource(message),
        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth()
            .background(PicoTheme.colorScheme.fillTertiary, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        color = PicoTheme.colorScheme.labelSecondary,
        style = PicoTheme.typography.bodyMedium,
    )
}

@Composable
private fun CatalogRetry(@StringRes message: Int, onRetry: () -> Unit) {
    Text(stringResource(message))
    Button(onClick = onRetry) { Text(stringResource(R.string.catalog_retry)) }
}

@Composable
internal fun CatalogLoading(label: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator()
        Text(label)
    }
}
