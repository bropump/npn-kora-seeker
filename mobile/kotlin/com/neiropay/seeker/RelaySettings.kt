package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal enum class RelayChoice(val label: Int, val description: Int) {
    Npn(R.string.ui_npn_relay, R.string.ui_use_the_network_s_managed_relay),
    Cloudflare(R.string.ui_cloudflare_relay, R.string.ui_use_your_own_cloudflare_worker),
    Custom(R.string.ui_custom_relay, R.string.ui_use_your_own_relay_url_or_domain)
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
            title = { Text(stringResource(R.string.ui_upgrade_this_worker)) },
            text = { Text(stringResource(R.string.ui_open_in_your_cloudflare_account_in_edit, host)) },
            dismissButton = { TextButton(onClick = { upgradeOrigin = "" }) { Text(stringResource(R.string.ui_cancel)) } },
            confirmButton = { TextButton(onClick = { upgradeOrigin = ""; callbacks.onOpenWorkerUpgrade() }) { Text(stringResource(R.string.ui_copy_code_and_open_cloudflare)) } }
        )
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(stringResource(R.string.ui_remove_personal_relay)) },
        text = { Text(stringResource(R.string.ui_this_phone_will_forget_the_cloudflare_relay)) },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.ui_cancel)) } },
        confirmButton = { TextButton(onClick = { confirmRemove = false; callbacks.onRemovePersonalRelay() }) { Text(stringResource(R.string.ui_remove_relay), color = MaterialTheme.colorScheme.error) } }
    )
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RelayChoice.entries.forEach { choice ->
            val selected = state.relayChoice == choice
            SettingsOption(stringResource(choice.label), stringResource(choice.description), selected, !state.checkingRelay) {
                if (!selected) state.selectRelay(choice)
            }
        }
    }
    when (state.relayChoice) {
        RelayChoice.Npn -> Unit
        RelayChoice.Cloudflare -> {
            if (state.approvedRelay.isEmpty()) {
                if (!state.hasPersonalSetup) Text(stringResource(R.string.ui_quick_setup_creates_a_separate_cloudflare_account),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = callbacks::onOpenCloudflare, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.hasPersonalSetup) stringResource(R.string.ui_continue_cloudflare_setup) else stringResource(R.string.ui_set_up_cloudflare_relay))
                }
            } else {
                Text(android.net.Uri.parse(state.approvedRelay).host.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            }
            if (state.unverifiedRelay.isNotEmpty())
                Text(stringResource(R.string.ui_unverified_address) + android.net.Uri.parse(state.unverifiedRelay).host, style = MaterialTheme.typography.bodyMedium)
            if (state.approvedRelay.isNotEmpty() || state.unverifiedRelay.isNotEmpty() || state.hasPersonalSetup)
                OutlinedButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.ui_remove_personal_relay_2)) }
        }
        RelayChoice.Custom -> {
            OutlinedTextField(value = state.customRelayDraft, onValueChange = { state.editCustomRelay(it) },
                label = { Text(stringResource(R.string.ui_relay_url)) }, placeholder = { Text("https://relay.example.com") },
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
    if (state.relayChoice != RelayChoice.Cloudflare || hasAddress) Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End
    ) {
        OutlinedButton(onClick = callbacks::onVerifyRelay, enabled = hasAddress && !state.checkingRelay) {
            if (state.checkingRelay) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (state.checkingRelay) stringResource(R.string.ui_verifying_relay) else stringResource(R.string.ui_verify_relay))
        }
    }
    if (state.relayCheckMessage.isNotEmpty()) {
        Text(state.relayCheckMessage, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.relayCheckError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    }
    if (state.relayChoice == RelayChoice.Cloudflare && state.approvedRelay.isNotEmpty() &&
        state.legacyPersonalOrigin == state.approvedRelay) {
        OutlinedButton(onClick = { upgradeOrigin = state.approvedRelay }) { Text(stringResource(R.string.ui_upgrade_existing_worker)) }
    }
    if (state.operatorRunningForProbe) {
        val host = android.net.Uri.parse(state.appliedRelayOrigin).host
        if (!host.isNullOrEmpty()) {
            Text(if (state.relayConnected) stringResource(R.string.ui_connected_to, host) else stringResource(R.string.ui_waiting_for_a_connection_to, host),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val changed = state.appliedRelayChoice != state.relayChoice || state.appliedRelayOrigin != state.relayInput || state.reconnectCheckedRelay
    if (changed) {
        HorizontalDivider()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = callbacks::onCancelRelay) { Text(stringResource(R.string.ui_cancel)) }
            if (state.relayInput.isNotEmpty()) Button(onClick = callbacks::onConfirmRelay, enabled = !state.checkingRelay && !state.relayCheckError) {
                Text(stringResource(R.string.ui_use_relay))
            }
        }
    }

}
