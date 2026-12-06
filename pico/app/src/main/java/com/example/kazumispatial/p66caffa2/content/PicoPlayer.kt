package com.example.kazumispatial.p66caffa2.content

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField

private const val PICO_PLAYER_PACKAGE = "com.picoxr.videoplayer"
private const val MP4_TYPE = "video/mp4"

internal fun picoPlayerInputUrl(input: String): String? = parseWebUri(input)
    ?.takeUnless { it.path.endsWith(".m3u8", ignoreCase = true) || it.path.endsWith(".mpd", ignoreCase = true) }
    ?.asRequestUrl()

internal fun StreamRequest.picoPlayerUrl(): String? = url.takeIf {
    mimeType == null && parseWebUri(it)?.path?.endsWith(".mp4", ignoreCase = true) == true
}

internal fun picoPlayerIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW).apply {
    setPackage(PICO_PLAYER_PACKAGE)
    setDataAndType(uri, MP4_TYPE)
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (uri.scheme == "content") addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun Context.openPicoPlayer(uri: Uri): Boolean = try {
    startActivity(picoPlayerIntent(uri))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

@Composable
internal fun PicoPlayerInputs() {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var input by remember { mutableStateOf("") }
    var error by remember { mutableIntStateOf(0) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val picker = rememberDocumentPicker(remember { ActivityResultContracts.OpenDocument() }) { uri ->
        picking = false
        if (uri != null && (uri.scheme != "content" || !context.openPicoPlayer(uri))) {
            error = R.string.pico_player_unavailable
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(enabled = !picking, onClick = {
                error = 0
                focus.clearFocus()
                if (picker == null) {
                    error = R.string.pico_player_picker_unavailable
                } else {
                    try {
                        picking = true
                        picker.launch(arrayOf(MP4_TYPE))
                    } catch (_: ActivityNotFoundException) {
                        picking = false
                        error = R.string.pico_player_picker_unavailable
                    } catch (_: SecurityException) {
                        picking = false
                        error = R.string.pico_player_picker_unavailable
                    }
                }
            }) { Text(stringResource(R.string.pico_player_local_mp4)) }
            TextField(
                value = input,
                onValueChange = {
                    input = it
                    error = 0
                },
                placeholder = { Text(stringResource(R.string.pico_player_mp4_link)) },
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Button(enabled = !picking && input.isNotBlank(), onClick = {
                val url = picoPlayerInputUrl(input)
                if (url == null) {
                    error = R.string.pico_player_invalid_link
                } else {
                    focus.clearFocus()
                    if (context.openPicoPlayer(url.toUri())) {
                        input = ""
                        error = 0
                    } else {
                        error = R.string.pico_player_unavailable
                    }
                }
            }) { Text(stringResource(R.string.pico_player_open_link)) }
        }
        if (error != 0) Text(stringResource(error))
    }
}
