package com.neiropay.seeker

import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal enum class DiagStatus { Idle, Running, Pass, Fail }

internal data class DiagResult(
    val status: DiagStatus = DiagStatus.Idle,
    val detail: String = "",
    val latencyMs: Long = -1L
)

internal data class CustomerFees(val mode: String, val margin: String, val fixed: String, val strict: Boolean)
internal data class OperatorLimits(val cap: String, val rate: String)

internal class MainScreenState {
    var selectedTab by mutableIntStateOf(0)
    var focusRpcNonce by mutableIntStateOf(0)
    var focusRelayNonce by mutableIntStateOf(0)
    var relayNeedsSetup by mutableStateOf(false)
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
    var savedRpcUrl by mutableStateOf("")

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
    var listingStatusText by mutableStateOf("Not listed yet")
    var listingBadge by mutableStateOf("Not listed")
    var showReceiptButton by mutableStateOf(false)
    var receiptButtonLabel by mutableStateOf("Receipt")
    var canLeave by mutableStateOf(false)

    // Settings form
    var priceMode by mutableStateOf("margin")
    var marginPercent by mutableStateOf("50")
    var fixedNeiro by mutableStateOf("1")
    var strictFee by mutableStateOf(true)
    var capSol by mutableStateOf("0.0001")
    var rateLimit by mutableStateOf("10")
    fun feeInputs() = CustomerFees(priceMode, marginPercent, fixedNeiro, strictFee)
    fun limitInputs() = OperatorLimits(capSol, rateLimit)
    var savedFees by mutableStateOf(feeInputs())
    var savedLimits by mutableStateOf(limitInputs())

    var relayInput by mutableStateOf(Relay.DEFAULT_ORIGIN)
    var relayChoice by mutableStateOf(RelayChoice.Npn)
    var appliedRelayChoice by mutableStateOf(RelayChoice.Npn)
    var appliedRelayOrigin by mutableStateOf(Relay.DEFAULT_ORIGIN)
    var reconnectCheckedRelay by mutableStateOf(false)
    var relayConnected by mutableStateOf(false)
    var customRelayDraft by mutableStateOf("")
    var checkedCustomOrigin by mutableStateOf("")
    var customSharedRoutes = true
    var customRelayWallet = ""
    var checkingRelay by mutableStateOf(false)
    var relayCheckMessage by mutableStateOf("")
    var relayCheckError by mutableStateOf(false)
    var legacyPersonalOrigin by mutableStateOf("")
    var relayEdit = 0

    fun selectRelay(choice: RelayChoice) {
        if (choice != relayChoice) {
            relayEdit++
            reconnectCheckedRelay = false
            checkingRelay = false
            relayCheckMessage = ""
            relayCheckError = false
        }
        relayChoice = choice
        relayInput = when (choice) {
            RelayChoice.Npn -> Relay.DEFAULT_ORIGIN
            RelayChoice.Cloudflare -> approvedRelay
            RelayChoice.Custom -> checkedCustomOrigin.takeIf { it == customRelayDraft.trim() }.orEmpty()
        }
    }

    fun editCustomRelay(value: String) {
        reconnectCheckedRelay = false
        relayEdit++
        checkingRelay = false
        customRelayDraft = value
        relayInput = checkedCustomOrigin.takeIf { it == value.trim() }.orEmpty()
        relayCheckError = false
        relayCheckMessage = ""
    }

    var unverifiedRelay by mutableStateOf("")
    var hasPersonalSetup by mutableStateOf(false)
    var approvedRelay by mutableStateOf("")
    var rpcInput by mutableStateOf("")
    var customToml by mutableStateOf("")

    // Dialogs
    var tomlEditorOpen by mutableStateOf(false)
    var tomlDraft by mutableStateOf("")
    var bunnyConfirmOpen by mutableStateOf(false)

    // Activity & Analytics
    var analyticsSnapshot by mutableStateOf<Earnings.AnalyticsSnapshot?>(null)
    var refreshingActivity by mutableStateOf(false)

