package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class OwnerConfirmDialogData(
    val title: String,
    val amountDisplay: String,
    val destinationLabel: String,
    val destinationAddress: String,
    val networkFeeDisplay: String,
    val rentDisplay: String,
    val confirmLabel: String
)

internal class OwnerScreenState {
    var title by mutableStateOf("Fund wallet")
    var depositOnly by mutableStateOf(false)
    var fund by mutableStateOf(false)
    var ready by mutableStateOf(true)
    var token by mutableStateOf(false)
    var amount by mutableStateOf("")
    var amountError by mutableStateOf("")
    var selectedChipPercent by mutableIntStateOf(-1)

    // Route
    var payerAddress by mutableStateOf("")
    var connectedAddress by mutableStateOf("")

    // Availability & fee breakdown
    var availableSummary by mutableStateOf("")
    var availableHeadline by mutableStateOf("—")
    var availableFeeSol by mutableStateOf("")
    var networkFeeText by mutableStateOf("")
    var accountRentText by mutableStateOf("")
    var maxRawAmount by mutableLongStateOf(0L)

    // Status & pending recovery
    var busy by mutableStateOf(false)
    var statusText by mutableStateOf("")
    var hasPending by mutableStateOf(false)
    var showResend by mutableStateOf(false)

    // Deposit QR state
    var qrBitmap by mutableStateOf<Bitmap?>(null)
    var depositBalanceText by mutableStateOf("Checking operator balance…")
    var depositBalanceLive by mutableStateOf(false)
    var showCheckLatestDeposit by mutableStateOf(false)

    // Confirmation dialog
    var confirmDialog by mutableStateOf<OwnerConfirmDialogData?>(null)

    @Composable
    fun inputError(): String = when {
        amount.isBlank() || hasPending -> ""
        enteredUnits(amount, decimals()) == null -> stringResource(R.string.ui_enter_a_positive_amount_with_up_to, decimals())
        else -> amountError
    }

    fun unit(): String = if (token) "NEIRO" else "SOL"
    fun decimals(): Int = if (token) 6 else 9
}

internal interface OwnerScreenCallbacks {
    fun onBack()
    fun onSelectToken(isNeiro: Boolean)
    fun onAmountChanged(value: String)
    fun onChangeWallet()
    fun onShowDepositQr()
    fun onReview()
    fun onConfirmDialogApprove()
    fun onConfirmDialogDismiss()
    fun onCheckTransferStatus()
    fun onResendTransfer()
    fun onCopyDepositAddress()
    fun onRefreshDeposit()
    fun onCheckLatestDeposit()
}

internal object OwnerScreen {
    @JvmStatic
    fun attach(activity: ComponentActivity, state: OwnerScreenState, callbacks: OwnerScreenCallbacks) {
        activity.enableEdgeToEdge()
        activity.setContent {
            NpnTheme {
                OwnerScreenRoot(state = state, callbacks = callbacks)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnerScreenRoot(state: OwnerScreenState, callbacks: OwnerScreenCallbacks) {
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text(state.title, style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = callbacks::onBack) {
                        Icon(painterResource(R.drawable.ms_arrow_back), contentDescription = stringResource(R.string.ui_back))
                    }
                }
            )
        },
        bottomBar = {
            if (!state.depositOnly && state.ready) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Button(
                            onClick = callbacks::onReview,
                            enabled = !state.busy && !state.hasPending && state.amount.isNotBlank() && state.inputError().isEmpty(),
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 54.dp)
                        ) {
                            if (state.busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(
                                text = if (state.fund) stringResource(R.string.ui_review_funding) else stringResource(R.string.ui_review_withdrawal),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }
        }
    ) { insets ->
        if (!state.ready) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Text(
                        text = state.statusText.ifBlank { stringResource(R.string.ui_start_the_operator_with_the_intended_rpc) },
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(20.dp)
                    )
                }
            }
        } else if (state.depositOnly) {
            DepositQrContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets),
                state = state,
                callbacks = callbacks
            )
        } else {
            TransferFormContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(insets),
                state = state,
                callbacks = callbacks
            )
        }
    }

    state.confirmDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = callbacks::onConfirmDialogDismiss,
            title = { Text(dialog.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = dialog.amountDisplay,
                                style = MaterialTheme.typography.titleLarge.tabular(),
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = dialog.destinationLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = dialog.destinationAddress,
                                style = MaterialTheme.typography.bodySmall.mono(),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    SummaryKeyValueRow(stringResource(R.string.ui_network_fee), dialog.networkFeeDisplay)
                    if (dialog.rentDisplay.isNotBlank()) {
                        SummaryKeyValueRow(stringResource(R.string.ui_token_account_rent), dialog.rentDisplay)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = callbacks::onConfirmDialogDismiss) { Text(stringResource(R.string.ui_cancel)) }
            },
            confirmButton = {
                TextButton(onClick = callbacks::onConfirmDialogApprove) { Text(dialog.confirmLabel) }
            }
        )
    }
}

