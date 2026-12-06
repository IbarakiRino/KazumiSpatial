package com.example.kazumispatial.p66caffa2.content

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.example.kazumispatial.p66caffa2.video.isAnime4kAvailable
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.IconButton
import com.pico.spatial.ui.design.IconButtonDefaults
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Switch
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.icons.PicoIcons
import com.pico.spatial.ui.design.icons.outlined.ArrowLeft
import com.pico.spatial.ui.design.icons.outlined.ArrowRight
import com.pico.spatial.ui.design.icons.outlined.Cloud
import com.pico.spatial.ui.design.icons.outlined.Ellipsis
import com.pico.spatial.ui.design.icons.outlined.Info
import com.pico.spatial.ui.design.icons.outlined.PlayerPlay
import com.pico.spatial.ui.design.menu.Menu
import com.pico.spatial.ui.design.menu.MenuItem
import com.pico.spatial.ui.design.menu.rememberMenuPositionProvider
import com.pico.spatial.ui.design.windows.popup.HorizontalPlacement
import com.pico.spatial.ui.design.windows.popup.VerticalPlacement
import com.pico.spatial.ui.foundation.hover.SpatialHoverEffectGroup
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class SettingsSection(@StringRes val label: Int) {
    General(R.string.settings_general),
    Rules(R.string.settings_rules_tab),
    Tools(R.string.settings_tools),
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SettingsPage(
    source: CatalogDataSource,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onOpenSamples: () -> Unit,
    onOpenBuiltInRules: () -> Unit,
    onOpenWebDav: (() -> Unit)?,
    initialSection: SettingsSection = SettingsSection.General,
) {
    val state = remember(source) { SettingsPresenter(source) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val context = LocalContext.current.applicationContext
    var section by rememberSaveable(initialSection) { mutableStateOf(initialSection) }
    var importing by remember(source) { mutableStateOf(false) }
    var ruleInput by remember(source) { mutableStateOf("") }
    var pendingRemoval by remember(source) { mutableStateOf<WatchRule?>(null) }
    var editingRule by remember(source) { mutableStateOf<WatchRule?>(null) }
    var bulkSelection by remember(source) { mutableStateOf<Set<String>?>(null) }
    var pickingRuleFile by rememberSaveable { mutableStateOf(false) }
    var preparedRules by remember(source) { mutableStateOf<String?>(null) }

    val importDocument = rememberDocumentPicker(remember { ActivityResultContracts.OpenDocument() }) { uri ->
        pickingRuleFile = false
        if (uri != null) state.importRuleFile(context, uri, scope)
    }
    val exportDocument = rememberDocumentPicker(remember { ActivityResultContracts.CreateDocument("application/json") }) { uri ->
        val snapshot = preparedRules
        preparedRules = null
        pickingRuleFile = false
        if (uri != null) state.exportRuleFile(context, uri, snapshot, scope)
    }

    LaunchedEffect(state) { state.load(scope) }

    val edited = editingRule
    if (edited != null) {
        RuleEditorPage(
            rule = edited,
            source = source,
            onBack = { editingRule = null },
            onSaved = {
                state.acceptEditedRules(it)
                editingRule = null
            },
        )
        return
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsBackButton(onClick = onBack)
            Text(
                text = stringResource(R.string.settings_title),
                style = PicoTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SegmentControl {
            for (entry in SettingsSection.entries) {
                SegmentItem(
                    title = { Text(stringResource(entry.label)) },
                    selected = section == entry,
                    onClick = {
                        if (section != entry) {
                            focus.clearFocus()
                            pendingRemoval = null
                            section = entry
                        }
                    },
                )
            }
        }
        if (state.busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text(stringResource(R.string.settings_working))
            }
        }
        if (state.message != 0) {
            Text(stringResource(state.message), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }

        key(section) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (section) {
                    SettingsSection.General -> {
                        item { AppLanguageControl() }
                        val loaded = state.preferences
                        if (loaded == null && !state.busy) {
                            item {
                                Button(onClick = { state.load(scope) }) { Text(stringResource(R.string.catalog_retry)) }
                            }
                        }
                        if (loaded != null) {
                            item {
                                SettingsSwitch(
                                    title = R.string.settings_private_mode,
                                    supporting = R.string.settings_private_mode_detail,
                                    checked = loaded.privateMode,
                                    enabled = !state.busy,
                                ) { state.setPreference(PlayerPreference.PrivateMode, it, scope) }
                            }
                            item {
                                SettingsSwitch(
                                    title = R.string.settings_resume_playback,
                                    checked = loaded.resumePlayback,
                                    enabled = !state.busy,
                                ) { state.setPreference(PlayerPreference.ResumePlayback, it, scope) }
                            }
                            item {
                                SettingsSwitch(
                                    title = R.string.settings_auto_next,
                                    checked = loaded.autoPlayNext,
                                    enabled = !state.busy,
                                ) { state.setPreference(PlayerPreference.AutoPlayNext, it, scope) }
                            }
                        }
                        if (isAnime4kAvailable(context)) {
                            item { Anime4kSettings(context) }
                        }
                        item(key = "danmaku-settings") { DanmakuSettingsSection() }
                    }
                    SettingsSection.Rules -> {
                        item {
                            val selected = bulkSelection
                            val canChoose = !state.busy && !pickingRuleFile
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (selected == null) {
                                    Button(enabled = canChoose, onClick = onOpenBuiltInRules, colors = settingsPrimaryButtonColors()) {
                                        Text(stringResource(R.string.builtin_rules_title))
                                    }
                                    Button(enabled = canChoose, onClick = {
                                        focus.clearFocus()
                                        pendingRemoval = null
                                        pickingRuleFile = state.openRulePicker(
                                            importDocument, arrayOf("application/json", "text/plain", "application/octet-stream"),
                                        )
                                    }) { Text(stringResource(R.string.settings_import_rule_file)) }
                                    SettingsOverflow(
                                        label = stringResource(R.string.settings_rule_menu),
                                        enabled = canChoose,
                                        above = false,
                                    ) { dismiss ->
                                        MenuItem(
                                            title = {
                                                Text(stringResource(if (importing) R.string.watch_cancel_import else R.string.settings_paste_rule))
                                            },
                                            onClick = {
                                                dismiss()
                                                if (importing) focus.clearFocus()
                                                importing = !importing
                                                pendingRemoval = null
                                            },
                                        )
                                        if (state.rules?.isNotEmpty() == true) {
                                            MenuItem(title = { Text(stringResource(R.string.settings_export_rule_file)) }, onClick = {
                                                dismiss()
                                                focus.clearFocus()
                                                pendingRemoval = null
                                                state.prepareRuleExport(scope) { snapshot ->
                                                    preparedRules = snapshot
                                                    pickingRuleFile = state.openRulePicker(exportDocument, "kazumi-rules.json")
                                                    if (!pickingRuleFile) preparedRules = null
                                                }
                                            })
                                            MenuItem(title = { Text(stringResource(R.string.settings_bulk_rules)) }, onClick = {
                                                dismiss()
                                                focus.clearFocus()
                                                pendingRemoval = null
                                                importing = false
                                                bulkSelection = emptySet()
                                            })
                                        }
                                        if (state.rules == null) {
                                            MenuItem(title = { Text(stringResource(R.string.catalog_retry)) }, onClick = {
                                                dismiss()
                                                state.load(scope)
                                            })
                                        }
                                    }
                                } else {
                                    val ids = state.rules.orEmpty().mapTo(linkedSetOf(), WatchRule::id)
                                    val allSelected = selected.containsAll(ids)
                                    Button(enabled = canChoose, onClick = { bulkSelection = null }) {
                                        Text(stringResource(R.string.settings_cancel))
                                    }
                                    Button(enabled = canChoose, onClick = {
                                        bulkSelection = if (allSelected) emptySet() else ids
                                    }) {
                                        Text(stringResource(if (allSelected) R.string.settings_rule_clear_selection else R.string.settings_rule_select_all))
                                    }
                                    Button(enabled = canChoose && selected.isNotEmpty(), onClick = {
                                        state.enableRules(selected.toList(), true, scope) { bulkSelection = null }
                                    }) { Text(stringResource(R.string.settings_rule_enable_selected)) }
                                    Button(enabled = canChoose && selected.isNotEmpty(), onClick = {
                                        state.enableRules(selected.toList(), false, scope) { bulkSelection = null }
                                    }) { Text(stringResource(R.string.settings_rule_disable_selected)) }
                                }
                            }
                        }
                        if (importing) {
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextField(
                                        value = ruleInput,
                                        onValueChange = { ruleInput = it },
                                        enabled = !state.busy,
                                        placeholder = { Text(stringResource(R.string.watch_rule_input)) },
                                        minLines = 2,
                                        maxLines = 4,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Button(
                                        enabled = ruleInput.isNotBlank() && !state.busy,
                                        modifier = Modifier.align(Alignment.End),
                                        colors = settingsPrimaryButtonColors(),
                                        onClick = {
                                            focus.clearFocus()
                                            state.importRule(ruleInput, scope) {
                                                ruleInput = ""
                                                importing = false
                                            }
                                        },
                                    ) { Text(stringResource(R.string.watch_confirm_import)) }
                                }
                            }
                        }
                        if (state.rules?.isEmpty() == true && !importing) {
                            item { Text(stringResource(R.string.watch_no_rules)) }
                        }
                        items(state.rules.orEmpty(), key = WatchRule::id) { rule ->
                            val version = rule.version?.let { stringResource(R.string.settings_rule_version, it) }
                            val details = listOfNotNull(version, rule.sourceOrigin).joinToString(" · ")
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ListItem(
                                    modifier = Modifier.fillMaxWidth(),
                                    headlineContent = { Text(rule.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = if (details.isEmpty()) null else {
                                        { Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    },
                                    trailingContent = {
                                        val selected = bulkSelection
                                        val canEdit = !state.busy && !pickingRuleFile
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                            if (selected != null) {
                                                val label = stringResource(R.string.settings_rule_select, rule.name)
                                                Switch(
                                                    checked = rule.id in selected,
                                                    onCheckedChange = { checked ->
                                                        bulkSelection = if (checked) selected + rule.id else selected - rule.id
                                                    },
                                                    modifier = Modifier.semantics { contentDescription = label },
                                                    enabled = !state.busy,
                                                )
                                            } else {
                                                val label = stringResource(R.string.settings_rule_enabled, rule.name)
                                                Switch(
                                                    checked = rule.enabled,
                                                    onCheckedChange = { state.enableRule(rule, it, scope) },
                                                    modifier = Modifier.semantics { contentDescription = label },
                                                    enabled = canEdit && pendingRemoval == null,
                                                )
                                                SettingsOverflow(
                                                    label = stringResource(R.string.settings_rule_row_menu, rule.name),
                                                    enabled = canEdit && pendingRemoval?.id != rule.id,
                                                ) { dismiss ->
                                                    MenuItem(title = { Text(stringResource(R.string.settings_rule_edit)) }, onClick = {
                                                        dismiss()
                                                        importing = false
                                                        pendingRemoval = null
                                                        editingRule = rule
                                                    })
                                                    MenuItem(title = { Text(stringResource(R.string.settings_remove_rule)) }, onClick = {
                                                        dismiss()
                                                        pendingRemoval = rule
                                                        importing = false
                                                    })
                                                }
                                            }
                                        }
                                    },
                                )
                                if (pendingRemoval?.id == rule.id) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(stringResource(R.string.settings_confirm_remove, rule.name))
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !state.busy, onClick = { pendingRemoval = null }) {
                                                Text(stringResource(R.string.settings_cancel))
                                            }
                                            Button(
                                                enabled = !state.busy,
                                                onClick = { state.removeRule(rule, scope) { pendingRemoval = null } },
                                            ) { Text(stringResource(R.string.settings_remove_rule)) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    SettingsSection.Tools -> {
                        if (onOpenWebDav != null) {
                            item { SettingsDestination(R.string.settings_webdav, PicoIcons.Outlined.Cloud, onOpenWebDav) }
                        }
                        item { SettingsDestination(R.string.catalog_playback_samples, PicoIcons.Outlined.PlayerPlay, onOpenSamples) }
                        item { SettingsDestination(R.string.settings_diagnostics, PicoIcons.Outlined.Info, onOpenDiagnostics) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsBackButton(enabled: Boolean = true, onClick: () -> Unit) {
    PlayerIconButton(PicoIcons.Outlined.ArrowLeft, R.string.watch_back, enabled = enabled, hitSize = 48.dp, onClick = onClick)
}

@Composable
internal fun settingsPrimaryButtonColors() = ButtonDefaults.buttonColors(PicoTheme.colorScheme.interaction, Color.White)

@Composable
private fun SettingsDestination(@StringRes title: Int, icon: ImageVector, onClick: () -> Unit) {
    val hover = remember { SpatialHoverEffectGroup.obtain() }
    ListItem(
        modifier = Modifier.fillMaxWidth().spatialHoverTrigger(hover).clickable(role = Role.Button, onClick = onClick),
        headlineContent = { Text(stringResource(title)) },
        leadingContent = { SpatialActionIcon(icon, raised = true, hoverGroup = hover) },
        trailingContent = { SpatialActionIcon(PicoIcons.Outlined.ArrowRight) },
    )
}

@Composable
private fun SettingsOverflow(
    label: String,
    enabled: Boolean,
    above: Boolean = true,
    actions: @Composable (dismiss: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val position = rememberMenuPositionProvider(
        horizontalPlacement = HorizontalPlacement.alignEnd(),
        verticalPlacement = if (above) VerticalPlacement.above(offset = 6.dp) else VerticalPlacement.below(offset = 6.dp),
    )
    Box {
        IconButton(
            onClick = { expanded = !expanded },
            enabled = enabled,
            size = IconButtonDefaults.iconButtonSize(48.dp),
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Transparent, contentColor = PicoTheme.colorScheme.labelPrimary),
        ) {
            SpatialActionIcon(PicoIcons.Outlined.Ellipsis, contentDescription = label, size = 24.dp)
        }
        if (expanded && enabled) {
            Menu(onDismissRequest = { expanded = false }, positionProvider = position) {
                Column(modifier = Modifier.width(268.dp).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    actions { expanded = false }
                }
            }
        }
    }
}

@Composable
internal fun <I> rememberDocumentPicker(
    contract: ActivityResultContract<I, Uri?>,
    onResult: (Uri?) -> Unit,
): ActivityResultLauncher<I>? {
    val context = LocalContext.current
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ActivityResultRegistryOwner>()
            .firstOrNull()
    }
    val key = rememberSaveable { UUID.randomUUID().toString() }
    val callback by rememberUpdatedState(onResult)
    var launcher by remember(owner, key) { mutableStateOf<ActivityResultLauncher<I>?>(null) }
    DisposableEffect(owner, key, contract) {
        val registered = owner?.activityResultRegistry?.register(key, contract) { callback(it) }
        launcher = registered
        onDispose { registered?.unregister() }
    }
    return launcher
}

@Composable
private fun SettingsSwitch(
    @StringRes title: Int,
    checked: Boolean,
    enabled: Boolean,
    @StringRes supporting: Int? = null,
    onChange: (Boolean) -> Unit,
) {
    val label = stringResource(title)
    ListItem(
        modifier = Modifier.fillMaxWidth(),
        headlineContent = { Text(label) },
        supportingContent = supporting?.let { { Text(stringResource(it)) } },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = label },
            )
        },
    )
}

private class SettingsPresenter(private val source: CatalogDataSource) {
    var preferences by mutableStateOf<PlayerPreferences?>(null)
        private set
    var rules by mutableStateOf<List<WatchRule>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
        private set
    private var operation: Job? = null

    fun load(scope: CoroutineScope) {
        run(scope, R.string.settings_load_failed) {
            preferences = source.playerPreferences()
            rules = source.rules()
        }
    }

    fun setPreference(preference: PlayerPreference, enabled: Boolean, scope: CoroutineScope) {
        run(scope, R.string.settings_save_failed) {
            preferences = source.setPlayerPreference(preference, enabled)
        }
    }

    fun importRule(input: String, scope: CoroutineScope, onImported: () -> Unit) {
        run(scope, R.string.watch_import_failed) {
            rules = source.importRules(input)
            onImported()
        }
    }

    fun <I> openRulePicker(launcher: ActivityResultLauncher<I>?, input: I): Boolean {
        message = 0
        return try {
            launcher?.also { it.launch(input) } != null
        } catch (_: ActivityNotFoundException) {
            false
        }.also { opened ->
            if (!opened) message = R.string.settings_rule_picker_unavailable
        }
    }

    fun importRuleFile(context: Context, uri: Uri, scope: CoroutineScope) {
        run(scope, R.string.settings_import_rule_file_failed, R.string.settings_import_rule_file_done, wait = true) {
            rules = source.importRuleBackup(readRuleDocument(context, uri))
        }
    }

    fun prepareRuleExport(scope: CoroutineScope, launchPicker: (String) -> Unit) {
        run(scope, R.string.settings_export_rule_file_failed) {
            launchPicker(source.exportRules())
        }
    }

    fun exportRuleFile(context: Context, uri: Uri, snapshot: String?, scope: CoroutineScope) {
        run(scope, R.string.settings_export_rule_file_failed, R.string.settings_export_rule_file_done, wait = true) {
            writeRuleDocument(context, uri, snapshot ?: source.exportRules())
        }
    }

    fun enableRule(rule: WatchRule, enabled: Boolean, scope: CoroutineScope) {
        run(scope, R.string.settings_save_failed) {
            rules = source.setRuleEnabled(rule.id, enabled)
        }
    }

    fun enableRules(ids: List<String>, enabled: Boolean, scope: CoroutineScope, onSaved: () -> Unit) {
        run(scope, R.string.settings_save_failed, R.string.settings_rule_bulk_done) {
            rules = source.setRulesEnabled(ids, enabled)
            onSaved()
        }
    }

    fun acceptEditedRules(updated: List<WatchRule>) {
        rules = updated
        message = R.string.rule_editor_saved
    }

    fun removeRule(rule: WatchRule, scope: CoroutineScope, onRemoved: () -> Unit) {
        run(scope, R.string.settings_remove_failed) {
            rules = source.removeRule(rule.id)
            onRemoved()
        }
    }

    private fun run(
        scope: CoroutineScope,
        @StringRes failureMessage: Int,
        @StringRes successMessage: Int = 0,
        wait: Boolean = false,
        action: suspend () -> Unit,
    ) {
        if (busy) {
            if (wait) {
                val outstanding = operation
                scope.launch {
                    outstanding?.join()
                    run(scope, failureMessage, successMessage, action = action)
                }
            }
            return
        }
        busy = true
        message = 0
        operation = scope.launch {
            try {
                action()
                if (successMessage != 0) message = successMessage
            } catch (_: RuleDocumentTooLarge) {
                ensureActive()
                message = R.string.settings_rule_file_too_large
            } catch (_: Exception) {
                ensureActive()
                message = failureMessage
            } finally {
                busy = false
            }
        }
    }
}
