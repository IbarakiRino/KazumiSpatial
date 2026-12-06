package com.example.kazumispatial.p66caffa2.content

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.CircularProgressIndicator
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun WebDavPage(sync: WebDavSync, awaitSavedProgress: suspend () -> Unit, onBack: () -> Unit) {
    val state = remember(sync) { WebDavPresenter(sync) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    LaunchedEffect(state) { state.load(scope) }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SettingsBackButton(onClick = onBack)
            Text(
                stringResource(R.string.settings_webdav),
                style = PicoTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.saved != null) {
                Text(stringResource(R.string.webdav_connection), style = PicoTheme.typography.titleMedium)
                WebDavField(
                    label = stringResource(R.string.webdav_endpoint),
                    value = state.draft.endpoint,
                    enabled = !state.busy,
                    keyboard = KeyboardType.Uri,
                    onChange = { state.edit(state.draft.copy(endpoint = it)) },
                )
                WebDavField(
                    label = stringResource(R.string.webdav_username),
                    value = state.draft.username,
                    enabled = !state.busy,
                    onChange = { state.edit(state.draft.copy(username = it)) },
                )
                val passwordLabel = stringResource(R.string.webdav_password)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    WebDavFieldLabel(passwordLabel)
                    val passwordStatus = when {
                        state.draft.password == "" -> R.string.webdav_password_pending_removal
                        state.hasSavedPassword -> R.string.webdav_password_saved
                        else -> null
                    }
                    TextField(
                        value = state.draft.password.orEmpty(),
                        onValueChange = { state.edit(state.draft.copy(password = it.ifEmpty { null })) },
                        placeholder = passwordStatus?.let { { Text(stringResource(it)) } },
                        enabled = !state.busy,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = passwordLabel },
                    )
                    if (state.hasSavedPassword && state.draft.password.isNullOrEmpty()) {
                        val removing = state.draft.password == ""
                        Button(
                            enabled = !state.busy,
                            modifier = Modifier.align(Alignment.End),
                            colors = ButtonDefaults.buttonColors(Color.Transparent, PicoTheme.colorScheme.labelPrimary),
                            onClick = { state.edit(state.draft.copy(password = if (removing) null else "")) },
                        ) {
                            Text(stringResource(if (removing) R.string.webdav_keep_password else R.string.webdav_remove_password))
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(enabled = state.hasEndpoint && !state.busy, onClick = {
                        focus.clearFocus()
                        state.test(scope)
                    }) { Text(stringResource(R.string.webdav_test)) }
                    Button(
                        enabled = state.canSave && !state.busy,
                        colors = settingsPrimaryButtonColors(),
                        onClick = {
                            focus.clearFocus()
                            state.save(scope)
                        },
                    ) { Text(stringResource(R.string.webdav_save)) }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(stringResource(R.string.webdav_history), style = PicoTheme.typography.titleMedium)
                    Text(stringResource(R.string.webdav_description), color = PicoTheme.colorScheme.labelSecondary)
                    Button(
                        modifier = Modifier.align(Alignment.End),
                        enabled = state.hasEndpoint && !state.dirty && !state.busy,
                        onClick = {
                            focus.clearFocus()
                            state.syncHistory(scope, awaitSavedProgress)
                        },
                    ) { Text(stringResource(R.string.webdav_sync_history)) }
                }
            } else if (!state.busy) {
                Button(onClick = { state.load(scope) }) { Text(stringResource(R.string.catalog_retry)) }
            }
        }
        if (state.busy || state.message != 0) {
            Row(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.busy) CircularProgressIndicator()
                Text(stringResource(if (state.busy) R.string.webdav_working else state.message))
            }
        }
    }
}

@Composable
private fun WebDavField(
    label: String,
    value: String,
    enabled: Boolean,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WebDavFieldLabel(label)
        TextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
    }
}

@Composable
private fun WebDavFieldLabel(label: String) {
    Text(label, modifier = Modifier.clearAndSetSemantics {}, style = PicoTheme.typography.bodyMedium)
}

private class WebDavPresenter(private val sync: WebDavSync) {
    var saved by mutableStateOf<WebDavSettings?>(null)
        private set
    var draft by mutableStateOf(WebDavSettings())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableIntStateOf(0)
        private set

    val hasEndpoint: Boolean get() = draft.endpoint.isNotBlank()
    private val usesSavedAccount: Boolean get() = saved?.let {
        draft.endpoint.trim() == it.endpoint && draft.username.trim() == it.username
    } == true
    val dirty: Boolean get() = !usesSavedAccount || draft.password != null
    val hasSavedPassword: Boolean get() = usesSavedAccount && saved?.hasSavedPassword == true
    private val clearingAccount: Boolean get() = !hasEndpoint && draft.username.isBlank() && draft.password.isNullOrEmpty()
    val canSave: Boolean get() = dirty && (hasEndpoint || clearingAccount)

    fun edit(settings: WebDavSettings) {
        draft = settings
        message = 0
    }

    fun load(scope: CoroutineScope) = run(scope, R.string.webdav_load_failed) {
        showSaved(sync.settings())
    }

    fun save(scope: CoroutineScope) = run(
        scope,
        R.string.webdav_save_failed,
        if (clearingAccount) R.string.webdav_server_cleared else R.string.webdav_saved,
    ) { showSaved(sync.save(draft)) }

    fun test(scope: CoroutineScope) = run(scope, R.string.webdav_test_failed, R.string.webdav_test_passed) {
        sync.test(draft)
    }

    fun syncHistory(scope: CoroutineScope, awaitSavedProgress: suspend () -> Unit) =
        run(scope, R.string.webdav_sync_failed, R.string.webdav_history_synced) {
            awaitSavedProgress()
            sync.syncHistory()
        }

    private fun showSaved(settings: WebDavSettings) {
        saved = settings
        draft = settings
    }

    private fun run(scope: CoroutineScope, fallback: Int, success: Int = 0, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = 0
        scope.launch {
            try {
                action()
                message = success
            } catch (exception: Exception) {
                coroutineContext.ensureActive()
                message = when ((exception as? WebDavFailure)?.reason) {
                    WebDavFailureReason.InvalidSettings -> R.string.webdav_invalid_endpoint
                    WebDavFailureReason.NotConfigured -> R.string.webdav_not_configured
                    WebDavFailureReason.AuthenticationFailed -> R.string.webdav_auth_failed
                    WebDavFailureReason.Timeout -> R.string.webdav_timeout
                    WebDavFailureReason.ConnectionFailed -> R.string.webdav_connection_failed
                    WebDavFailureReason.SyncFailed -> R.string.webdav_sync_failed
                    WebDavFailureReason.HistoryFormatUnsupported -> R.string.webdav_history_format_unsupported
                    WebDavFailureReason.HistoryConflict -> R.string.webdav_history_conflict
                    WebDavFailureReason.HistoryVersionUnavailable -> R.string.webdav_history_version_unavailable
                    WebDavFailureReason.Unavailable, null -> fallback
                }
            } finally {
                busy = false
            }
        }
    }
}
