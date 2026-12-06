package com.example.kazumispatial.p66caffa2.content

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class WatchRuleSearchDiagnostic(
    val status: String,
    val searchableMatches: Long,
    val diagnosticCount: Long,
    val elapsedMs: Long,
)

internal class RuleEditorFailure(val code: String) : Exception()

@StringRes
private fun ruleEditorError(failure: Exception, @StringRes fallback: Int): Int =
    when ((failure as? RuleEditorFailure)?.code) {
        "invalid_rule_definition" -> R.string.rule_editor_invalid_definition
        "invalid_rule" -> R.string.rule_editor_invalid_rule
        "rule_name_changed" -> R.string.rule_editor_rename_error
        "rule_backup_too_large" -> R.string.settings_rule_file_too_large
        "invalid_search_query" -> R.string.rule_editor_invalid_query
        "rule_test_busy" -> R.string.rule_editor_busy_test
        else -> fallback
    }

@Composable
internal fun RuleEditorPage(
    rule: WatchRule,
    source: CatalogDataSource,
    onBack: () -> Unit,
    onSaved: (List<WatchRule>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var original by remember(source, rule.id) { mutableStateOf<String?>(null) }
    var draft by remember(source, rule.id) { mutableStateOf("") }
    var query by remember(source, rule.id) { mutableStateOf("") }
    var busy by remember(source, rule.id) { mutableStateOf(true) }
    var saving by remember(source, rule.id) { mutableStateOf(false) }
    var error by remember(source, rule.id) { mutableIntStateOf(0) }
    var diagnostic by remember(source, rule.id) { mutableStateOf<WatchRuleSearchDiagnostic?>(null) }

    suspend fun load() {
        busy = true
        error = 0
        try {
            val definition = source.ruleDefinition(rule.id)
            original = definition
            draft = definition
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = ruleEditorError(failure, R.string.rule_editor_load_failed)
        } finally {
            busy = false
        }
    }

    LaunchedEffect(source, rule.id) { load() }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsBackButton(enabled = !saving, onClick = onBack)
            Text(
                stringResource(R.string.rule_editor_title, rule.name),
                modifier = Modifier.weight(1f),
                style = PicoTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (original != null) {
                val jsonLabel = stringResource(R.string.rule_editor_json)
                Text(jsonLabel, style = PicoTheme.typography.titleMedium)
                Text(stringResource(R.string.rule_editor_keep_name), color = PicoTheme.colorScheme.labelSecondary)
                TextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        diagnostic = null
                        error = 0
                    },
                    enabled = !busy,
                    textStyle = PicoTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = jsonLabel },
                )
                Text(stringResource(R.string.rule_editor_search_hint), color = PicoTheme.colorScheme.labelSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val queryLabel = stringResource(R.string.rule_editor_query)
                    TextField(
                        value = query,
                        onValueChange = {
                            query = it
                            diagnostic = null
                            error = 0
                        },
                        enabled = !busy,
                        singleLine = true,
                        placeholder = { Text(queryLabel) },
                        modifier = Modifier.weight(1f).semantics { contentDescription = queryLabel },
                    )
                    Button(enabled = !busy && query.isNotBlank() && draft.isNotBlank(), onClick = {
                        focus.clearFocus()
                        busy = true
                        error = 0
                        diagnostic = null
                        scope.launch {
                            try {
                                diagnostic = source.testRuleSearch(rule.id, draft, query)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = ruleEditorError(failure, R.string.rule_editor_test_failed)
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text(stringResource(R.string.rule_editor_test)) }
                }
                diagnostic?.let { RuleSearchResult(it) }
            } else if (!busy) {
                Button(onClick = { scope.launch { load() } }) { Text(stringResource(R.string.catalog_retry)) }
            }
        }
        if (error != 0) {
            Text(stringResource(error), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (original != null || busy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (busy) CircularProgressIndicator()
                if (original != null) {
                    Button(
                        enabled = !busy && draft.isNotBlank() && draft != original,
                        colors = settingsPrimaryButtonColors(),
                        onClick = {
                            focus.clearFocus()
                            busy = true
                            saving = true
                            error = 0
                            scope.launch {
                                try {
                                    onSaved(source.updateRuleDefinition(rule.id, draft))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    error = ruleEditorError(failure, R.string.settings_save_failed)
                                } finally {
                                    busy = false
                                    saving = false
                                }
                            }
                        },
                    ) { Text(stringResource(R.string.rule_editor_save)) }
                }
            }
        }
    }
}

@Composable
private fun RuleSearchResult(result: WatchRuleSearchDiagnostic) {
    val label = when (result.status) {
        "success" -> R.string.rule_editor_test_success
        "no_results" -> R.string.rule_editor_no_matches
        "rule_request_timeout" -> R.string.rule_editor_test_timeout
        "rule_verification_required" -> R.string.rule_editor_test_verification
        else -> R.string.rule_editor_test_failed
    }
    Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(label))
        Text(stringResource(R.string.rule_editor_test_counts, result.searchableMatches, result.diagnosticCount, result.elapsedMs))
    }
}