    // Diagnostics
    var diagRpc by mutableStateOf(DiagResult())
    var feedProvider by mutableStateOf(PriceFeed.NPN)
    var feedKey by mutableStateOf("")
    var hasJupiterKey by mutableStateOf(false)
    var keyResult by mutableStateOf(DiagResult())
    var diagPrice by mutableStateOf(DiagResult())
    var diagQuote by mutableStateOf(DiagResult())
    var diagDevice by mutableStateOf(DiagResult())
    var verifyMainnetResult by mutableStateOf(DiagResult())

    fun postSnackbar(msg: String) {
        if (msg.isBlank()) return
        snackbarMessage = msg
        snackbarNonce++
    }

    fun pricingBadge(): String {
        if (customToml.isNotBlank()) return "Custom"
        return when (savedFees.mode) {
            "free" -> "Free"
            "fixed" -> "${savedFees.fixed.ifBlank { "1" }} NEIRO"
            else -> "${savedFees.margin.ifBlank { "50" }}% markup"
        }
    }

}

internal interface MainScreenCallbacks {
    fun onStartNode()
    fun onStopNode()
    fun onSetupAction()
    fun onManageWallets()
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
    fun onSelectPriceFeed(provider: String)
    fun onSaveJupiterKey()
    fun onDeleteJupiterKey()
    fun onVerifyJupiterKey()
    fun onCheckPrice()
    fun onTestFeeQuote()
    fun onTestDevice()
    fun onRemovePersonalRelay()
    fun onConfirmRelay()
    fun onCancelRelay()
    fun onVerifyRelay()
    fun onOpenWorkerUpgrade()
    fun onOpenCloudflare()
    fun onOpenBatterySettings()
    fun onOpenTomlEditor()
    fun onApplyToml(toml: String)
    fun onResetTomlToForm()
    fun onConfirmBunnyPreset()
    fun onSavePricing()
    fun onSaveLimits()
    fun onTabSelected(index: Int)
    fun onRefreshActivity()
    fun onOpenTx(signature: String)
    fun onCopySignature(signature: String)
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

private fun stripUnit(display: String, unit: String): String {
    val suffix = " $unit"
    return if (display.endsWith(suffix)) display.removeSuffix(suffix) else display
}

internal fun Modifier.npnHeroBackdrop(npn: NpnExtendedColors): Modifier = this
    .background(
        brush = Brush.linearGradient(
            colors = listOf(npn.heroStart, npn.heroMid, npn.heroEnd)
        )
    )
    .drawBehind {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(npn.heroGlowPrimary, Color.Transparent),
                center = Offset(size.width * 0.92f, size.height * 0.08f),
                radius = size.width * 0.65f
            ),
            radius = size.width * 0.65f,
            center = Offset(size.width * 0.92f, size.height * 0.08f)
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(npn.heroGlowSecondary, Color.Transparent),
                center = Offset(size.width * 0.08f, size.height * 0.95f),
                radius = size.width * 0.55f
            ),
            radius = size.width * 0.55f,
            center = Offset(size.width * 0.08f, size.height * 0.95f)
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreenRoot(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    val settingsListState = rememberLazyListState()
    val context = LocalContext.current
    val updates = remember { AppUpdates(context.applicationContext) }
    val updateScope = rememberCoroutineScope()
    val installAccess = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) {
        if (context.packageManager.canRequestPackageInstalls()) {
            updateScope.launch { updates.install(context) }
        } else {
            updates.error = "Allow NPN Kora to install updates to continue."
        }
    }
    val startUpdate: () -> Unit = {
        if (context.packageManager.canRequestPackageInstalls()) {
            updateScope.launch { updates.install(context) }
        } else {
            try {
                installAccess.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${context.packageName}")))
            } catch (_: android.content.ActivityNotFoundException) {
                updates.error = "Open Android settings and allow NPN Kora to install updates."
            }
        }
    }
    if (updates.downloading) {
        AlertDialog(onDismissRequest = {}, title = { Text("Updating NPN Kora") },
            text = { Text("Downloading version ${updates.latest} · ${updates.percent}%") }, confirmButton = {})
    }
    LaunchedEffect(updates.error) {
        if (updates.error.isNotEmpty()) snackbarHostState.showSnackbar(updates.error, duration = SnackbarDuration.Short)
    }
    LaunchedEffect(updates) {
        updates.check(false)
        if (updates.available) {
            val response = snackbarHostState.showSnackbar("NPN Kora ${updates.latest} is available", "Update")
            if (response == androidx.compose.material3.SnackbarResult.ActionPerformed) startUpdate()
        }
    }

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
            state.selectedTab = 3
            callbacks.onTabSelected(3)
            delay(80)
            settingsListState.animateScrollToItem(1) // The RPC card follows Your listing.
        }
    }

    LaunchedEffect(state.focusRelayNonce) {
        if (state.focusRelayNonce > 0) {
            state.selectedTab = 3
            callbacks.onTabSelected(3)
            settingsListState.animateScrollToItem(3)
        }
    }

    val appBarScroll = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(appBarScroll.nestedScrollConnection)
            .imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                scrollBehavior = appBarScroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                title = {
                    AnimatedContent(
                        targetState = state.selectedTab,
                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                        label = "topbar-title"
                    ) { tab ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (tab == 0) {
                                Image(
                                    painterResource(R.drawable.neiro_coin),
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp).clip(CircleShape)
                                )
                            }
                            Text(
                                listOf("NPN Kora", "Activity", "Wallet", "Settings")[tab] + if (BuildConfig.DEBUG) " · Test" else "",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(18.dp),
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
                        Triple("Activity", R.drawable.ms_bar_chart, R.drawable.ms_bar_chart_fill1),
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
                                    callbacks.onTabSelected(index)
                                }
                            },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface
                            ),
                            icon = {
                                Icon(
                                    painter = painterResource(if (selected) filled else outlined),
                                    contentDescription = label
                                )
                            },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }
        }
    ) { insets ->
        AnimatedContent(
            targetState = state.selectedTab,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
            modifier = Modifier
                .fillMaxSize()
                .padding(insets),
            label = "main-tabs"
        ) { tab ->
            when (tab) {
                0 -> NodeTab(
                    state = state,
                    callbacks = callbacks,
                    onOpenWallet = {
                        state.selectedTab = 2
                        callbacks.onTabSelected(2)
                    },
                    onOpenActivity = {
                        state.selectedTab = 1
                        callbacks.onTabSelected(1)
                    },
                    onJumpToNetworkSettings = { state.focusRpcNonce++ }
                )
                1 -> ActivityTab(state = state, callbacks = callbacks)
                2 -> WalletTab(state = state, callbacks = callbacks)
                else -> SettingsTab(
                    state = state,
                    callbacks = callbacks,
                    updates = updates,
                    startUpdate = startUpdate,
                    listState = settingsListState
                )
            }
        }
    }

    if (state.tomlEditorOpen) {
        TomlEditorDialog(
            initialDraft = state.tomlDraft,
            running = state.isActive,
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
            title = { Text("Review NPN preset?") },
            text = {
                Text(
                    "The NPN preset uses a 50% markup and caps sponsorship at 0.25 SOL per transaction."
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun NodeTab(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    onOpenWallet: () -> Unit,
    onOpenActivity: () -> Unit,
    onJumpToNetworkSettings: () -> Unit
) {
    val npn = LocalNpnColors.current
    PullToRefreshBox(
        isRefreshing = state.refreshingBalances,
        onRefresh = callbacks::onRefreshBalances,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = listOfNotNull("Solana mainnet", state.pricingBadge(), "Community build".takeIf { state.isCustomPackage }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            OperatorPowerButton(state, callbacks)
            Text(
                text = state.statusHeadline,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
            )
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var truncated by remember(state.statusSubtitle) { mutableStateOf(false) }
                var showDetail by remember { mutableStateOf(false) }
                Text(
                    text = state.statusSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = if (state.setupActionLabel.isEmpty()) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.weight(1f).clickable(enabled = truncated) { showDetail = true },
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { truncated = it.hasVisualOverflow }
                )
                if (showDetail) {
                    AlertDialog(
                        onDismissRequest = { showDetail = false },
                        title = { Text(state.statusHeadline) },
                        text = { Text(state.statusSubtitle) },
                        confirmButton = { TextButton(onClick = { showDetail = false }) { Text("Close") } }
                    )
                }
                if (state.setupActionLabel.isNotEmpty()) {
                    FilledTonalButton(
                        onClick = { if (state.relayNeedsSetup) state.focusRelayNonce++ else callbacks.onSetupAction() },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) { Text(state.setupActionLabel, maxLines = 1, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }

        // Provider setup
        AnimatedVisibility(visible = state.savedRpcUrl.isBlank()) {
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
                            text = "Connect to Solana",
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                    Text(
                        text = "Add a Solana mainnet RPC from your provider to start your operator.",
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
                        Text("Set RPC")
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

        // 3. Perfectly Equal 2-Column Expressive KPI Tiles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ExpressiveKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                containerColor = npn.solTileContainer,
                badgeContent = {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(npn.solIconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ms_bolt),
                            contentDescription = null,
                            tint = npn.solIconFg,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                },
                unitPill = "SOL",
                unitBg = npn.solIconBg,
                unitFg = npn.solIconFg,
                value = stripUnit(state.solBalance, "SOL"),
                label = "Operator SOL",
                onClick = onOpenWallet
            )

            ExpressiveKpiTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                containerColor = npn.neiroTileContainer,
                badgeContent = {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(npn.neiroIconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.neiro_coin),
                            contentDescription = null,
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                        )
                    }
                },
                unitPill = "NEIRO",
                unitBg = npn.neiroIconBg,
                unitFg = npn.neiroIconFg,
                value = stripUnit(state.neiroWithdrawable, "NEIRO"),
                label = "NEIRO available",
                onClick = onOpenWallet
            )
        }

        NodeActivitySummary(state, onOpenActivity)

        if (state.walletCreated) {
            QuickActionsRow(
                walletCreated = state.walletCreated,
                onFund = callbacks::onFundSol,
                onWithdraw = callbacks::onWithdraw,
                onSwap = callbacks::onOpenSwap,
                onReceive = callbacks::onOpenDepositQr
            )
        }

        Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun OperatorPowerButton(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val dark = LocalNpnColors.current.isDark
    val ink = if (dark) Color(0xFFE6E6E6) else Color(0xFF262626)
    val paper = if (dark) Color(0xFF292929) else Color(0xFFEEEEEE)
    val enabled = if (state.isActive) state.stopEnabled else state.startEnabled
    Box(modifier = Modifier.size(124.dp), contentAlignment = Alignment.Center) {
        FilledIconToggleButton(
            checked = state.isActive,
            onCheckedChange = { on -> if (on) callbacks.onStartNode() else callbacks.onStopNode() },
            modifier = Modifier.size(112.dp),
            enabled = enabled,
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconToggleButtonColors(
                containerColor = paper, contentColor = ink,
                checkedContainerColor = ink, checkedContentColor = paper,
                disabledContainerColor = paper, disabledContentColor = ink.copy(alpha = 0.38f)
            )
        ) {
            Icon(
                painter = painterResource(R.drawable.ms_power_settings_new),
                contentDescription = if (state.isActive) "Stop operator" else "Start operator",
                modifier = Modifier.size(52.dp)
            )
        }
        if (state.isTransitioning) {
            CircularProgressIndicator(modifier = Modifier.size(122.dp), color = ink, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun NodeActivitySummary(state: MainScreenState, onOpenActivity: () -> Unit) {
    val snapshot = state.analyticsSnapshot
    val latestQuote = snapshot?.quotes?.firstOrNull()
    val latestPayment = snapshot?.payments?.firstOrNull()
    val waiting = snapshot == null && state.payerAddress.isNotBlank()
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Recent activity", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                TextButton(onClick = onOpenActivity) { Text("View activity") }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Fees earned", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state.neiroEarned, style = MaterialTheme.typography.titleSmall.tabular())
            }
            HorizontalDivider()
            LatestActivityRow(
                "Latest quote", latestQuote,
                latestQuote?.let { if (it.feeNeiro.isNotBlank()) "${it.feeNeiro} NEIRO quoted" else "${TransferQuote.units(it.feeLamports, 9)} SOL quoted" },
                if (waiting) "Loading…" else "No quotes yet"
            )
            HorizontalDivider()
            LatestActivityRow(
                "Latest payment", latestPayment,
                latestPayment?.let { if (it.status == "finalized") "${it.feeNeiro} NEIRO earned" else it.status.replaceFirstChar { c -> c.uppercase() } },
                if (waiting) "Loading…" else "No payments yet"
            )
        }
    }
}

@Composable
private fun LatestActivityRow(label: String, row: Earnings.EventRow?, amount: String?, empty: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (row != null) Text(relativeTime(row.timestampMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(row?.purpose?.ifBlank { amount.orEmpty() } ?: empty, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (!amount.isNullOrEmpty() && !row?.purpose.isNullOrBlank()) {
            Text(amount, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NetworkListing(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    var copiedUrl by remember(state.listingUrl) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Your listing",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() }
                )
                ListingStatusChip(badge = state.listingBadge)
            }

            if (state.showListingUrl && state.listingUrl.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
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
                        Surface(
                            onClick = {
                                callbacks.onCopyUrl()
                                copiedUrl = true
                                scope.launch {
                                    delay(2000)
                                    copiedUrl = false
                                }
                            },
                            shape = CircleShape,
                            color = if (copiedUrl) npn.successContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(if (copiedUrl) R.drawable.ms_check else R.drawable.ms_content_copy),
                                    contentDescription = if (copiedUrl) "Copied URL" else "Copy URL",
                                    tint = if (copiedUrl) npn.successText else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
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
                        FilledTonalButton(
                            onClick = callbacks::onOpenReceipt,
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_receipt_long),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = state.receiptButtonLabel,
                                maxLines = 1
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
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_logout),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Leave network")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveKpiTile(
    modifier: Modifier,
    containerColor: Color,
    badgeContent: @Composable () -> Unit,
    unitPill: String,
    unitBg: Color,
    unitFg: Color,
    value: String,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        onClick = onClick,
        shape = RoundedCornerShape(26.dp),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                badgeContent()
                Surface(
                    shape = CircleShape,
                    color = unitBg,
                    contentColor = unitFg
                ) {
                    Text(
                        text = unitPill,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge.tabular().copy(
                        fontSize = if (value.length > 10) 18.sp else 21.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun QuickActionsRow(
    walletCreated: Boolean,
    onFund: () -> Unit,
    onWithdraw: () -> Unit,
    onSwap: () -> Unit,
    onReceive: () -> Unit
) {
    val npn = LocalNpnColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = if (walletCreated) "Fund" else "Start",
            icon = R.drawable.ms_south_west,
            wellBg = npn.solIconBg,
            wellFg = npn.solIconFg,
            enabled = true,
            onClick = onFund
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = "Withdraw",
            icon = R.drawable.ms_north_east,
            wellBg = npn.withdrawWellBg,
            wellFg = npn.withdrawWellFg,
            enabled = walletCreated,
            onClick = onWithdraw
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = "Swap",
            icon = R.drawable.ms_swap_horiz,
            wellBg = npn.swapWellBg,
            wellFg = npn.swapWellFg,
            enabled = walletCreated,
            onClick = onSwap
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = "Receive",
            icon = R.drawable.ms_qr_code,
            wellBg = MaterialTheme.colorScheme.secondaryContainer,
            wellFg = MaterialTheme.colorScheme.onSecondaryContainer,
            enabled = walletCreated,
            onClick = onReceive
        )
    }
}

@Composable
private fun QuickActionSquircle(
    modifier: Modifier,
    label: String,
    icon: Int,
    wellBg: Color,
    wellFg: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (enabled) wellBg else MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = label,
                    tint = if (enabled) wellFg else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(21.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                maxLines = 1
            )
        }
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
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WalletTab(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    val scope = rememberCoroutineScope()
    var copiedAddr by remember { mutableStateOf(false) }

    PullToRefreshBox(
        isRefreshing = state.refreshingBalances,
        onRefresh = callbacks::onRefreshBalances,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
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
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Surface(onClick = callbacks::onManageWallets, shape = MaterialTheme.shapes.medium,
                    color = Color.Transparent, contentColor = npn.onHeroContainer) {
                    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(painterResource(R.drawable.ms_account_balance_wallet), null, modifier = Modifier.size(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Operator wallet", style = MaterialTheme.typography.titleLarge)
                            Text("Manage wallets", style = MaterialTheme.typography.labelLarge, color = npn.heroAccent)
                        }
                        Icon(painterResource(R.drawable.ms_chevron_right), null)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "SOL BALANCE",
                            style = MaterialTheme.typography.labelSmall,
                            color = npn.heroSubtext
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stripUnit(state.solBalance, "SOL"),
                                style = MaterialTheme.typography.headlineLarge.tabular(),
                                color = npn.onHeroContainer,
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                text = "SOL",
                                style = MaterialTheme.typography.titleSmall,
                                color = npn.heroSubtext,
                                modifier = Modifier.alignByBaseline()
                            )
                        }
                    }

                    HorizontalDivider(color = npn.heroGlassBorder)

                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "NEIRO AVAILABLE",
                            style = MaterialTheme.typography.labelSmall,
                            color = npn.heroSubtext
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stripUnit(state.neiroWithdrawable, "NEIRO"),
                                style = MaterialTheme.typography.headlineMedium.tabular(),
                                color = npn.heroAccent,
                                modifier = Modifier.alignByBaseline()
                            )
                            Text(
                                text = "NEIRO",
                                style = MaterialTheme.typography.titleSmall,
                                color = npn.heroAccent.copy(alpha = 0.85f),
                                modifier = Modifier.alignByBaseline()
                            )
                        }
                    }
                }

                if (state.payerAddress.isNotBlank()) {
                    Surface(
                        onClick = {
                            callbacks.onCopyAddress()
                            copiedAddr = true
                            scope.launch {
                                delay(2000)
                                copiedAddr = false
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        color = Color.Black.copy(alpha = 0.24f),
                        contentColor = npn.onHeroContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = state.payerAddress,
                                style = MaterialTheme.typography.bodySmall.mono(),
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                painter = painterResource(if (copiedAddr) R.drawable.ms_check else R.drawable.ms_content_copy),
                                contentDescription = if (copiedAddr) "Copied" else "Copy address",
                                tint = npn.heroAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Open Manage wallets to create, restore or choose a wallet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = npn.heroSubtext
                    )
                }
            }
        }

        // 2. 4-Action Quick Bar (Fund / Withdraw / Swap / Receive QR)
        QuickActionsRow(
            walletCreated = state.walletCreated,
            onFund = callbacks::onFundSol,
            onWithdraw = callbacks::onWithdraw,
            onSwap = callbacks::onOpenSwap,
            onReceive = callbacks::onOpenDepositQr
        )

        Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun SettingsTab(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    listState: androidx.compose.foundation.lazy.LazyListState,
    updates: AppUpdates,
    startUpdate: () -> Unit
) {
    val npn = LocalNpnColors.current
    var showRpcUrl by remember { mutableStateOf(false) }
    var keySheet by rememberSaveable { mutableStateOf<JupiterKeySheetMode?>(null) }
    val formEnabled = state.customToml.isBlank()

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "network-listing") {
            NetworkListing(state, callbacks)
        }

        item(key = "network") {
            ExpressiveSettingsGroup(
                title = "Solana mainnet RPC",
                icon = R.drawable.ms_dns,
                iconBg = npn.withdrawWellBg,
                iconFg = npn.withdrawWellFg
            ) {
                OutlinedTextField(
                    value = state.rpcInput,
                    onValueChange = { state.rpcInput = it; state.verifyMainnetResult = DiagResult() },
                    label = { Text("Provider HTTPS URL") },
                    supportingText = { Text("Choose a mainnet endpoint that supports account reads, simulation and sending transactions. Standard WebSockets speed up confirmation.") },
                    placeholder = { Text("https://mainnet.example.com") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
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
                    modifier = Modifier.fillMaxWidth()
                )

                val changed = state.rpcInput.trim() != state.savedRpcUrl
                val verifying = state.verifyMainnetResult.status == DiagStatus.Running
                SettingsButton(
                    label = when {
                        verifying -> "Checking mainnet…"
                        changed && state.isActive -> "Save RPC & restart"
                        changed -> "Verify and save RPC"
                        else -> "Verify RPC"
                    },
                    primary = changed,
                    enabled = state.rpcInput.isNotBlank() && !verifying,
                    onClick = callbacks::onVerifyMainnet
                )

                if (state.verifyMainnetResult.detail.isNotBlank()) {
                    DiagResultBanner(result = state.verifyMainnetResult)
                }
            }
        }

        item(key = "price-feed") {
            ExpressiveSettingsGroup(title = "Price feed", icon = R.drawable.ms_bar_chart,
                iconBg = npn.swapWellBg, iconFg = npn.swapWellFg) {
                PriceFeedControls(state, callbacks, onOpenKey = { keySheet = it })
            }
        }

        item(key = "public-relay") {
            ExpressiveSettingsGroup(title = "Public relay", icon = R.drawable.ms_dns,
                iconBg = npn.withdrawWellBg, iconFg = npn.withdrawWellFg) {
                RelaySettings(state, callbacks)
            }
        }

        // Optional Custom TOML active banner
        if (!formEnabled) {
            item(key = "custom-toml-banner") {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Custom Kora TOML active",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Controlled by custom TOML.",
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
                            ) { Text(if (state.isActive) "Use form & restart" else "Use form") }
                        }
                    }
                }
            }
        }

        // Card 1: Customer Pricing
        item(key = "pricing") {
            ExpressiveSettingsGroup(
                title = "Customer pricing",
                icon = R.drawable.ms_swap_horiz,
                iconBg = npn.neiroIconBg,
                iconFg = npn.neiroIconFg
            ) {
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
                                OutlinedTextField(
                                    value = state.marginPercent,
                                    onValueChange = { state.marginPercent = it },
                                    enabled = formEnabled,
                                    label = { Text("Markup (%)") },
                                    suffix = { Text("%") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            "fixed" -> {
                                OutlinedTextField(
                                    value = state.fixedNeiro,
                                    onValueChange = { state.fixedNeiro = it },
                                    enabled = formEnabled,
                                    label = { Text("Customer fee") },
                                    suffix = { Text("NEIRO") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable(enabled = formEnabled) { state.strictFee = !state.strictFee }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Require fee ≥ cost",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                                    )
                                    Switch(
                                        checked = state.strictFee,
                                        onCheckedChange = { state.strictFee = it },
                                        enabled = formEnabled
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = "Free for users.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (formEnabled) {
                    SettingsButton(
                        label = if (state.isActive) "Save pricing & restart" else "Save pricing",
                        primary = true,
                        enabled = state.feeInputs() != state.savedFees,
                        onClick = callbacks::onSavePricing
                    )
                }
            }
        }

        // Card 2: Signing Limits
        item(key = "policy") {
            ExpressiveSettingsGroup(
                title = "Limits",
                icon = R.drawable.ms_bolt,
                iconBg = npn.solIconBg,
                iconFg = npn.solIconFg
            ) {
                OutlinedTextField(
                    value = state.capSol,
                    onValueChange = { state.capSol = it },
                    enabled = formEnabled,
                    label = { Text("Max fee (SOL)") },
                    suffix = { Text("SOL") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = if (formEnabled) state.rateLimit else "From custom TOML",
                    onValueChange = { if (formEnabled) state.rateLimit = it },
                    enabled = formEnabled,
                    label = { Text("Rate limit") },
                    suffix = { if (formEnabled) Text("/sec") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (formEnabled) {
                    SettingsButton(
                        label = if (state.isActive) "Save limits & restart" else "Save limits",
                        primary = true,
                        enabled = state.limitInputs() != state.savedLimits,
                        onClick = callbacks::onSaveLimits
                    )
                }
            }
        }

        item(key = "diagnostics") {
            ExpressiveSettingsGroup(
                title = "Diagnostics",
                icon = R.drawable.ms_bolt,
                iconBg = npn.swapWellBg,
                iconFg = npn.swapWellFg
            ) {
                DiagnosticRow(
                    title = "Check RPC",
                    subtitle = if (state.operatorRunningForProbe) "Blockhash via Kora" else "Node offline",
                    result = state.diagRpc,
                    enabled = state.operatorRunningForProbe && state.diagRpc.status != DiagStatus.Running,
                    onClick = callbacks::onCheckRpc
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                DiagnosticRow(
                    title = "Test fee quote",
                    subtitle = if (state.operatorRunningForProbe) "Read-only estimate" else "Node offline",
                    result = state.diagQuote,
                    enabled = state.operatorRunningForProbe && state.diagQuote.status != DiagStatus.Running,
                    onClick = callbacks::onTestFeeQuote
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                DiagnosticRow(
                    title = "Test signer",
                    subtitle = "Mainnet + Ed25519",
                    result = state.diagDevice,
                    enabled = state.diagDevice.status != DiagStatus.Running,
                    onClick = callbacks::onTestDevice
                )
            }
        }

        item(key = "software-update") {
            val scope = rememberCoroutineScope()
            ExpressiveSettingsGroup("Software updates", R.drawable.ms_arrow_downward,
                MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer) {
                Text("NPN Kora ${BuildConfig.VERSION_NAME} · Kora ${BuildConfig.KORA_VERSION}")
                when {
                    !updates.official -> Text("Update through the person who signed this build.")
                    else -> {
                        if (updates.error.isNotEmpty()) Text(updates.error)
                        if (updates.available) {
                            Button(enabled = !updates.downloading, onClick = startUpdate) { Text("Update to ${updates.latest}") }
                        } else {
                            if (updates.latest.isNotEmpty() && updates.error.isEmpty() && !updates.checking) {
                                Text(if (updates.latest == BuildConfig.VERSION_NAME) "You’re up to date."
                                    else "Latest published version: ${updates.latest}. This device has ${BuildConfig.VERSION_NAME}.")
                            }
                            TextButton(enabled = !updates.checking, onClick = { scope.launch { updates.check(true) } }) {
                                Text(if (updates.checking) "Checking…" else "Check for updates")
                            }
                        }
                    }
                }
            }
        }

        // Card 5: Advanced
        item(key = "advanced") {
            ExpressiveSettingsGroup(
                title = "Advanced",
                icon = R.drawable.ms_code,
                iconBg = MaterialTheme.colorScheme.secondaryContainer,
                iconFg = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                SettingsActionRow(
                    title = "Battery",
                    subtitle = "Background execution",
                    icon = R.drawable.ms_bolt,
                    onClick = callbacks::onOpenBatterySettings
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                SettingsActionRow(
                    title = "Edit TOML",
                    subtitle = if (formEnabled) "Raw config" else "Custom active",
                    icon = R.drawable.ms_code,
                    onClick = callbacks::onOpenTomlEditor
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                SettingsActionRow(
                    title = "NPN preset",
                    subtitle = "0.25 SOL cap",
                    icon = R.drawable.ms_receipt_long,
                    onClick = { state.bunnyConfirmOpen = true }
                )
            }
        }

    }

    keySheet?.let { mode ->
        JupiterKeySheet(state, callbacks, mode, onDismiss = { keySheet = null })
    }
}

@Composable
private fun SettingsButton(label: String, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (primary) Button(onClick = onClick, enabled = enabled) { Text(label) }
        else OutlinedButton(onClick = onClick, enabled = enabled) { Text(label) }
    }
}

@Composable
private fun ExpressiveSettingsGroup(
    title: String,
    icon: Int,
    iconBg: Color,
    iconFg: Color,
    badge: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(iconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(icon),
                            contentDescription = null,
                            tint = iconFg,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() }
                    )
                }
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
            .clip(RoundedCornerShape(16.dp))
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
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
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
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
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
    Surface(shape = RoundedCornerShape(14.dp), color = bg, contentColor = fg) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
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
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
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
    running: Boolean,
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
                    text = "Edit raw Kora TOML. Keep RPC credentials in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = MaterialTheme.typography.bodySmall.mono(),
                    minLines = 8,
                    maxLines = 14,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onResetToForm) { Text(if (running) "Use form & restart" else "Use form") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(draft) }, enabled = draft.isNotBlank()) { Text(if (running) "Save & restart" else "Save TOML") }
        }
    )
}