@Composable
private fun TransferFormContent(
    modifier: Modifier,
    state: OwnerScreenState,
    callbacks: OwnerScreenCallbacks
) {
    val editable = !state.busy && !state.hasPending

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Asset Selector
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            val assets = listOf(false to "SOL", true to "NEIRO")
            assets.forEachIndexed { index, (isNeiro, label) ->
                SegmentedButton(
                    selected = state.token == isNeiro,
                    enabled = editable,
                    onClick = {
                        if (state.token != isNeiro) {
                            state.selectedChipPercent = -1
                            callbacks.onSelectToken(isNeiro)
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, assets.size),
                    label = { Text(label) }
                )
            }
        }

        // 2. Large Amount Input + Percentage Chips Card
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.availableHeadline != "—") {
                    Text(stringResource(R.string.ui_available, state.availableHeadline), style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AmountControls(
                    if (state.fund) stringResource(R.string.ui_amount_to_fund) else stringResource(R.string.ui_amount_to_withdraw),
                    state.amount, state.unit(), state.decimals(), state.maxRawAmount,
                    state.selectedChipPercent, editable, state.inputError()
                ) { value, percent ->
                    state.selectedChipPercent = percent
                    callbacks.onAmountChanged(value)
                }
            }
        }

        // 3. Visual Route Card (From -> To)
        val fromTitle = if (state.fund) stringResource(R.string.ui_external_wallet) else stringResource(R.string.ui_operator_wallet)
        val fromValue = if (state.fund) {
            if (state.connectedAddress.isEmpty()) stringResource(R.string.ui_select_wallet) else shortOwnerKey(state.connectedAddress)
        } else {
            shortOwnerKey(state.payerAddress)
        }
        val toTitle = if (state.fund) stringResource(R.string.ui_operator_wallet) else stringResource(R.string.ui_receiving_wallet)
        val toValue = if (state.fund) {
            shortOwnerKey(state.payerAddress)
        } else {
            if (state.connectedAddress.isEmpty()) stringResource(R.string.ui_select_wallet) else shortOwnerKey(state.connectedAddress)
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.ui_transfer_route),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.connectedAddress.isNotEmpty() && editable) {
                        TextButton(onClick = callbacks::onChangeWallet) {
                            Text(stringResource(R.string.ui_change_wallet))
                        }
                    }
                }

                RouteEndpointRow(tag = stringResource(R.string.ui_from), title = fromTitle, value = fromValue)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_arrow_downward),
                            contentDescription = "to",
                            modifier = Modifier
                                .padding(6.dp)
                                .size(16.dp)
                        )
                    }
                    HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }

                RouteEndpointRow(tag = stringResource(R.string.ui_to), title = toTitle, value = toValue)

                if (state.fund) {
                    Spacer(Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = callbacks::onShowDepositQr,
                        enabled = !state.busy,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_qr_code),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ui_show_deposit_qr_address))
                    }
                }
            }
        }

        // 4. Fee & Rent Summary Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.ui_balance_network_fees),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.availableHeadline != "—") {
                    SummaryKeyValueRow(stringResource(R.string.ui_available_2), state.availableHeadline)
                }
                if (state.availableFeeSol.isNotBlank()) {
                    SummaryKeyValueRow(stringResource(R.string.ui_available_for_fees), state.availableFeeSol)
                }
                if (state.networkFeeText.isNotBlank()) {
                    SummaryKeyValueRow(stringResource(R.string.ui_network_fee), state.networkFeeText)
                }
                if (state.accountRentText.isNotBlank()) {
                    SummaryKeyValueRow(stringResource(R.string.ui_token_account_rent), state.accountRentText)
                }
                if (state.availableSummary.isNotBlank()) {
                    Text(
                        text = state.availableSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Status & Pending Recovery
        AnimatedVisibility(visible = state.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(CircleShape))
        }

        if (state.statusText.isNotBlank() || state.hasPending) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (state.hasPending) LocalNpnColors.current.warningContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (state.hasPending) LocalNpnColors.current.onWarningContainer else MaterialTheme.colorScheme.onSurface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.statusText.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = state.statusText,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                    }
                    if (state.hasPending) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = callbacks::onCheckTransferStatus,
                                enabled = !state.busy,
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(stringResource(R.string.ui_check_status))
                            }
                            if (state.showResend) {
                                OutlinedButton(
                                    onClick = callbacks::onResendTransfer,
                                    enabled = !state.busy,
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text(stringResource(R.string.ui_resend))
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun RouteEndpointRow(tag: String, title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tag,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.mono(),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun DepositQrContent(
    modifier: Modifier,
    state: OwnerScreenState,
    callbacks: OwnerScreenCallbacks
) {
    val npn = LocalNpnColors.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Balance pill
        Surface(
            shape = CircleShape,
            color = if (state.depositBalanceLive) npn.successContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (state.depositBalanceLive) npn.onSuccessContainer else MaterialTheme.colorScheme.onSurfaceVariant
        ) {
            Text(
                text = state.depositBalanceText,
                style = MaterialTheme.typography.labelLarge.tabular(),
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
            )
        }

        if (!state.depositBalanceLive) {
            TextButton(onClick = callbacks::onRefreshDeposit) { Text(stringResource(R.string.ui_check_balance)) }
        }
        Text(
            text = stringResource(R.string.ui_send_sol_on_solana_mainnet),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // QR Code framed inside a pure white quiet-zone Surface so it scans reliably even in Dark Mode
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            shadowElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ) {
            Box(
                modifier = Modifier.padding(18.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = state.qrBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.ui_operator_deposit_address_qr_code),
                        modifier = Modifier.size(220.dp)
                    )
                } else {
                    Box(modifier = Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }

        // Full monospace address card
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.ui_operator_solana_address),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() }
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    SelectionContainer {
                        Text(
                            text = state.payerAddress,
                            style = MaterialTheme.typography.bodyMedium.mono(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp)
                        )
                    }
                }
                Button(
                    onClick = {
                        callbacks.onCopyDepositAddress()
                        copied = true
                        scope.launch {
                            delay(2500)
                            copied = false
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                ) {
                    Icon(
                        painter = painterResource(if (copied) R.drawable.ms_check else R.drawable.ms_content_copy),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (copied) stringResource(R.string.ui_address_copied) else stringResource(R.string.ui_copy_deposit_address),
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }
        }

        if (state.statusText.isNotBlank()) {
            Text(
                text = state.statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (state.showCheckLatestDeposit) {
            OutlinedButton(
                onClick = callbacks::onCheckLatestDeposit,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.ui_check_latest_deposit))
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun SummaryKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun shortOwnerKey(value: String): String =
    if (value.length < 14) value else "${value.take(6)}…${value.takeLast(6)}"
