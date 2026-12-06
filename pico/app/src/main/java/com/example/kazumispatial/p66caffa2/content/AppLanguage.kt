package com.example.kazumispatial.p66caffa2.content

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.kazumispatial.p66caffa2.R
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.SegmentControl
import com.pico.spatial.ui.design.SegmentItem
import com.pico.spatial.ui.design.Text

private val languageOptions = listOf(
    "zh-CN" to "简体中文",
    "en" to "English",
    "ja" to "日本語",
)

@Composable
internal fun AppLanguageControl() {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(LocaleManager::class.java) } ?: return
    val configuration = LocalConfiguration.current
    var selected by remember(manager, configuration) {
        mutableStateOf(manager.applicationLocales.toLanguageTags())
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.app_language), style = PicoTheme.typography.titleMedium)
        SegmentControl {
            val options = listOf("" to stringResource(R.string.app_language_system)) + languageOptions
            for ((tag, label) in options) {
                SegmentItem(
                    title = { Text(label) },
                    selected = if (tag.isEmpty()) selected.isEmpty()
                        else selected.substringBefore(',').substringBefore('-') == tag.substringBefore('-'),
                    onClick = {
                        if (selected != tag) {
                            manager.applicationLocales = LocaleList.forLanguageTags(tag)
                            selected = tag
                        }
                    },
                )
            }
        }
    }
}

internal fun CatalogSubject.titleForLanguage(language: String): String =
    if (language == "zh") displayTitle else title.ifBlank { localizedTitle }

@Composable
internal fun localizedCatalogTitle(subject: CatalogSubject): String =
    subject.titleForLanguage(LocalConfiguration.current.locales[0].language)
