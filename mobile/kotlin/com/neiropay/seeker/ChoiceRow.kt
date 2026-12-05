package com.neiropay.seeker

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import java.util.function.IntConsumer

internal class ChoiceRow(context: Context, labels: Array<String>, initial: Int, onChoice: IntConsumer) {
    private var selected by mutableIntStateOf(initial)
    private var interactive by mutableStateOf(true)
    val view = ComposeView(context).apply {
        setContent {
            NpnTheme {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    labels.forEachIndexed { index, label ->
                        SegmentedButton(
                            selected = selected == index, enabled = interactive,
                            onClick = { if (index != selected) onChoice.accept(index) },
                            shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                            label = { Text(label) }
                        )
                    }
                }
            }
        }
    }
    fun select(index: Int) { selected = index }
    fun enable(value: Boolean) { interactive = value }
}
