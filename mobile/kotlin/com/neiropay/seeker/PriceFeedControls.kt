package com.neiropay.seeker

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        FeedOption("NPN", "Free · price.neiropay.app", state.feedProvider == PriceFeed.NPN, !checking) {
            callbacks.onSelectPriceFeed(PriceFeed.NPN)
        }
        FeedOption("Jupiter", if (state.hasJupiterKey) "API key saved" else "Requires an API key",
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
            Text(if (state.hasJupiterKey) "Manage Jupiter key" else "Add Jupiter key")
        }
        OutlinedButton(onClick = callbacks::onCheckPrice, enabled = !checking) {
            Text("Check price")
        }
    }
}

@Composable
private fun FeedOption(title: String, detail: String, selected: Boolean, enabled: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 64.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        RadioButton(selected = selected, enabled = enabled, onClick = null)
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    replacing -> "Replace Jupiter key"
                    editing -> "Add Jupiter key"
                    else -> "Jupiter API key"
                }
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onDismiss) {
                    Icon(painterResource(R.drawable.ms_close), contentDescription = "Close", modifier = Modifier.size(24.dp))
                }
            }
            if (editing) {
                val hasResult = state.keyResult.status != DiagStatus.Idle
                OutlinedTextField(
                    value = state.feedKey,
                    onValueChange = { state.feedKey = it; state.keyResult = DiagResult() },
                    readOnly = verifying,
                    label = { Text("API key") },
                    singleLine = true,
                    isError = state.keyResult.status == DiagStatus.Fail,
                    supportingText = {
                        if (hasResult) FeedFeedback(state.keyResult)
                        else Text(if (selecting) "Kora checks the price before switching to Jupiter."
                            else "Stored encrypted on this device.")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth()
                )
                val canSubmit = state.feedKey.isNotBlank() && !verifying
                FlowRow(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { focus.clearFocus(); callbacks.onVerifyJupiterKey() }, enabled = canSubmit) {
                        Text("Verify key")
                    }
                    Button(onClick = {
                        focus.clearFocus()
                        callbacks.onSaveJupiterKey()
                        if (state.keyResult.status == DiagStatus.Pass) {
                            if (selecting) callbacks.onSelectPriceFeed(PriceFeed.JUPITER)
                            state.postSnackbar("Jupiter key saved")
                            onDismiss()
                        }
                    }, enabled = canSubmit) {
                        Text(if (selecting) "Save and use Jupiter" else "Save key")
                    }
                }
            } else {
                if (state.keyResult.status == DiagStatus.Idle) {
                    Text("Saved on this device", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else FeedFeedback(state.keyResult)
                FlowRow(modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start)) {
                    FilledTonalButton(onClick = callbacks::onVerifyJupiterKey, enabled = !verifying) {
                        Text("Verify key")
                    }
                    OutlinedButton(onClick = { state.keyResult = DiagResult(); replacing = true }, enabled = !verifying) {
                        Text("Replace key")
                    }
                }
                HorizontalDivider()
                TextButton(onClick = { confirmDelete = true }, enabled = !verifying) {
                    Text("Delete key", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text("Delete Jupiter key?") },
            text = { Text(if (state.feedProvider == PriceFeed.JUPITER)
                "Kora will switch to NPN and delete the key from this device."
                else "This removes the saved key from this device.") },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    callbacks.onDeleteJupiterKey()
                    if (state.keyResult.status == DiagStatus.Pass) {
                        state.postSnackbar("Jupiter key deleted")
                        onDismiss()
                    }
                }) { Text("Delete key", color = MaterialTheme.colorScheme.error) }
            })
    }
}
