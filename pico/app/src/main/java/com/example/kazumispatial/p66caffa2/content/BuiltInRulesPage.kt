package com.example.kazumispatial.p66caffa2.content

import android.content.res.AssetManager
import java.net.URI
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ListItem
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

private const val BUILT_IN_RULE_ASSETS = "builtin_rules"
private const val RULE_IMPORT_CHAR_LIMIT = 128 * 1024

private data class BuiltInRule(val name: String, val version: String, val host: String, val json: String)

private suspend fun loadBuiltInRules(assets: AssetManager): List<BuiltInRule> =
    runInterruptible(Dispatchers.IO) {
        val files = assets.list(BUILT_IN_RULE_ASSETS).orEmpty().filter { it.endsWith(".json") }
        check(files.isNotEmpty())
        files.map { file ->
            val json = assets.open("$BUILT_IN_RULE_ASSETS/$file").use {
                readRuleDocumentText(it, RULE_IMPORT_CHAR_LIMIT)
            }
            val rule = JSONObject(json)
            BuiltInRule(rule.getString("name"), rule.getString("version"), URI(rule.getString("baseURL")).host, json)
        }.sortedBy { it.name.lowercase() }
    }

@Composable
internal fun BuiltInRulesPage(source: CatalogDataSource, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val scope = rememberCoroutineScope()
    var catalog by remember(assets) { mutableStateOf<List<BuiltInRule>>(emptyList()) }
    var installed by remember(source) { mutableStateOf<List<WatchRule>?>(null) }
    var loading by remember(source) { mutableStateOf(true) }
    var revision by remember(source) { mutableIntStateOf(0) }
    var importing by remember(source) { mutableStateOf(false) }
    var error by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source, assets, revision) {
        loading = true
        error = 0
        try {
            catalog = loadBuiltInRules(assets)
            installed = source.rules()
        } catch (_: Exception) {
            ensureActive()
            error = R.string.builtin_rules_load_failed
        } finally {
            loading = false
        }
    }

    val available = catalog.filter { rule -> installed.orEmpty().none { it.id.equals(rule.name, ignoreCase = true) } }
    fun importRules(selected: List<BuiltInRule>) {
        if (importing || selected.isEmpty()) return
        error = 0
        importing = true
        scope.launch {
            try {
                installed = source.importBuiltInRules(selected.associate { it.name to it.json })
            } catch (_: Exception) {
                ensureActive()
                error = R.string.builtin_rule_import_failed
            } finally {
                importing = false
            }
        }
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
            SettingsBackButton(enabled = !importing, onClick = onBack)
            Text(
                stringResource(R.string.builtin_rules_title),
                style = PicoTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (loading) CatalogLoading(stringResource(R.string.watch_loading_rules))
        if (importing) CatalogLoading(stringResource(R.string.settings_working))
        if (error != 0) {
            Text(stringResource(error), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (installed == null) {
                Button(onClick = { revision++ }) { Text(stringResource(R.string.catalog_retry)) }
            }
        }
        if (installed != null) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(catalog, key = BuiltInRule::name) { rule ->
                    val alreadyInstalled = installed.orEmpty().any { it.id.equals(rule.name, ignoreCase = true) }
                    ListItem(
                        modifier = Modifier.fillMaxWidth(),
                        headlineContent = { Text(rule.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(
                                stringResource(R.string.settings_rule_version, rule.version) + " · " + rule.host,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingContent = {
                            if (alreadyInstalled) {
                                Text(stringResource(R.string.builtin_rule_installed), color = PicoTheme.colorScheme.labelSecondary)
                            } else {
                                val label = stringResource(R.string.builtin_rule_import_name, rule.name)
                                Button(
                                    modifier = Modifier.semantics { contentDescription = label },
                                    enabled = !importing,
                                    onClick = { importRules(listOf(rule)) },
                                ) { Text(stringResource(R.string.watch_confirm_import)) }
                            }
                        },
                    )
                }
            }
            if (available.isNotEmpty()) {
                Button(
                    modifier = Modifier.align(Alignment.End),
                    colors = settingsPrimaryButtonColors(),
                    enabled = !importing,
                    onClick = { importRules(available) },
                ) { Text(stringResource(R.string.builtin_rules_import_all)) }
            }
        }
    }
}
