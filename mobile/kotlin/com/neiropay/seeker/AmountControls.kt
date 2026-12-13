package com.neiropay.seeker

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal fun enteredUnits(value: String, decimals: Int): Long? {
    val input = value.trim()
    if (input.isEmpty() || input.length > 40 || input.any { it !in '0'..'9' && it != '.' }) return null
    return try {
        input.toBigDecimalOrNull()?.movePointRight(decimals)?.longValueExact()?.takeIf { it > 0 }
    } catch (_: ArithmeticException) { null }
}

// Split before multiplication to round down without overflowing large balances.
internal fun quarterAmount(raw: Long, quarters: Int): Long {
    require(quarters in 1..4)
    if (raw <= 0) return 0
    return raw / 4 * quarters + raw % 4 * quarters / 4
}

@Composable
internal fun AmountControls(
    label: String, value: String, unit: String, decimals: Int, maximum: Long,
    selected: Int, enabled: Boolean, error: String, onChange: (String, Int) -> Unit
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value, onValueChange = { onChange(it, -1) },
        shape = MaterialTheme.shapes.medium, label = { Text(label) }, placeholder = { Text("0.00") },
        suffix = { Text(unit, style = MaterialTheme.typography.titleMedium) },
        enabled = enabled, singleLine = true, isError = error.isNotBlank(),
        supportingText = if (error.isBlank()) null else {{ Text(error) }},
        textStyle = MaterialTheme.typography.headlineSmall.tabular(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth()
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minChip = (32 + 25 * LocalDensity.current.fontScale).dp
        val columns = if (maxWidth >= minChip * 4 + 24.dp) 4 else 2
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 1..4) {
                val raw = quarterAmount(maximum, i)
                val pct = i * 25
                FilterChip(
                    selected = selected == pct && raw > 0,
                    enabled = enabled && raw > 0,
                    onClick = { focus.clearFocus(); onChange(TransferQuote.units(raw, decimals), pct) },
                    label = { Text(if (i == 4) "Max" else "$pct%", style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
