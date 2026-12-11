package com.neiropay.seeker

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal enum class RelayChoice(val label: String, val description: String) {
    Npn("NPN relay", "Use the network’s managed relay."),
    Cloudflare("Cloudflare relay", "Use your own Cloudflare Worker."),
    Custom("Custom relay", "Use your own relay URL or domain.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelaySettings(state: MainScreenState, callbacks: MainScreenCallbacks) {
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    var upgradeOrigin by rememberSaveable { mutableStateOf("") }
    if (upgradeOrigin.isNotEmpty() && upgradeOrigin == state.approvedRelay && state.relayChoice == RelayChoice.Cloudflare) {
        val host = android.net.Uri.parse(upgradeOrigin).host.orEmpty()
        AlertDialog(
            onDismissRequest = { upgradeOrigin = "" },
            title = { Text("Upgrade this Worker") },
            text = { Text("Open $host in your Cloudflare account. In Edit code, replace the Worker source with the copied update and tap Deploy. Keep the existing bindings.\n\nThen use the originally paired wallet in NPN Kora. Tap Verify relay, Use relay, and Start. Once connected, you can switch wallets.") },
            dismissButton = { TextButton(onClick = { upgradeOrigin = "" }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = { upgradeOrigin = ""; callbacks.onOpenWorkerUpgrade() }) { Text("Copy code and open Cloudflare") } }
        )
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remove personal relay?") },
        text = { Text("This phone will forget the Cloudflare relay. If it’s in use, your operator will switch to the NPN relay. The Worker stays in your Cloudflare account.") },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { confirmRemove = false; callbacks.onRemovePersonalRelay() }) { Text("Remove relay") } }
    )
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RelayChoice.entries.forEach { choice ->
            val selected = state.relayChoice == choice
            Surface(shape = MaterialTheme.shapes.medium, color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = { if (!selected) state.selectRelay(choice) })
                    .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selected, onClick = null)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(choice.label, style = MaterialTheme.typography.titleSmall)
                        Text(choice.description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
    when (state.relayChoice) {
        RelayChoice.Npn -> Unit
        RelayChoice.Cloudflare -> {
            if (state.approvedRelay.isEmpty()) {
                if (!state.hasPersonalSetup) Text("Quick setup creates a separate Cloudflare account for this Worker.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = callbacks::onOpenCloudflare, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.hasPersonalSetup) "Continue Cloudflare setup" else "Set up Cloudflare relay")
                }
            } else {
                Text(android.net.Uri.parse(state.approvedRelay).host.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
            if (state.unverifiedRelay.isNotEmpty())
                Text("Unverified address: " + android.net.Uri.parse(state.unverifiedRelay).host, style = MaterialTheme.typography.bodyMedium)
            if (state.approvedRelay.isNotEmpty() || state.unverifiedRelay.isNotEmpty() || state.hasPersonalSetup)
                OutlinedButton(onClick = { confirmRemove = true }) { Text("Remove personal relay") }
        }
        RelayChoice.Custom -> {
            OutlinedTextField(value = state.customRelayDraft, onValueChange = { state.editCustomRelay(it) },
                label = { Text("Relay URL") }, placeholder = { Text("https://relay.example.com") },
                singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                isError = state.relayCheckError)
        }
    }
    val hasAddress = when (state.relayChoice) {
        RelayChoice.Npn -> true
        RelayChoice.Cloudflare -> state.approvedRelay.isNotEmpty()
        RelayChoice.Custom -> state.customRelayDraft.isNotBlank()
    }
    FilledTonalButton(onClick = callbacks::onVerifyRelay, enabled = hasAddress && !state.checkingRelay,
        modifier = Modifier.fillMaxWidth()) {
        if (state.checkingRelay) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(if (state.checkingRelay) "Verifying relay…" else "Verify relay")
    }
    if (state.relayCheckMessage.isNotEmpty()) {
        Text(state.relayCheckMessage, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.relayCheckError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
    if (state.relayChoice == RelayChoice.Cloudflare && state.approvedRelay.isNotEmpty() &&
        state.legacyPersonalOrigin == state.approvedRelay) {
        OutlinedButton(onClick = { upgradeOrigin = state.approvedRelay }) { Text("Upgrade existing Worker") }
    }
    if (state.operatorRunningForProbe) {
        val host = android.net.Uri.parse(state.appliedRelayOrigin).host
        if (!host.isNullOrEmpty()) {
            Text(if (state.relayConnected) "Connected to $host" else "Waiting for a connection to $host",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val changed = state.appliedRelayChoice != state.relayChoice || state.appliedRelayOrigin != state.relayInput || state.reconnectCheckedRelay
    if (changed) {
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = callbacks::onCancelRelay) { Text("Cancel") }
            Button(onClick = callbacks::onConfirmRelay, enabled = state.relayInput.isNotEmpty() && !state.checkingRelay) {
                Text("Use relay")
            }
        }
    }

}
