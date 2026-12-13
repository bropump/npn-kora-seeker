package com.neiropay.seeker

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

// No filenames, recovery words or key material. Viewing a phrase proves nothing about its backup.
internal fun Context.exportHistory() = getSharedPreferences("wallet-exports-v1", Context.MODE_PRIVATE)

internal data class WalletReviewRow(val name: String, val label: Int)

internal fun reviewWallets(entries: JSONArray, exported: (String) -> Boolean) = buildList {
    for (i in 0 until entries.length()) {
        val wallet = entries.getJSONObject(i)
        if (wallet.optBoolean("removed")) continue
        val label = when {
            WalletCatalog.remote(wallet) -> R.string.up_remote
            wallet.has("alias") -> R.string.up_bound
            exported(wallet.getString("address")) -> R.string.up_exported
            else -> R.string.up_unknown
        }
        add(WalletReviewRow(wallet.getString("name"), label))
    }
}

@Composable
internal fun UpdateWalletReview(version: String, onDismiss: () -> Unit, onManage: () -> Unit, onUpdate: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val rows by produceState<List<WalletReviewRow>?>(null, context) {
        value = withContext(Dispatchers.IO) {
            try {
                val history = context.exportHistory()
                reviewWallets(WalletCatalog(context).snapshot().getJSONArray("wallets")) {
                    history.getBoolean(it, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                listOf(WalletReviewRow("", R.string.up_unavailable))
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_update_to, version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.up_intro))
                if (rows == null) Text(stringResource(R.string.ui_checking))
                rows.orEmpty().forEach { row ->
                    Column {
                        if (row.name.isNotEmpty()) Text(row.name, style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(row.label))
                    }
                }
                if (!rows.isNullOrEmpty()) TextButton(onClick = onManage) { Text(stringResource(R.string.ui_manage_wallets)) }
            }
        },
        confirmButton = { Button(onClick = onUpdate, enabled = rows != null) { Text(stringResource(R.string.ui_update)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) } }
    )
}
