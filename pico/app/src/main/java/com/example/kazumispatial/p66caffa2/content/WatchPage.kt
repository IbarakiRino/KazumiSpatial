package com.example.kazumispatial.p66caffa2.content

import android.content.Context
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SearchField
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft

private const val SOURCE_SEARCH_PREFERENCES = "source_search"
private const val SEARCH_RULE_IDS = "selected_rule_ids"

@Composable
internal fun WatchPage(
    request: WatchRequest,
    source: CatalogDataSource,
    awaitSavedProgress: suspend () -> Unit,
    sourceFollows: SourceFollows,
    onBack: () -> Unit,
    onManageRules: () -> Unit,
    onOpenBuiltInRules: () -> Unit,
    onPlay: (WatchPlayback) -> Boolean,
) {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences(SOURCE_SEARCH_PREFERENCES, Context.MODE_PRIVATE) }
    val presenter = remember(request, preferences) {
        WatchPresenter(request, preferences.getStringSet(SEARCH_RULE_IDS, null)?.toSet())
    }
    val scope = rememberCoroutineScope()
    val sourceListState = rememberLazyListState()
    val focus = LocalFocusManager.current
    var importing by remember(presenter) { mutableStateOf(false) }
    var ruleInput by remember(presenter) { mutableStateOf("") }
    var forceKeepPosition by remember(presenter) { mutableStateOf(false) }
    var editingRules by remember(presenter) { mutableStateOf(false) }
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
                when {
                    editingRules -> editingRules = false
                    presenter.step == WatchStep.Matches -> onBack()
                    request.follow != null && presenter.groups.isEmpty() -> onBack()
                    else -> presenter.back()
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when {
                        editingRules -> stringResource(R.string.watch_select_search_rules)
                        request.subject != null -> localizedCatalogTitle(request.subject)
                        else -> stringResource(R.string.watch_search_sources)
                    },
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
                request.sourceSwitch?.takeUnless { editingRules }?.let {
                    val seconds = it.positionMs.coerceAtLeast(0) / 1_000
                    Text(
                        stringResource(R.string.watch_switch_context, it.previous.episode.title, seconds / 60, seconds % 60),
                        style = PicoTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (presenter.step == WatchStep.Matches && !editingRules) {
                LibraryActionMenu(R.string.watch_source_options, enabled = !presenter.busy) {
                    listOf(
                        R.string.builtin_rules_title to onOpenBuiltInRules,
                        R.string.settings_rule_management to onManageRules,
                        R.string.watch_import_rule to { importing = true },
                    )
                }
            }
        }
        if (editingRules) {
            WatchSearchRulePicker(presenter.enabledRules, presenter.selectedRuleIds, Modifier.weight(1f)) { ids ->
                preferences.edit {
                    if (ids == null) remove(SEARCH_RULE_IDS) else putStringSet(SEARCH_RULE_IDS, ids)
                }
                expandedSources = arrayListOf()
                presenter.selectSearchRules(ids, scope, source)
                editingRules = false
            }
            return@Column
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
                val enabledRuleCount = presenter.enabledRules.size
                val selectedRuleCount = presenter.searchRules.size
                val canSearch = !presenter.busy && presenter.query.isNotBlank() && selectedRuleCount > 0
                val submit = {
                    if (canSearch) {
                        focus.clearFocus()
                        expandedSources = arrayListOf()
                        presenter.search(scope, source)
                    }
                }
                if (presenter.independentSearch && enabledRuleCount > 0) {
                    Button(
                        enabled = !presenter.busy,
                        colors = ButtonDefaults.buttonColors(PicoTheme.colorScheme.fillTertiary, PicoTheme.colorScheme.labelPrimary),
                        onClick = {
                            focus.clearFocus()
                            editingRules = true
                        },
                    ) {
                        Text(stringResource(R.string.watch_search_rule_selection, selectedRuleCount, enabledRuleCount))
                    }
                }
                if (enabledRuleCount > 0) {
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
                            placeholder = {
                                val label = if (presenter.independentSearch) R.string.watch_source_search_placeholder
                                    else R.string.catalog_search_placeholder
                                Text(stringResource(label))
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (presenter.searching) {
                            Button(onClick = presenter::cancelSearch) { Text(stringResource(R.string.watch_stop_search)) }
                        } else {
                            Button(enabled = canSearch, onClick = submit) {
                                Text(stringResource(R.string.catalog_search))
                            }
                        }
                    }
                    if (selectedRuleCount == 0) Text(stringResource(R.string.watch_select_rule_hint))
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
                if (presenter.rules != null && enabledRuleCount == 0 && !importing) {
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
                val rule = presenter.rule
                val match = presenter.match
                if (presenter.independentSearch && rule != null && match != null) {
                    val follow = SourceFollow(rule.id, rule.name, match)
                    val label = if (sourceFollows.contains(follow)) R.string.watch_unfollow_source else R.string.watch_follow_source
                    Button(onClick = { sourceFollows.toggle(follow) }) { Text(stringResource(label)) }
                }
                val switchPosition = request.sourceSwitch?.positionMs ?: 0L
                if (switchPosition > 0L) {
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

@Composable
private fun WatchSearchRulePicker(
    rules: List<WatchRule>,
    selected: Set<String>?,
    modifier: Modifier,
    onApply: (Set<String>?) -> Unit,
) {
    val enabled = remember(rules) { rules.mapTo(mutableSetOf(), WatchRule::id) }
    var draft by remember { mutableStateOf(selected) }
    val checked = draft ?: enabled

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { draft = null }) { Text(stringResource(R.string.settings_rule_select_all)) }
            Button(onClick = { draft = emptySet() }) { Text(stringResource(R.string.settings_rule_clear_selection)) }
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(rules, key = WatchRule::id) { rule ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(rule.name, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Switch(
                        checked = rule.id in checked,
                        onCheckedChange = { isChecked -> draft = if (isChecked) checked + rule.id else checked - rule.id },
                        modifier = Modifier.semantics { contentDescription = rule.name },
                    )
                }
            }
        }
        Button(onClick = { onApply(draft) }) { Text(stringResource(R.string.watch_apply_search_rules)) }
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
            WatchRow(match.title, enabled = canChoose) { onChoose(rule, match) }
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
