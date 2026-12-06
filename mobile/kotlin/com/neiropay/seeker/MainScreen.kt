package com.neiropay.seeker

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class DiagStatus { Idle, Running, Pass, Fail }

internal data class DiagResult(
    val status: DiagStatus = DiagStatus.Idle,
    val detail: String = "",
    val latencyMs: Long = -1L
)

internal class MainScreenState {
    var selectedTab by mutableIntStateOf(0)
    var focusRpcNonce by mutableIntStateOf(0)
    var snackbarMessage by mutableStateOf("")
    var snackbarNonce by mutableIntStateOf(0)

    // Hero & Operator status
    var statusHeadline by mutableStateOf("Stopped")
    var statusSubtitle by mutableStateOf("Start to create your operator wallet.")
    var isRunningLive by mutableStateOf(false)
    var isTransitioning by mutableStateOf(false)
    var isErrorState by mutableStateOf(false)
    var isActive by mutableStateOf(false)
    var startEnabled by mutableStateOf(true)
    var stopEnabled by mutableStateOf(false)
    var setupActionLabel by mutableStateOf("")
    var setupActionNeedsSol by mutableStateOf(false)
    var operatorRunningForProbe by mutableStateOf(false)

    // Trust & RPC mode
    var isOfficialRelease by mutableStateOf(true)
    var isCustomPackage by mutableStateOf(false)
    var savedRpcUrl by mutableStateOf(ManagedRpc.URL)

    // Metrics & Wallet
    var solBalance by mutableStateOf("—")
    var neiroEarned by mutableStateOf("—")
    var neiroWithdrawable by mutableStateOf("—")
    var refreshingBalances by mutableStateOf(false)
    var payerAddress by mutableStateOf("")
    var storageProtection by mutableStateOf("")
    var walletCreated by mutableStateOf(false)

    // Listing
    var listingUrl by mutableStateOf("")
    var showListingUrl by mutableStateOf(false)
    var listingStatusText by mutableStateOf("Available after your mainnet listing is finalized")
    var listingBadge by mutableStateOf("Not listed")
    var showReceiptButton by mutableStateOf(false)
    var receiptButtonLabel by mutableStateOf("Listing receipt")
    var canLeave by mutableStateOf(false)

    // Settings form
    var priceMode by mutableStateOf("margin")
    var marginPercent by mutableStateOf("50")
    var fixedNeiro by mutableStateOf("1")
    var strictFee by mutableStateOf(true)
    var capSol by mutableStateOf("0.0001")
    var rateLimit by mutableStateOf("10")
    var rpcInput by mutableStateOf(ManagedRpc.URL)
    var customToml by mutableStateOf("")

    // Dialogs
    var tomlEditorOpen by mutableStateOf(false)
    var tomlDraft by mutableStateOf("")
    var bunnyConfirmOpen by mutableStateOf(false)

    // Diagnostics
    var diagRpc by mutableStateOf(DiagResult())
    var diagPrice by mutableStateOf(DiagResult())
    var diagQuote by mutableStateOf(DiagResult())
    var diagDevice by mutableStateOf(DiagResult())
    var verifyMainnetResult by mutableStateOf(DiagResult())

    fun postSnackbar(msg: String) {
        if (msg.isBlank()) return
        snackbarMessage = msg
        snackbarNonce++
    }

    fun shortCustody(): String = when {
        storageProtection.contains("StrongBox", ignoreCase = true) -> "StrongBox"
        storageProtection.isNotBlank() -> "TEE"
        else -> ""
    }

    fun pricingBadge(): String {
        if (customToml.isNotBlank()) return "Custom TOML"
        return when (priceMode) {
            "free" -> "Free"
            "fixed" -> "${fixedNeiro.ifBlank { "1" }} NEIRO fixed"
            else -> "+${marginPercent.ifBlank { "50" }}% margin"
        }
    }

    fun rpcModeLabel(): String {
        val current = savedRpcUrl.trim()
        return if (current == ManagedRpc.URL) "Managed RPC" else "Custom RPC"
    }

    fun isManagedRpcSelected(): Boolean = rpcInput.trim() == ManagedRpc.URL
    fun isSavedRpcManaged(): Boolean = savedRpcUrl.trim() == ManagedRpc.URL
}

