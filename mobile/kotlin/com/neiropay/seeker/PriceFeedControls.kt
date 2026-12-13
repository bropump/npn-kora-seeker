package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

internal enum class JupiterKeySheetMode { Manage, SelectJupiter }

@Composable
internal fun PriceFeedControls(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    onOpenKey: (JupiterKeySheetMode) -> Unit
) {
    val checking = state.diagPrice.status == DiagStatus.Running
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsOption("NPN", stringResource(R.string.ui_free_price_neiropay_app), state.feedProvider == PriceFeed.NPN, !checking) {
            callbacks.onSelectPriceFeed(PriceFeed.NPN)
        }
        SettingsOption("Jupiter", if (state.hasJupiterKey) stringResource(R.string.ui_api_key_saved) else stringResource(R.string.ui_requires_an_api_key),
            state.feedProvider == PriceFeed.JUPITER, !checking) {
            if (state.hasJupiterKey) callbacks.onSelectPriceFeed(PriceFeed.JUPITER)
            else onOpenKey(JupiterKeySheetMode.SelectJupiter)
        }
    }
    FeedFeedback(state.diagPrice)
    HorizontalDivider()
    FlowRow(modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        TextButton(onClick = { onOpenKey(JupiterKeySheetMode.Manage) }, enabled = !checking) {
            Text(if (state.hasJupiterKey) stringResource(R.string.ui_manage_jupiter_key) else stringResource(R.string.ui_add_jupiter_key))
        }
        OutlinedButton(onClick = callbacks::onCheckPrice, enabled = !checking) {
            Text(stringResource(R.string.ui_check_price))
        }
    }
}

@Composable
private fun FeedFeedback(result: DiagResult) {
    if (result.detail.isEmpty()) return
    Text(result.detail, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = if (result.status == DiagStatus.Fail) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JupiterKeySheet(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    mode: JupiterKeySheetMode,
    onDismiss: () -> Unit
) {
    var replacing by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val editing = !state.hasJupiterKey || replacing
    val selecting = mode == JupiterKeySheetMode.SelectJupiter
    val verifying = state.keyResult.status == DiagStatus.Running
    val context = androidx.compose.ui.platform.LocalContext.current
    val focus = LocalFocusManager.current
    DisposableEffect(Unit) {
        onDispose {
            state.feedKey = ""
            state.keyResult = DiagResult()
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    replacing -> stringResource(R.string.ui_replace_jupiter_key)
                    editing -> stringResource(R.string.ui_add_jupiter_key)
                    else -> stringResource(R.string.ui_jupiter_api_key)
                }
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onDismiss) {
                    Icon(painterResource(R.drawable.ms_close), contentDescription = stringResource(R.string.ui_close), modifier = Modifier.size(24.dp))
                }
            }
            if (editing) {
                val hasResult = state.keyResult.status != DiagStatus.Idle
                OutlinedTextField(
                    value = state.feedKey,
                    onValueChange = { state.feedKey = it; state.keyResult = DiagResult() },
                    readOnly = verifying,
                    shape = MaterialTheme.shapes.medium, label = { Text(stringResource(R.string.ui_api_key)) },
                    singleLine = true,
                    isError = state.keyResult.status == DiagStatus.Fail,
                    supportingText = {
                        if (hasResult) FeedFeedback(state.keyResult)
                        else Text(if (selecting) stringResource(R.string.ui_kora_checks_the_price_before_switching_to)
                            else stringResource(R.string.ui_stored_encrypted_on_this_device))
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth()
                )
                val canSubmit = state.feedKey.isNotBlank() && !verifying
                FlowRow(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { focus.clearFocus(); callbacks.onVerifyJupiterKey() }, enabled = canSubmit) {
                        Text(stringResource(R.string.ui_verify_key))
                    }
                    Button(onClick = {
                        focus.clearFocus()
                        callbacks.onSaveJupiterKey()
                        if (state.keyResult.status == DiagStatus.Pass) {
                            if (selecting) callbacks.onSelectPriceFeed(PriceFeed.JUPITER)
                            state.postSnackbar(context.getString(R.string.ui_jupiter_key_saved))
                            onDismiss()
                        }
                    }, enabled = canSubmit) {
                        Text(if (selecting) stringResource(R.string.ui_save_and_use_jupiter) else stringResource(R.string.ui_save_key))
                    }
                }
            } else {
                if (state.keyResult.status == DiagStatus.Idle) {
                    Text(stringResource(R.string.ui_saved_on_this_device), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else FeedFeedback(state.keyResult)
                FlowRow(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start)) {
                    FilledTonalButton(onClick = callbacks::onVerifyJupiterKey, enabled = !verifying) {
                        Text(stringResource(R.string.ui_verify_key))
                    }
                    OutlinedButton(onClick = { state.keyResult = DiagResult(); replacing = true }, enabled = !verifying) {
                        Text(stringResource(R.string.ui_replace_key))
                    }
                }
                HorizontalDivider()
                TextButton(onClick = { confirmDelete = true }, enabled = !verifying) {
                    Text(stringResource(R.string.ui_delete_key), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ui_delete_jupiter_key)) },
            text = { Text(if (state.feedProvider == PriceFeed.JUPITER)
                stringResource(R.string.ui_kora_will_switch_to_npn_and_delete)
                else stringResource(R.string.ui_this_removes_the_saved_key_from_this)) },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.ui_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    callbacks.onDeleteJupiterKey()
                    if (state.keyResult.status == DiagStatus.Pass) {
                        state.postSnackbar(context.getString(R.string.ui_jupiter_key_deleted))
                        onDismiss()
                    }
                }) { Text(stringResource(R.string.ui_delete_key), color = MaterialTheme.colorScheme.error) }
            })
    }
}
