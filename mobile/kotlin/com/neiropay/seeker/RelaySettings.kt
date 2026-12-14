package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal enum class RelayChoice(val label: Int, val description: Int) {
    Npn(R.string.ui_npn_relay, R.string.ui_use_the_network_s_managed_relay),
    Custom(R.string.ui_custom_relay, R.string.ui_use_your_own_relay_url_or_domain)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelaySettings(state: MainScreenState, callbacks: MainScreenCallbacks) {
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RelayChoice.entries.forEach { choice ->
            val selected = state.relayChoice == choice
            SettingsOption(stringResource(choice.label), stringResource(choice.description), selected, !state.checkingRelay) {
                if (!selected) state.selectRelay(choice)
            }
        }
    }
    if (state.relayChoice == RelayChoice.Custom) {
        OutlinedTextField(
            value = state.customRelayDraft,
            onValueChange = { state.editCustomRelay(it) },
            label = { Text(stringResource(R.string.ui_relay_url)) },
            placeholder = { Text("https://relay.example.com") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            isError = state.relayCheckError
        )
    }
    val hasAddress = when (state.relayChoice) {
        RelayChoice.Npn -> true
        RelayChoice.Custom -> state.customRelayDraft.isNotBlank()
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OutlinedButton(onClick = callbacks::onVerifyRelay, enabled = hasAddress && !state.checkingRelay) {
            if (state.checkingRelay) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(if (state.checkingRelay) stringResource(R.string.ui_verifying_relay) else stringResource(R.string.ui_verify_relay))
        }
    }
    if (state.relayCheckMessage.isNotEmpty()) {
        Text(
            state.relayCheckMessage,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = if (state.relayCheckError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        )
    }
    if (state.operatorRunningForProbe) {
        val host = android.net.Uri.parse(state.appliedRelayOrigin).host
        if (!host.isNullOrEmpty()) {
            Text(
                if (state.relayConnected) stringResource(R.string.ui_connected_to, host)
                else stringResource(R.string.ui_waiting_for_a_connection_to, host),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    val changed = state.appliedRelayChoice != state.relayChoice || state.appliedRelayOrigin != state.relayInput || state.reconnectCheckedRelay
    if (changed) {
        HorizontalDivider()
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TextButton(onClick = callbacks::onCancelRelay) { Text(stringResource(R.string.ui_cancel)) }
            if (state.relayInput.isNotEmpty()) Button(onClick = callbacks::onConfirmRelay, enabled = !state.checkingRelay && !state.relayCheckError) {
                Text(stringResource(R.string.ui_use_relay))
            }
        }
    }
}
