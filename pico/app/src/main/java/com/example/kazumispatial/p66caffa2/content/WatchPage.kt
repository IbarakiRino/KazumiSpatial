package com.example.kazumispatial.p66caffa2.content

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft

@Composable
internal fun WatchPage(
    request: WatchRequest,
    source: CatalogDataSource,
    awaitSavedProgress: suspend () -> Unit,
    onBack: () -> Unit,
    onManageRules: () -> Unit,
    onOpenBuiltInRules: () -> Unit,
    onPlay: (WatchPlayback) -> Boolean,
) {
    val presenter = remember(request) { WatchPresenter(request) }
    val scope = rememberCoroutineScope()
    val sourceListState = rememberLazyListState()
    val focus = LocalFocusManager.current
    var importing by remember(presenter) { mutableStateOf(false) }
    var ruleInput by remember(presenter) { mutableStateOf("") }
    var forceKeepPosition by remember(presenter) { mutableStateOf(false) }
    var expandedSources by rememberSaveable(request) { mutableStateOf(arrayListOf<String>()) }

    LaunchedEffect(presenter, source) { presenter.loadRules(scope, source) }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 30.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerIconButton(PicoIcons.Outlined.ArrowLeft, R.string.watch_back) {
                focus.clearFocus()
                if (presenter.step == WatchStep.Matches) onBack() else presenter.back()
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    localizedCatalogTitle(request.subject),
                    style = PicoTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                request.episode?.let {
                    Text(
                        stringResource(R.string.watch_requested_episode, catalogEpisodeTitle(it)),
                        style = PicoTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                request.sourceSwitch?.let {
                    val seconds = it.positionMs.coerceAtLeast(0) / 1_000
                    Text(
                        stringResource(R.string.watch_switch_context, it.previous.episode.title, seconds / 60, seconds % 60),
                        style = PicoTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (presenter.step == WatchStep.Matches) {
                LibraryActionMenu(R.string.watch_source_options, enabled = !presenter.busy) {
                    listOf(
                        R.string.builtin_rules_title to onOpenBuiltInRules,
                        R.string.settings_rule_management to onManageRules,
                        R.string.watch_import_rule to { importing = true },
                    )
                }
            }
        }
        if (presenter.busy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator()
                Text(stringResource(
                    when (presenter.step) {
                        WatchStep.Matches -> R.string.watch_loading_rules
                        WatchStep.Episodes -> if (presenter.episodes == null) {
                            R.string.watch_loading_episodes
                        } else {
                            R.string.watch_resolving
                        }
                    },
                ), modifier = Modifier.weight(1f))
                Button(onClick = presenter::cancelRequest) { Text(stringResource(R.string.settings_cancel)) }
            }
        }
        if (presenter.error != 0) Text(stringResource(presenter.error))

        when (presenter.step) {
            WatchStep.Matches -> {
                val hasEnabledRules = presenter.rules?.any(WatchRule::enabled) == true
                val submit = {
                    if (!presenter.busy && presenter.query.isNotBlank() && hasEnabledRules) {
                        focus.clearFocus()
                        expandedSources = arrayListOf()
                        presenter.search(scope, source)
                    }
                }
                if (hasEnabledRules) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SearchField(
                            value = presenter.query,
                            enabled = !presenter.busy,
                            onValueChange = { presenter.query = it },
                            onSearch = { submit() },
                            placeholder = { Text(stringResource(R.string.catalog_search_placeholder)) },
                            modifier = Modifier.weight(1f),
                        )
                        if (presenter.searching) {
                            Button(onClick = presenter::cancelSearch) { Text(stringResource(R.string.watch_stop_search)) }
                        } else {
                            Button(enabled = presenter.query.isNotBlank() && !presenter.busy, onClick = submit) {
                                Text(stringResource(R.string.catalog_search))
                            }
                        }
                    }
                }
                if (presenter.rules == null && !presenter.busy && !importing) {
                    Button(onClick = { presenter.loadRules(scope, source) }) { Text(stringResource(R.string.catalog_retry)) }
                }
                if (importing) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TextField(
                            value = ruleInput,
                            onValueChange = { ruleInput = it },
                            enabled = !presenter.busy,
                            placeholder = { Text(stringResource(R.string.watch_rule_input)) },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            Button(enabled = !presenter.busy, onClick = {
                                focus.clearFocus()
                                importing = false
                            }) { Text(stringResource(R.string.settings_cancel)) }
                            Button(
                                enabled = ruleInput.isNotBlank() && !presenter.busy,
                                onClick = {
                                    focus.clearFocus()
                                    presenter.importRules(ruleInput, scope, source) {
                                        ruleInput = ""
                                        importing = false
                                    }
                                },
                            ) { Text(stringResource(R.string.watch_confirm_import)) }
                        }
                    }
                }
                if (presenter.rules != null && !hasEnabledRules && !importing) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.watch_no_rules))
                        Button(enabled = !presenter.busy, onClick = onOpenBuiltInRules) {
                            Text(stringResource(R.string.builtin_rules_title))
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    state = sourceListState,
                ) {
                    sourceGroups(
                        groups = presenter.groups,
                        expanded = expandedSources,
                        canRetry = !presenter.searching && !presenter.busy,
                        canChoose = !presenter.busy,
                        onToggle = { id ->
                            expandedSources = ArrayList(
                                if (id in expandedSources) expandedSources - id else expandedSources + id,
                            )
                        },
                        onRetry = { presenter.retryRule(it, scope, source) },
                        onChoose = { rule, match ->
                            focus.clearFocus()
                            presenter.chooseMatch(rule, match, scope, source)
                        },
                    )
                }
            }

            WatchStep.Episodes -> {
                Text(presenter.match?.title.orEmpty(), style = PicoTheme.typography.titleMedium)
                if (request.sourceSwitch?.positionMs?.let { it > 0L } == true) {
                    val label = stringResource(R.string.watch_force_keep_position)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(label, modifier = Modifier.weight(1f))
                        Switch(
                            checked = forceKeepPosition,
                            onCheckedChange = { forceKeepPosition = it },
                            modifier = Modifier.semantics { contentDescription = label },
                            enabled = !presenter.busy,
                        )
                    }
                }
                if (presenter.episodes?.isEmpty() == true) Text(stringResource(R.string.watch_no_episodes))
                if (presenter.episodes == null && !presenter.busy && presenter.match != null) {
                    Button(onClick = { val selectedRule = presenter.rule
                        val selectedMatch = presenter.match
                        if (selectedRule != null && selectedMatch != null) {
                            presenter.chooseMatch(selectedRule, selectedMatch, scope, source)
                        } }) {
                        Text(stringResource(R.string.catalog_retry))
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(presenter.episodes.orEmpty()) { episode ->
                        WatchRow(episode.title, episode.road, enabled = !presenter.busy) {
                            presenter.play(episode, scope, source, awaitSavedProgress, forceKeepPosition, onPlay)
                        }
                    }
                }
            }
        }
    }
}

