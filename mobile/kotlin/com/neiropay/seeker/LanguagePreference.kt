package com.neiropay.seeker

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

// API 33+ owns the choice and recreates the UI. Never rewrite a wallet or RPC profile.
@Composable
internal fun LanguagePreference() {
    val context = LocalContext.current
    val manager = checkNotNull(context.getSystemService(LocaleManager::class.java))
    val current = manager.applicationLocales[0]?.let { locale ->
        when (locale.language) {
            "zh" -> if (locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))) "zh-Hant" else "zh-Hans"
            "pt" -> "pt-BR"
            else -> locale.language
        }
    }.orEmpty()
    val choices = mapOf(
        "" to stringResource(R.string.ui_follow_device),
        "en" to "English", "es" to "Español", "fr" to "Français",
        "zh-Hans" to "简体中文",
        "zh-Hant" to "繁體中文",
        "ja" to "日本語",
        "it" to "Italiano",
        "hi" to "हिन्दी",
        "pt-BR" to "Português (Brasil)",
        "de" to "Deutsch",
        "ko" to "한국어"
    )
    val label = stringResource(R.string.ui_language)
    var open by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        SettingsActionRow(label, choices.getValue(current.takeIf { it in choices }.orEmpty()),
            R.drawable.ms_language, onClick = { open = true })
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for ((tag, name) in choices) {
                    Row(
                        Modifier.fillMaxWidth().selectable(
                            selected = tag == current,
                            role = Role.RadioButton,
                            onClick = {
                                open = false
                                if (tag != current) manager.applicationLocales = LocaleList.forLanguageTags(tag)
                            }
                        ).heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = tag == current, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.ui_cancel)) } }
    )
}
