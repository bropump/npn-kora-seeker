package com.neiropay.seeker

import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val pine = Color(0xff174435)
private val ink = Color(0xff152820)
private val scheme = lightColorScheme(
    primary = pine, onPrimary = Color.White, secondary = Color(0xff48634e),
    primaryContainer = Color(0xffc7fa9a), onPrimaryContainer = ink,
    background = Color(0xfff8faf5), onBackground = ink, surface = Color(0xfff8faf5),
    onSurface = ink, surfaceContainer = Color(0xffedf1e9), onSurfaceVariant = Color(0xff4b594e),
    secondaryContainer = Color(0xffd5edc7), onSecondaryContainer = pine,
    outlineVariant = Color(0xffd6ddd2)
)
@Composable internal fun NpnTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ListingScreen(state: Review, leaving: Boolean, url: String, payer: String,
    onBack: () -> Unit, onAction: () -> Unit, onResend: () -> Unit) {
    var details by rememberSaveable { mutableStateOf(false) }
    val explorer = LocalUriHandler.current
    val isReceipt = state.signature.isNotEmpty()
    val checking = state.stage == Stage.Checking
    val working = state.stage in listOf(Stage.Checking, Stage.Submitting, Stage.Authorizing)
    val title = when { leaving -> "Leave the network"; state.repair -> "Set up NEIRO fees"; state.update -> "Update your listing"; else -> "Join the network" }
    val button = when (state.stage) {
        Stage.Checking -> "Checking mainnet…"
        Stage.Authorizing -> "Awaiting approval…"
        Stage.Submitting -> "Confirming…"
        Stage.Fund -> "Fund SOL"
        Stage.Withdraw -> "Withdraw NEIRO"
        Stage.Retry -> "Check again"
        Stage.Done -> "Back to operator"
        Stage.Pending -> "Check confirmation"
        Stage.Ready -> if (leaving) "Leave network" else if (state.repair) "Create NEIRO account" else if (state.update) "Update listing" else "Join network"
    }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("NPN Kora", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ms_arrow_back), "Back") } })
        },
        bottomBar = {
            Surface(tonalElevation = 2.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    if (!isReceipt && state.message.isNotEmpty()) Text(state.message,
                        Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium)
                    if (state.stage == Stage.Pending) OutlinedButton(onClick = onResend) { Text("Resend original transaction") }
                    Button(onClick = if (isReceipt && state.stage == Stage.Submitting) onBack else onAction, enabled = !working || isReceipt,
                        colors = if (leaving && state.stage == Stage.Ready) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                        if (working && !isReceipt) {
                            CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(if (isReceipt && state.stage == Stage.Submitting) "Back to operator" else button, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (isReceipt) {
                Text("Listing receipt", Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                Surface(shape = RoundedCornerShape(28.dp), color = pine, contentColor = Color.White) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Image(painterResource(R.drawable.neiro_coin), null, Modifier.size(48.dp))
                        Text(state.receiptTitle, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineMedium)
                        Text(state.message)
                        if (state.stage == Stage.Submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                Text("Transaction signature", style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Text(state.signature, style = MaterialTheme.typography.bodyMedium) }
                OutlinedButton(onClick = { explorer.openUri("https://orbmarkets.io/tx/" + state.signature) }) { Text("View on Orb"); Spacer(Modifier.width(8.dp)); Icon(painterResource(R.drawable.ms_open_in_new), null, Modifier.size(18.dp)) }
                return@Column
            }
            Text(title, Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
            Surface(shape = RoundedCornerShape(28.dp), color = pine, contentColor = Color.White) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.neiro_coin), null, Modifier.size(40.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(if (leaving) "Rent to be returned" else "One-time setup cost", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(state.total ?: if (checking) "Calculating…" else "Unavailable",
                        style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Medium, letterSpacing = (-1).sp)
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CostLine(if (leaving) "Listing rent refund" else "Listing rent", state.rent, checking)
                CostLine(if (leaving) "NEIRO account refund" else "NEIRO account rent", state.ataRent, checking)
                Text("Both rent deposits return to your operator wallet when you leave.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(Modifier.padding(vertical = 3.dp))
                CostLine(if (leaving) "Maximum closing fee" else "Network fee", state.fee, checking)
                Text("Paid to Solana. Non-refundable.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!leaving && state.price != null) {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CostLine("Customer pricing", state.price, false)
                        CostLine("Max fee you sponsor per transaction", state.limit, false)
                    }
                }
            }
            if (url.isNotEmpty() && state.stage in listOf(Stage.Ready, Stage.Fund, Stage.Pending)) {
                OutlinedButton(onClick = { details = true }) { Text("View public listing details") }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
    if (details) AlertDialog(onDismissRequest = { details = false }, title = { Text("Public listing") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text("Operator URL", fontWeight = FontWeight.SemiBold); Text(if (leaving) url else "Activates when Solana finalizes your listing."); Text("Operator wallet", fontWeight = FontWeight.SemiBold); Text(payer) } },
        confirmButton = { TextButton(onClick = { details = false }) { Text("Done") } })
}

@Composable private fun CostLine(name: String, value: String?, checking: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(value ?: if (checking) "Checking…" else "—", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    }
}