private const val SOURCE_MATCH_PREVIEW_COUNT = 3

private fun LazyListScope.sourceGroups(
    groups: List<WatchSourceGroup>,
    expanded: Collection<String>,
    canRetry: Boolean,
    canChoose: Boolean,
    onToggle: (String) -> Unit,
    onRetry: (WatchRule) -> Unit,
    onChoose: (WatchRule, WatchMatch) -> Unit,
) {
    val ordered = groups.sortedBy { group ->
        when {
            group.matches.isNotEmpty() -> 0
            group.status == WatchSearchStatus.Pending -> 1
            else -> 2
        }
    }
    for (group in ordered) {
        val rule = group.rule
        item(key = "source-${rule.id}") {
            SourceGroupHeader(group, canRetry, onRetry)
        }
        val showAll = rule.id in expanded
        val displayed = if (showAll) group.matches else group.matches.take(SOURCE_MATCH_PREVIEW_COUNT)
        items(displayed, key = { "match-${rule.id}-${it.source}" }) { match ->
            WatchRow(match.title, rule.name, enabled = canChoose) { onChoose(rule, match) }
        }
        if (group.matches.size > SOURCE_MATCH_PREVIEW_COUNT) {
            item(key = "expand-${rule.id}") {
                Button(onClick = { onToggle(rule.id) }) {
                    Text(stringResource(if (showAll) R.string.watch_fewer_matches else R.string.watch_more_matches))
                }
            }
        }
    }
}

@Composable
private fun SourceGroupHeader(group: WatchSourceGroup, canRetry: Boolean, onRetry: (WatchRule) -> Unit) {
    val status = when (group.status) {
        WatchSearchStatus.Pending -> R.string.watch_searching_rule
        WatchSearchStatus.Complete -> if (group.matches.isEmpty()) R.string.watch_no_matches else 0
        WatchSearchStatus.Failed -> R.string.watch_rule_search_failed
        WatchSearchStatus.TimedOut -> R.string.watch_search_timeout_short
        WatchSearchStatus.Cancelled -> R.string.watch_search_cancelled
        WatchSearchStatus.VerificationRequired -> R.string.watch_source_verification_required
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(group.rule.name, style = PicoTheme.typography.titleMedium)
            if (status != 0) Text(stringResource(status), style = PicoTheme.typography.bodySmall)
        }
        if (canRetry && status != 0 && group.status != WatchSearchStatus.Pending) {
            Button(onClick = { onRetry(group.rule) }) { Text(stringResource(R.string.catalog_retry)) }
        }
    }
}

@Composable
private fun WatchRow(
    title: String,
    subtitle: String? = null,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = subtitle?.takeIf(String::isNotBlank)?.let { { Text(it) } },
    )
}
