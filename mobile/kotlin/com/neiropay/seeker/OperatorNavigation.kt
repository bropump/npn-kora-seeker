package com.neiropay.seeker

import android.content.Context
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import java.util.function.IntConsumer

internal class OperatorNavigation(context: Context, onTab: IntConsumer) {
    private var selected by mutableIntStateOf(0)
    val view = ComposeView(context).apply {
        setContent {
            NpnTheme {
                NavigationBar(windowInsets = WindowInsets(0, 0, 0, 0)) {
                    listOf("Node", "Wallet", "Settings").forEachIndexed { index, label ->
                        val icon = if (selected == index) listOf(R.drawable.ms_dns_fill1, R.drawable.ms_account_balance_wallet_fill1, R.drawable.ms_settings_fill1)[index]
                            else listOf(R.drawable.ms_dns, R.drawable.ms_account_balance_wallet, R.drawable.ms_settings)[index]
                        NavigationBarItem(selected = selected == index, onClick = { onTab.accept(index) },
                            icon = { Icon(painterResource(icon), contentDescription = null) }, label = { Text(label) })
                    }
                }
            }
        }
    }
    fun select(index: Int) { selected = index }
}
