package com.neiropay.seeker

import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

internal object WalletScreen {
    @OptIn(ExperimentalMaterial3Api::class)
    @JvmStatic fun attach(activity: ComponentActivity, title: String, form: LinearLayout, footer: LinearLayout) {
        activity.enableEdgeToEdge()
        activity.setContent {
            NpnTheme {
                Scaffold(modifier = Modifier.fillMaxSize().imePadding(),
                    topBar = { TopAppBar(title = { Text(title) }, navigationIcon = {
                        IconButton(onClick = activity::finish) { Icon(painterResource(R.drawable.ms_arrow_back), "Back") }
                    }) },
                    bottomBar = {
                        Surface(tonalElevation = 2.dp) {
                            AndroidView(factory = { footer }, modifier = Modifier.fillMaxWidth().navigationBarsPadding())
                        }
                    }
                ) { insets ->
                    AndroidView(factory = { context -> ScrollView(context).apply {
                        isFillViewport = false
                        isVerticalScrollBarEnabled = true
                        addView(form)
                    } }, modifier = Modifier.fillMaxSize().padding(insets))
                }
            }
        }
    }
}