internal interface MainScreenCallbacks {
    fun onStartNode()
    fun onStopNode()
    fun onSetupAction()
    fun onFundSol()
    fun onWithdraw()
    fun onOpenSwap()
    fun onOpenDepositQr()
    fun onRefreshBalances()
    fun onCopyUrl()
    fun onOpenReceipt()
    fun onLeaveNetwork()
    fun onCopyAddress()
    fun onCopyActivePayer()
    fun onVerifyMainnet()
    fun onCheckRpc()
    fun onCheckPrice()
    fun onTestFeeQuote()
    fun onTestDevice()
    fun onOpenBatterySettings()
    fun onCopyAiBrief()
    fun onOpenTomlEditor()
    fun onApplyToml(toml: String)
    fun onResetTomlToForm()
    fun onConfirmBunnyPreset()
    fun onApplySettings()
    fun onResetManagedRpc()
}

internal object MainScreen {
    @JvmStatic
    fun attach(activity: ComponentActivity, state: MainScreenState, callbacks: MainScreenCallbacks) {
        activity.enableEdgeToEdge()
        activity.setContent {
            NpnTheme {
                MainScreenRoot(state = state, callbacks = callbacks)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreenRoot(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val settingsListState = rememberLazyListState()

    LaunchedEffect(state.snackbarNonce) {
        if (state.snackbarNonce > 0 && state.snackbarMessage.isNotBlank()) {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = state.snackbarMessage,
                duration = SnackbarDuration.Short
            )
        }
    }

    LaunchedEffect(state.focusRpcNonce) {
        if (state.focusRpcNonce > 0) {
            state.selectedTab = 2
            delay(80)
            val targetIdx = if (state.customToml.isNotBlank()) 3 else 2
            settingsListState.animateScrollToItem(targetIdx)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = "NPN Kora",
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                        )
                        Column {
                            Text(
                                text = "NPN Kora",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = "Neiro Payment Network",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                },
                actions = {
                    TopStatusPill(state = state)
                    Spacer(Modifier.width(12.dp))
                }
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(16.dp),
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            }
        },
        bottomBar = {
            AnimatedVisibility(
                visible = !imeVisible,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp
                ) {
                    val items = listOf(
                        Triple("Node", R.drawable.ms_dns, R.drawable.ms_dns_fill1),
                        Triple("Wallet", R.drawable.ms_account_balance_wallet, R.drawable.ms_account_balance_wallet_fill1),
                        Triple("Settings", R.drawable.ms_settings, R.drawable.ms_settings_fill1)
                    )
                    items.forEachIndexed { index, (label, outlined, filled) ->
                        val selected = state.selectedTab == index
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (state.selectedTab != index) {
                                    focusManager.clearFocus()
                                    state.selectedTab = index
                                }
                            },
                            icon = {
                                Icon(
                                    painter = painterResource(if (selected) filled else outlined),
                                    contentDescription = label
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }
    ) { insets ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(insets)
        ) {
            when (state.selectedTab) {
                0 -> NodeTab(
                    state = state,
                    callbacks = callbacks,
                    onJumpToNetworkSettings = { state.focusRpcNonce++ }
                )
                1 -> WalletTab(state = state, callbacks = callbacks)
                else -> SettingsTab(
                    state = state,
                    callbacks = callbacks,
                    listState = settingsListState
                )
            }
        }
    }

    if (state.tomlEditorOpen) {
        TomlEditorDialog(
            initialDraft = state.tomlDraft,
            onDismiss = { state.tomlEditorOpen = false },
            onApply = { updated ->
                state.tomlEditorOpen = false
                callbacks.onApplyToml(updated)
            },
            onResetToForm = {
                state.tomlEditorOpen = false
                callbacks.onResetTomlToForm()
            }
        )
    }

    if (state.bunnyConfirmOpen) {
        AlertDialog(
            onDismissRequest = { state.bunnyConfirmOpen = false },
            icon = {
                Icon(
                    painter = painterResource(R.drawable.ms_code),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Load Bunny operator template?") },
            text = {
                Text(
                    "This loads the published broad program policy with a 0.25 SOL per-transaction allowance and Jupiter pricing. Review the full TOML before starting."
                )
            },
            dismissButton = {
                TextButton(onClick = { state.bunnyConfirmOpen = false }) { Text("Cancel") }
            },
            confirmButton = {
                Button(onClick = {
                    state.bunnyConfirmOpen = false
                    callbacks.onConfirmBunnyPreset()
                }) { Text("Review preset") }
            }
        )
    }
}

@Composable
private fun TopStatusPill(state: MainScreenState) {
    val npn = LocalNpnColors.current
    val pillLabel = when {
        state.isRunningLive -> "Live"
        state.isTransitioning -> "Syncing"
        state.setupActionLabel.isNotEmpty() -> "Setup"
        else -> "Mainnet"
    }
    val container = when {
        state.isRunningLive -> npn.successContainer
        state.isTransitioning || state.setupActionLabel.isNotEmpty() -> npn.warningContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = when {
        state.isRunningLive -> npn.onSuccessContainer
        state.isTransitioning || state.setupActionLabel.isNotEmpty() -> npn.onWarningContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val dotColor = when {
        state.isRunningLive -> npn.liveDot
        state.isTransitioning || state.setupActionLabel.isNotEmpty() -> npn.warningDot
        else -> MaterialTheme.colorScheme.outline
    }

    Surface(
        shape = CircleShape,
        color = container,
        contentColor = content
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (state.isRunningLive) {
                PulsingDot(color = dotColor)
            } else {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = pillLabel,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PulsingDot(color: Color) {
    val infinite = rememberInfiniteTransition(label = "live-pulse")
    val scale by infinite.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.55f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse-scale"
    )
    val alpha by infinite.animateFloat(
        initialValue = 0.65f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse-alpha"
    )
    Box(
        modifier = Modifier.size(12.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .scale(scale)
                .alpha(alpha)
                .clip(CircleShape)
                .background(color)
        )
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeTab(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    onJumpToNetworkSettings: () -> Unit
) {
    val npn = LocalNpnColors.current
    var copiedUrl by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Expressive Hero Status Card
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = npn.heroContainer,
            contentColor = npn.onHeroContainer,
            border = BorderStroke(1.dp, npn.heroBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when {
                            state.isRunningLive -> PulsingDot(color = npn.liveDot)
                            state.isTransitioning -> CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = npn.heroAccent
                            )
                            else -> Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (state.isErrorState) MaterialTheme.colorScheme.error else npn.heroSubtext.copy(alpha = 0.55f))
                            )
                        }
                        Text(
                            text = "OPERATOR NODE",
                            style = MaterialTheme.typography.labelSmall,
                            color = npn.heroSubtext
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = npn.heroChipContainer,
                        contentColor = npn.heroAccent
                    ) {
                        Text(
                            text = state.pricingBadge(),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = state.statusHeadline,
                        style = MaterialTheme.typography.headlineLarge,
                        color = npn.onHeroContainer,
                        modifier = Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        }
                    )
                    Text(
                        text = state.statusSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = npn.heroSubtext
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HeroPill(text = state.rpcModeLabel())
                    val custody = state.shortCustody()
                    if (custody.isNotEmpty()) {
                        HeroPill(text = custody)
                    }
                    if (state.isCustomPackage) {
                        HeroPill(text = "Community build")
                    }
                }

                Spacer(Modifier.height(2.dp))

                // Primary & Secondary CTAs
                if (state.setupActionLabel.isNotEmpty()) {
                    Button(
                        onClick = callbacks::onSetupAction,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = npn.heroAccent,
                            contentColor = npn.onHeroAccent
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                    ) {
                        Text(
                            text = state.setupActionLabel,
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }

                if (!state.isActive) {
                    Button(
                        onClick = callbacks::onStartNode,
                        enabled = state.startEnabled,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = npn.heroAccent,
                            contentColor = npn.onHeroAccent,
                            disabledContainerColor = npn.heroChipContainer,
                            disabledContentColor = npn.heroSubtext
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_play_arrow),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Start operator",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = callbacks::onStopNode,
                        enabled = state.stopEnabled,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, npn.heroSubtext.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = npn.onHeroContainer,
                            disabledContentColor = npn.heroSubtext.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_stop),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Stop operator",
                            style = MaterialTheme.typography.titleSmall
                        )
                    }
                }
            }
        }

        // 2. Community Build Callout Card
        AnimatedVisibility(visible = !state.isOfficialRelease && state.isSavedRpcManaged()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = npn.warningContainer,
                contentColor = npn.onWarningContainer
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_warning),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = "Custom RPC required",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Community-signed builds cannot use the free Managed RPC. Configure your own HTTPS Solana mainnet RPC to run your operator.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    FilledTonalButton(
                        onClick = onJumpToNetworkSettings,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = npn.onWarningContainer,
                            contentColor = npn.warningContainer
                        )
                    ) {
                        Text("Configure RPC in Settings")
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            painter = painterResource(R.drawable.ms_chevron_right),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 3. 2-Column KPI Metric Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricCard(
                modifier = Modifier.weight(1f),
                label = "Operator SOL",
                value = state.solBalance,
                caption = "Operating gas",
                showRefresh = true,
                refreshing = state.refreshingBalances,
                onRefresh = callbacks::onRefreshBalances
            )
            MetricCard(
                modifier = Modifier.weight(1f),
                label = "NEIRO Earned",
                value = state.neiroEarned,
                caption = "Finalized on-device",
                showRefresh = false,
                refreshing = false,
                onRefresh = {}
            )
        }

        // 4. Quick Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = callbacks::onFundSol,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ms_south_west),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (state.walletCreated) "Fund" else "Start",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = callbacks::onWithdraw,
                enabled = state.walletCreated,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ms_north_east),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Withdraw", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = callbacks::onOpenSwap,
                enabled = state.walletCreated,
                shape = RoundedCornerShape(18.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ms_swap_horiz),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Swap", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // 5. Network Listing Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Network listing",
                        style = MaterialTheme.typography.titleMedium
                    )
                    ListingStatusChip(badge = state.listingBadge)
                }

                if (state.showListingUrl && state.listingUrl.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.listingUrl,
                                    style = MaterialTheme.typography.bodySmall.mono(),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = {
                                    callbacks.onCopyUrl()
                                    copiedUrl = true
                                    scope.launch {
                                        delay(2000)
                                        copiedUrl = false
                                    }
                                }
                            ) {
                                Icon(
                                    painter = painterResource(if (copiedUrl) R.drawable.ms_check else R.drawable.ms_content_copy),
                                    contentDescription = if (copiedUrl) "Copied URL" else "Copy URL",
                                    tint = if (copiedUrl) npn.successText else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = state.listingStatusText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (state.showReceiptButton || state.canLeave) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (state.showReceiptButton) {
                            OutlinedButton(
                                onClick = callbacks::onOpenReceipt,
                                shape = CircleShape,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ms_receipt_long),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = state.receiptButtonLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (state.canLeave) {
                            FilledTonalButton(
                                onClick = callbacks::onLeaveNetwork,
                                shape = CircleShape,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ms_logout),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Leave network", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun HeroPill(text: String) {
    val npn = LocalNpnColors.current
    Surface(
        shape = CircleShape,
        color = npn.heroChipContainer,
        contentColor = npn.heroSubtext
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ListingStatusChip(badge: String) {
    val npn = LocalNpnColors.current
    val (bg, fg) = when (badge) {
        "Listed" -> npn.successContainer to npn.onSuccessContainer
        "Pending" -> npn.warningContainer to npn.onWarningContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = CircleShape, color = bg, contentColor = fg) {
        Text(
            text = badge,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun MetricCard(
    modifier: Modifier,
    label: String,
    value: String,
    caption: String,
    showRefresh: Boolean,
    refreshing: Boolean,
    onRefresh: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (showRefresh) {
                    IconButton(
                        onClick = onRefresh,
                        enabled = !refreshing,
                        modifier = Modifier.size(28.dp)
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ms_refresh),
                                contentDescription = "Refresh balances",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.tabular(),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WalletTab(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    val scope = rememberCoroutineScope()
    var copiedChip by remember { mutableStateOf(false) }
    var copiedFull by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Expressive Balance Card
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = npn.heroContainer,
            contentColor = npn.onHeroContainer,
            border = BorderStroke(1.dp, npn.heroBorder)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = "NEIRO",
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                        )
                        Column {
                            Text(
                                text = "Operator Wallet",
                                style = MaterialTheme.typography.titleMedium,
                                color = npn.onHeroContainer
                            )
                            val custody = state.shortCustody()
                            if (custody.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ms_shield),
                                        contentDescription = null,
                                        tint = npn.heroAccent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "$custody hardware key",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = npn.heroAccent
                                    )
                                }
                            }
                        }
                    }

                    IconButton(
                        onClick = callbacks::onRefreshBalances,
                        enabled = !state.refreshingBalances && state.walletCreated
                    ) {
                        if (state.refreshingBalances) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = npn.heroAccent
                            )
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ms_refresh),
                                contentDescription = "Refresh balances",
                                tint = npn.heroSubtext
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "SOL OPERATING BALANCE",
                            style = MaterialTheme.typography.labelSmall,
                            color = npn.heroSubtext
                        )
                        Text(
                            text = state.solBalance,
                            style = MaterialTheme.typography.headlineMedium.tabular(),
                            color = npn.onHeroContainer
                        )
                    }
                    HorizontalDivider(color = npn.heroBorder)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "NEIRO AVAILABLE TO WITHDRAW",
                            style = MaterialTheme.typography.labelSmall,
                            color = npn.heroSubtext
                        )
                        Text(
                            text = state.neiroWithdrawable,
                            style = MaterialTheme.typography.headlineSmall.tabular(),
                            color = npn.heroAccent
                        )
                    }
                }

                if (state.payerAddress.isNotBlank()) {
                    val shortAddr = if (state.payerAddress.length < 12) state.payerAddress
                    else "${state.payerAddress.take(6)}…${state.payerAddress.takeLast(6)}"
                    Surface(
                        onClick = {
                            callbacks.onCopyAddress()
                            copiedChip = true
                            scope.launch {
                                delay(2000)
                                copiedChip = false
                            }
                        },
                        shape = CircleShape,
                        color = npn.heroChipContainer,
                        contentColor = npn.onHeroContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = shortAddr,
                                style = MaterialTheme.typography.labelLarge.mono()
                            )
                            Icon(
                                painter = painterResource(if (copiedChip) R.drawable.ms_check else R.drawable.ms_content_copy),
                                contentDescription = "Copy address",
                                tint = npn.heroAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. 4-Action Quick Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WalletActionTile(
                modifier = Modifier.weight(1f),
                label = if (state.walletCreated) "Fund" else "Start",
                icon = R.drawable.ms_south_west,
                enabled = true,
                highlighted = true,
                onClick = callbacks::onFundSol
            )
            WalletActionTile(
                modifier = Modifier.weight(1f),
                label = "Withdraw",
                icon = R.drawable.ms_north_east,
                enabled = state.walletCreated,
                highlighted = false,
                onClick = callbacks::onWithdraw
            )
            WalletActionTile(
                modifier = Modifier.weight(1f),
                label = "Swap",
                icon = R.drawable.ms_swap_horiz,
                enabled = state.walletCreated,
                highlighted = false,
                onClick = callbacks::onOpenSwap
            )
            WalletActionTile(
                modifier = Modifier.weight(1f),
                label = "QR",
                icon = R.drawable.ms_qr_code,
                enabled = state.walletCreated,
                highlighted = false,
                onClick = callbacks::onOpenDepositQr
            )
        }

        // 3. Full Monospace Deposit Address Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Deposit address",
                    style = MaterialTheme.typography.titleMedium
                )
                if (state.payerAddress.isNotBlank()) {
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                callbacks.onCopyAddress()
                                copiedFull = true
                                scope.launch {
                                    delay(2000)
                                    copiedFull = false
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(if (copiedFull) R.drawable.ms_check else R.drawable.ms_content_copy),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (copiedFull) "Copied" else "Copy")
                        }
                        OutlinedButton(
                            onClick = callbacks::onOpenDepositQr,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_qr_code),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Show QR")
                        }
                    }
                } else {
                    Text(
                        text = "Start the operator on the Node tab to generate your hardware-backed Solana wallet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 4. Custody & Security Info Card
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ms_shield),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Hardware-backed custody",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Text(
                    text = if (state.storageProtection.isNotBlank()) {
                        "Protected by Android Keystore (${state.storageProtection}). The Ed25519 signing key never leaves this device. Withdrawals, swaps, and listing changes require biometric or device-credential approval."
                    } else {
                        "Your operator key is generated directly inside Android Keystore hardware (StrongBox or TEE) and cannot be exported."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (state.walletCreated) {
                    OutlinedButton(
                        onClick = callbacks::onCopyActivePayer,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_content_copy),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Verify & copy active fee payer")
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun WalletActionTile(
    modifier: Modifier,
    label: String,
    icon: Int,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    val container = when {
        !enabled -> MaterialTheme.colorScheme.surfaceContainer
        highlighted -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val content = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        highlighted -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = container,
        contentColor = content,
        border = if (highlighted) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingsTab(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    listState: androidx.compose.foundation.lazy.LazyListState
) {
    val npn = LocalNpnColors.current
    var showRpcUrl by remember { mutableStateOf(false) }
    val formEnabled = state.customToml.isBlank()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Optional Custom TOML active banner
        if (!formEnabled) {
            item(key = "custom-toml-banner") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Custom Kora TOML active",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Pricing, signing policy, and rate limits are currently controlled by your custom Kora TOML configuration.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = callbacks::onOpenTomlEditor,
                                shape = CircleShape
                            ) { Text("Edit TOML") }
                            OutlinedButton(
                                onClick = callbacks::onResetTomlToForm,
                                shape = CircleShape
                            ) { Text("Use form") }
                        }
                    }
                }
            }
        }

        // Card 1: Customer Pricing
        item(key = "pricing") {
            SettingsCard(title = "Customer pricing") {
                val modes = listOf("margin" to "Margin", "fixed" to "Fixed", "free" to "Free")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { index, (key, label) ->
                        SegmentedButton(
                            selected = state.priceMode == key,
                            enabled = formEnabled,
                            onClick = { state.priceMode = key },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                            label = { Text(label) }
                        )
                    }
                }

                AnimatedContent(
                    targetState = state.priceMode,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "pricing-mode"
                ) { mode ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (mode) {
                            "margin" -> {
                                Text(
                                    text = "Customers pay the Solana network cost plus your markup, settled in NEIRO.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = state.marginPercent,
                                    onValueChange = { state.marginPercent = it },
                                    enabled = formEnabled,
                                    label = { Text("Markup on network cost (%)") },
                                    suffix = { Text("%") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            "fixed" -> {
                                Text(
                                    text = "Customers pay a flat NEIRO fee for every eligible transaction.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedTextField(
                                    value = state.fixedNeiro,
                                    onValueChange = { state.fixedNeiro = it },
                                    enabled = formEnabled,
                                    label = { Text("Customer fee") },
                                    suffix = { Text("NEIRO") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(enabled = formEnabled) { state.strictFee = !state.strictFee }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text(
                                            text = "Skip if fee won't cover cost",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                        Text(
                                            text = "Reject requests whose Solana fee exceeds your fixed NEIRO price.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = state.strictFee,
                                        onCheckedChange = { state.strictFee = it },
                                        enabled = formEnabled
                                    )
                                }
                            }
                            else -> {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = "Customers pay nothing. Your operator sponsors eligible transactions from its SOL balance.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Card 2: Signing Policy & Limits
        item(key = "policy") {
            SettingsCard(title = "Signing policy & limits") {
                OutlinedTextField(
                    value = state.capSol,
                    onValueChange = { state.capSol = it },
                    enabled = formEnabled,
                    label = { Text("Max network fee (SOL)") },
                    suffix = { Text("SOL") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    supportingText = {
                        Text("Example: 0.0001 SOL rejects any tx with a higher network fee. Customers can still send larger amounts from their own wallets.")
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = if (formEnabled) state.rateLimit else "From custom Kora TOML",
                    onValueChange = { if (formEnabled) state.rateLimit = it },
                    enabled = formEnabled,
                    label = { Text("Request limit (calls/sec)") },
                    suffix = { if (formEnabled) Text("/sec") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    supportingText = {
                        Text("Caps incoming Kora fee quotes and signing requests per second.")
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_shield),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp).padding(top = 2.dp)
                        )
                        Text(
                            text = if (formEnabled) {
                                "Standard policy blocks clients from transferring SOL or tokens out of your operator wallet."
                            } else {
                                "Custom Kora TOML controls signing permissions, pricing, and spending limits."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Card 3: Network & RPC
        item(key = "network") {
            SettingsCard(
                title = "Network & RPC",
                badge = {
                    val isManaged = state.isManagedRpcSelected()
                    Surface(
                        shape = CircleShape,
                        color = if (isManaged) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (isManaged) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    ) {
                        Text(
                            text = if (isManaged) "Managed RPC" else "Custom RPC",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            ) {
                OutlinedTextField(
                    value = state.rpcInput,
                    onValueChange = { state.rpcInput = it },
                    label = { Text("Solana HTTPS RPC URL") },
                    placeholder = { Text("https://mainnet.example.com") },
                    singleLine = true,
                    visualTransformation = if (showRpcUrl) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        autoCorrectEnabled = false
                    ),
                    trailingIcon = {
                        IconButton(onClick = { showRpcUrl = !showRpcUrl }) {
                            Icon(
                                painter = painterResource(if (showRpcUrl) R.drawable.ms_visibility_off else R.drawable.ms_visibility),
                                contentDescription = if (showRpcUrl) "Hide RPC URL" else "Show RPC URL"
                            )
                        }
                    },
                    supportingText = {
                        Text(
                            if (state.isOfficialRelease) {
                                "Managed RPC is included for official releases on verified Seekers, or enter any HTTPS mainnet RPC."
                            } else {
                                "Community builds require your own HTTPS Solana mainnet RPC endpoint."
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (state.isOfficialRelease && !state.isManagedRpcSelected()) {
                    AssistChip(
                        onClick = callbacks::onResetManagedRpc,
                        label = { Text("Reset to Managed RPC") },
                        colors = AssistChipDefaults.assistChipColors(
                            leadingIconContentColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }

                if (!state.isOfficialRelease && state.isManagedRpcSelected()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = npn.warningContainer,
                        contentColor = npn.onWarningContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_warning),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Enter your own HTTPS mainnet RPC URL before starting.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Price feed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "price.neiropay.app",
                            style = MaterialTheme.typography.labelMedium.mono(),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                OutlinedButton(
                    onClick = callbacks::onVerifyMainnet,
                    enabled = state.verifyMainnetResult.status != DiagStatus.Running,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.verifyMainnetResult.status == DiagStatus.Running) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Verifying mainnet…")
                    } else {
                        Icon(
                            painter = painterResource(R.drawable.ms_bolt),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Verify mainnet & NEIRO mint")
                    }
                }

                if (state.verifyMainnetResult.detail.isNotBlank()) {
                    DiagResultBanner(result = state.verifyMainnetResult)
                }
            }
        }

        // Card 4: Diagnostics
        item(key = "diagnostics") {
            SettingsCard(title = "Diagnostics") {
                DiagnosticRow(
                    title = "Check Solana RPC",
                    subtitle = if (state.operatorRunningForProbe) "Request live blockhash through Kora" else "Start operator to probe local Kora",
                    result = state.diagRpc,
                    enabled = state.operatorRunningForProbe && state.diagRpc.status != DiagStatus.Running,
                    onClick = callbacks::onCheckRpc
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DiagnosticRow(
                    title = "Check NEIRO price",
                    subtitle = "Query price.neiropay.app oracle",
                    result = state.diagPrice,
                    enabled = state.diagPrice.status != DiagStatus.Running,
                    onClick = callbacks::onCheckPrice
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DiagnosticRow(
                    title = "Test NEIRO fee quote",
                    subtitle = if (state.operatorRunningForProbe) "Simulate read-only fee estimate" else "Start operator to test live quotes",
                    result = state.diagQuote,
                    enabled = state.operatorRunningForProbe && state.diagQuote.status != DiagStatus.Running,
                    onClick = callbacks::onTestFeeQuote
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DiagnosticRow(
                    title = "Test mainnet & hardware signer",
                    subtitle = "Verify mainnet genesis + Ed25519 Keystore sign",
                    result = state.diagDevice,
                    enabled = state.diagDevice.status != DiagStatus.Running,
                    onClick = callbacks::onTestDevice
                )
            }
        }

        // Card 5: Advanced & Background
        item(key = "advanced") {
            SettingsCard(title = "Advanced & background") {
                Text(
                    text = "Starting the operator keeps it active in the background and resumes after reboot and first unlock. Stopping clears the restart session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SettingsActionRow(
                    title = "Background battery settings",
                    subtitle = "Exempt NPN Kora from battery restrictions",
                    icon = R.drawable.ms_bolt,
                    onClick = callbacks::onOpenBatterySettings
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingsActionRow(
                    title = "Copy AI operator brief",
                    subtitle = "Copy current policy prompt for your AI assistant",
                    icon = R.drawable.ms_content_copy,
                    onClick = callbacks::onCopyAiBrief
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingsActionRow(
                    title = "Edit full Kora TOML",
                    subtitle = if (formEnabled) "Customize raw Kora 3.0 configuration" else "Editing custom TOML override",
                    icon = R.drawable.ms_code,
                    onClick = callbacks::onOpenTomlEditor
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                SettingsActionRow(
                    title = "Load Bunny preset",
                    subtitle = "Broad program policy · 0.25 SOL allowance",
                    icon = R.drawable.ms_receipt_long,
                    onClick = { state.bunnyConfirmOpen = true }
                )
            }
        }

        // Primary CTA: Apply & restart
        item(key = "apply-cta") {
            Button(
                onClick = callbacks::onApplySettings,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
            ) {
                Text(
                    text = if (state.isActive) "Apply & restart" else "Apply settings",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    badge: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                if (badge != null) badge()
            }
            content()
        }
    }
}

@Composable
private fun DiagnosticRow(
    title: String,
    subtitle: String,
    result: DiagResult,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val npn = LocalNpnColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled || result.status != DiagStatus.Idle) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            when (result.status) {
                DiagStatus.Running -> CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
                DiagStatus.Pass -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (result.latencyMs >= 0) {
                        Surface(shape = CircleShape, color = npn.successContainer, contentColor = npn.onSuccessContainer) {
                            Text(
                                text = "${result.latencyMs} ms",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ms_check),
                        contentDescription = "Passed",
                        tint = npn.successText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DiagStatus.Fail -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (result.latencyMs >= 0) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        ) {
                            Text(
                                text = "${result.latencyMs} ms",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Icon(
                        painter = painterResource(R.drawable.ms_close),
                        contentDescription = "Failed",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
                DiagStatus.Idle -> Icon(
                    painter = painterResource(R.drawable.ms_chevron_right),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (result.detail.isNotBlank()) {
            DiagResultBanner(result = result)
        }
    }
}

@Composable
private fun DiagResultBanner(result: DiagResult) {
    val npn = LocalNpnColors.current
    val bg = when (result.status) {
        DiagStatus.Pass -> npn.successContainer
        DiagStatus.Fail -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when (result.status) {
        DiagStatus.Pass -> npn.onSuccessContainer
        DiagStatus.Fail -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(12.dp), color = bg, contentColor = fg) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(
                    text = result.detail,
                    style = MaterialTheme.typography.bodySmall.tabular()
                )
            }
            if (result.latencyMs >= 0 && result.status != DiagStatus.Running) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${result.latencyMs} ms",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    icon: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            painter = painterResource(R.drawable.ms_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun TomlEditorDialog(
    initialDraft: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
    onResetToForm: () -> Unit
) {
    var draft by remember(initialDraft) { mutableStateOf(initialDraft) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kora configuration (TOML)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste Kora TOML from your agent or edit directly. Review fee-payer permissions before applying.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = MaterialTheme.typography.bodySmall.mono(),
                    minLines = 8,
                    maxLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onResetToForm) { Text("Use form") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(draft) }) { Text("Use TOML") }
        }
    )
}
