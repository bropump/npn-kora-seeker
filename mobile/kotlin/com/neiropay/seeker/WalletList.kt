package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class MobileWallet(
    val name: String, val address: String, val recoverable: Boolean, val active: Boolean, val removed: Boolean,
    val remote: Boolean, val hasPhrase: Boolean, val provider: String = "Privy"
)

internal enum class WalletAction(val label: Int) {
    Select(R.string.ui_use_wallet), Export(R.string.ui_export_backup), Phrase(R.string.ui_show_recovery_phrase), Details(R.string.ui_wallet_details),
    Remove(R.string.ui_remove_from_list), Restore(R.string.ui_restore_to_list), Delete(R.string.ui_delete_key_permanently)
}

@Composable
internal fun WalletList(wallets: List<MobileWallet>, busy: Boolean, onAction: (MobileWallet, WalletAction) -> Unit,
                        onCreate: () -> Unit, onImport: () -> Unit, onPrivy: () -> Unit, onCloud: () -> Unit) {
    val visible = wallets.filterNot { it.removed }.sortedByDescending { it.active }
    val removed = wallets.filter { it.removed }
    var showRemoved by remember { mutableStateOf(false) }
    if (visible.isEmpty()) Text(stringResource(R.string.ui_create_a_local_wallet_restore_a_backup), style = MaterialTheme.typography.bodyMedium)
    else Column {
        visible.forEachIndexed { index, wallet ->
            key(wallet.address) { WalletRow(wallet,busy,onAction) }
            if (index < visible.lastIndex) HorizontalDivider()
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = onCreate, enabled = !busy) { Text(stringResource(R.string.ui_create_wallet)) }
        OutlinedButton(onClick = onImport, enabled = !busy) { Text(stringResource(R.string.ui_restore_wallet)) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onPrivy, enabled = !busy) { Text(stringResource(R.string.ui_connect_privy)) }
        TextButton(onClick = onCloud, enabled = !busy) { Text(stringResource(R.string.ui_connect_google_cloud_kms)) }
    }
    if (removed.isNotEmpty()) {
        HorizontalDivider()
        TextButton(onClick = { showRemoved = !showRemoved }) {
            Text(if (showRemoved) stringResource(R.string.ui_hide_removed_wallets) else stringResource(R.string.ui_removed_wallets, removed.size))
        }
        if (showRemoved) removed.forEach { wallet -> key(wallet.address) { WalletRow(wallet,busy,onAction) } }
    }
}

@Composable
private fun WalletRow(wallet: MobileWallet, busy: Boolean, onAction: (MobileWallet, WalletAction) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val protection = when { wallet.remote -> wallet.provider; wallet.recoverable -> stringResource(R.string.ui_local_wallet); else -> stringResource(R.string.ui_device_bound) }
    ListItem(
        modifier = Modifier.clickable(enabled = !busy) { onAction(wallet, WalletAction.Details) },
        headlineContent = { Text(wallet.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        overlineContent = if (wallet.active) {{ Text(stringResource(R.string.ui_active_wallet), color = colors.primary) }} else null,
        supportingContent = {
            Column {
                Text(when { wallet.remote -> stringResource(R.string.ui_signs_remotely, wallet.provider); wallet.recoverable -> stringResource(R.string.ui_encrypted_backup_available); else -> stringResource(R.string.ui_original_device_key_no_backup) })
                Text("${wallet.address.take(6)}…${wallet.address.takeLast(6)}", style = MaterialTheme.typography.bodySmall.mono())
            }
        },
        leadingContent = {
            Icon(painterResource(if (wallet.recoverable) R.drawable.ms_account_balance_wallet else R.drawable.ms_shield),
                contentDescription = protection, tint = if (wallet.active) colors.primary else colors.onSurfaceVariant)
        },
        trailingContent = {
            Box(contentAlignment = Alignment.Center) {
                IconButton(enabled = !busy, onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ms_more_vert), contentDescription = stringResource(R.string.ui_actions_for, wallet.name))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    val actions = buildList {
                        if (wallet.removed) add(WalletAction.Restore) else if (!wallet.active) add(WalletAction.Select)
                        if (wallet.recoverable) add(WalletAction.Export)
                        if (wallet.hasPhrase) add(WalletAction.Phrase)
                        add(WalletAction.Details)
                        add(if (wallet.removed) WalletAction.Delete else WalletAction.Remove)
                    }
                    actions.forEach { action ->
                        if (action == WalletAction.Delete || action == WalletAction.Remove) HorizontalDivider()
                        DropdownMenuItem(text = {
                            Text(if (wallet.remote && action == WalletAction.Delete) stringResource(R.string.ui_forget_connection) else stringResource(action.label), color = if (action == WalletAction.Delete) colors.error else colors.onSurface)
                        }, onClick = { menu = false; onAction(wallet,action) })
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = if (wallet.active) colors.secondaryContainer else colors.surface)
    )
}
