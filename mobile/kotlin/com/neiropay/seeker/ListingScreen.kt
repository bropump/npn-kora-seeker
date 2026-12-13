package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListingScreen(
    state: Review,
    leaving: Boolean,
    url: String,
    payer: String,
    onBack: () -> Unit,
    onAction: () -> Unit,
    onResend: () -> Unit
) {
    val npn = LocalNpnColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var details by rememberSaveable { mutableStateOf(false) }
    var copiedSig by remember { mutableStateOf(false) }
    val explorer = LocalUriHandler.current
    val isReceipt = state.signature.isNotEmpty()
    val checking = state.stage == Stage.Checking
    val working = state.stage in listOf(Stage.Checking, Stage.Submitting, Stage.Authorizing)
    val title = when {
        leaving -> stringResource(R.string.ui_leave_the_network)
        state.repair -> stringResource(R.string.ui_set_up_neiro_fees)
        state.update -> stringResource(R.string.ui_update_your_listing)
        else -> stringResource(R.string.ui_join_the_network)
    }
    val button = when (state.stage) {
        Stage.Checking -> stringResource(R.string.ui_checking_mainnet)
        Stage.Authorizing -> stringResource(R.string.ui_awaiting_approval)
        Stage.Submitting -> stringResource(R.string.ui_confirming)
        Stage.Fund -> stringResource(R.string.ui_fund_sol)
        Stage.Retry -> stringResource(R.string.ui_check_again)
        Stage.Done -> stringResource(R.string.ui_back_to_operator)
        Stage.Pending -> stringResource(R.string.ui_back_to_operator)
        Stage.Ready -> if (leaving) stringResource(R.string.ui_leave_network) else if (state.repair) stringResource(R.string.ui_create_neiro_account) else if (state.update) stringResource(R.string.ui_update_listing) else stringResource(R.string.ui_join_network)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text("NPN Kora", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ms_arrow_back), stringResource(R.string.ui_back))
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isReceipt && state.message.isNotEmpty()) {
                        Text(
                            text = state.message,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.canResend && state.stage == Stage.Pending) {
                        OutlinedButton(
                            onClick = onResend,
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.ui_resend_original_transaction))
                        }
                    }
                    Button(
                        onClick = if (isReceipt && state.stage == Stage.Submitting) onBack else onAction,
                        enabled = !working || isReceipt,
                        shape = CircleShape,
                        colors = if (leaving && state.stage == Stage.Ready) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                    ) {
                        if (working && !isReceipt) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            text = if (isReceipt && state.stage == Stage.Submitting) stringResource(R.string.ui_back_to_operator) else button,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }
            }
        }
    ) { insets ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isReceipt) {
                Text(
                    text = stringResource(R.string.ui_listing_receipt),
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .semantics { heading() },
                    style = MaterialTheme.typography.headlineLarge
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(32.dp))
                        .npnHeroBackdrop(npn)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = null,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                        )
                        Text(
                            text = state.receiptTitle,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.headlineMedium,
                            color = npn.onHeroContainer
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = npn.heroSubtext
                        )
                        if (state.stage == Stage.Pending || state.stage == Stage.Submitting) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape),
                                color = npn.heroAccent,
                                trackColor = npn.heroGlass
                            )
                        }
                    }
                }

                // Copyable Transaction Signature Card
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
                        Text(
                            text = stringResource(R.string.ui_transaction_signature),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.signature,
                                        style = MaterialTheme.typography.bodySmall.mono()
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        context.getSystemService(ClipboardManager::class.java)
                                            .setPrimaryClip(ClipData.newPlainText(context.getString(R.string.ui_transaction_signature), state.signature))
                                        copiedSig = true
                                        scope.launch {
                                            delay(2000)
                                            copiedSig = false
                                        }
                                    }
                                ) {
                                    Icon(
                                        painter = painterResource(if (copiedSig) R.drawable.ms_check else R.drawable.ms_content_copy),
                                        contentDescription = if (copiedSig) stringResource(R.string.ui_signature_copied) else stringResource(R.string.ui_copy_signature),
                                        tint = if (copiedSig) npn.successText else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { explorer.openUri("https://orbmarkets.io/tx/" + state.signature) },
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.ui_view_on_orb))
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                painter = painterResource(R.drawable.ms_open_in_new),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
                return@Column
            }

            Text(
                text = title,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .semantics { heading() },
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold
            )

            // Expressive Cost Hero Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .npnHeroBackdrop(npn)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = null,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = if (leaving) stringResource(R.string.ui_rent_to_be_returned) else stringResource(R.string.ui_one_time_setup_cost),
                            style = MaterialTheme.typography.titleMedium,
                            color = npn.heroSubtext
                        )
                    }
                    Text(
                        text = state.total ?: if (checking) stringResource(R.string.ui_calculating) else stringResource(R.string.ui_unavailable),
                        style = MaterialTheme.typography.headlineLarge.tabular(),
                        color = if (leaving) npn.heroAccent else npn.onHeroContainer,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.8).sp
                    )
                }
            }

            // Structured Cost Breakdown Card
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
                    CostLine(if (leaving) stringResource(R.string.ui_listing_rent_refund) else stringResource(R.string.ui_listing_rent), state.rent, checking)
                    if (!leaving) CostLine(stringResource(R.string.ui_neiro_account_rent), state.ataRent, checking)
                    Text(
                        text = if (leaving) stringResource(R.string.ui_only_this_device_leaves_your_neiro_stays)
                            else stringResource(R.string.ui_leaving_refunds_this_device_s_listing_rent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    CostLine(if (leaving) stringResource(R.string.ui_maximum_closing_fee) else stringResource(R.string.ui_network_fee), state.fee, checking)
                    Text(
                        text = stringResource(R.string.ui_paid_to_solana_non_refundable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!leaving && state.price != null) {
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
                        CostLine(stringResource(R.string.ui_customer_pricing), state.price, false)
                        CostLine(stringResource(R.string.ui_max_fee_sponsored_per_tx), state.limit, false)
                    }
                }
            }

            if (url.isNotEmpty() && state.stage in listOf(Stage.Ready, Stage.Fund, Stage.Pending)) {
                OutlinedButton(
                    onClick = { details = true },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.ui_view_public_listing_details))
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(stringResource(R.string.ui_public_listing)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.ui_operator_url), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        SelectionContainer {
                            Text(
                                text = if (leaving) url else stringResource(R.string.ui_activates_when_solana_finalizes_your_listing),
                                style = MaterialTheme.typography.bodySmall.mono()
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.ui_operator_wallet), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        SelectionContainer {
                            Text(
                                text = payer,
                                style = MaterialTheme.typography.bodySmall.mono()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { details = false }) { Text(stringResource(R.string.ui_done)) }
            }
        )
    }
}

@Composable
private fun CostLine(name: String, value: String?, checking: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value ?: if (checking) stringResource(R.string.ui_checking) else "—",
            style = MaterialTheme.typography.titleSmall.tabular(),
            fontWeight = FontWeight.SemiBold
        )
    }
}
