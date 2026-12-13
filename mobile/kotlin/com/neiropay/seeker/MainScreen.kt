package com.neiropay.seeker

import androidx.compose.ui.res.stringResource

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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.platform.LocalConfiguration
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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
    val walletCreated get() = payerAddress.isNotBlank()
    val needsProvider get() = savedRpcUrl.isBlank() && !isActive
    var manualSelection by mutableStateOf(false)
    val needsWallet get() = !walletCreated && !isActive && !isTransitioning && !isErrorState && startEnabled
    val canCreateAndStart get() = needsWallet && !needsProvider && !manualSelection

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

    fun pricingBadge(custom: String = "Custom", free: String = "Free", markup: String = "${savedFees.margin.ifBlank { "50" }}% markup"): String {
        if (customToml.isNotBlank()) return custom
        return when (savedFees.mode) {
            "free" -> free
            "fixed" -> "${savedFees.fixed.ifBlank { "1" }} NEIRO"
            else -> markup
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
    fun onReviewPreset()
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
    var download by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val install = { download = updateScope.launch { updates.install(context) } }
    val installAccess = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) {
        if (context.packageManager.canRequestPackageInstalls()) {
            install()
        } else {
            updates.error = context.getString(R.string.ui_allow_npn_kora_to_install_updates_to)
        }
    }
    var reviewUpdate by remember { mutableStateOf(false) }
    val startUpdate: () -> Unit = { reviewUpdate = true }
    val continueUpdate: () -> Unit = {
        reviewUpdate = false
        if (context.packageManager.canRequestPackageInstalls()) {
            install()
        } else {
            try {
                installAccess.launch(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:${context.packageName}")))
            } catch (_: android.content.ActivityNotFoundException) {
                updates.error = context.getString(R.string.ui_open_android_settings_and_allow_npn_kora)
            }
        }
    }
    if (reviewUpdate) {
        UpdateWalletReview(updates.latest, onDismiss = { reviewUpdate = false },
            onManage = { reviewUpdate = false; callbacks.onManageWallets() },
            onUpdate = continueUpdate)
    }
    if (updates.downloading) {
        val cancel = { download?.cancel(); Unit }
        AlertDialog(onDismissRequest = cancel, title = { Text(stringResource(R.string.ui_updating_npn_kora)) },
            text = { Text(stringResource(R.string.ui_downloading_version, updates.latest, updates.percent)) },
            confirmButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.ui_cancel)) } })
    }
    LaunchedEffect(updates.error) {
        if (updates.error.isNotEmpty()) snackbarHostState.showSnackbar(updates.error, duration = SnackbarDuration.Short)
    }
    LaunchedEffect(updates) {
        updates.check(false)
        if (updates.available) {
            val response = snackbarHostState.showSnackbar(context.getString(R.string.ui_npn_kora_is_available, updates.latest), context.getString(R.string.ui_update))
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
                                listOf("NPN Kora", stringResource(R.string.ui_activity), stringResource(R.string.ui_wallet), stringResource(R.string.ui_settings))[tab] + if (BuildConfig.DEBUG) " · Test" else "",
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
                        Triple(stringResource(R.string.ui_node), R.drawable.ms_dns, R.drawable.ms_dns_fill1),
                        Triple(stringResource(R.string.ui_activity), R.drawable.ms_bar_chart, R.drawable.ms_bar_chart_fill1),
                        Triple(stringResource(R.string.ui_wallet), R.drawable.ms_account_balance_wallet, R.drawable.ms_account_balance_wallet_fill1),
                        Triple(stringResource(R.string.ui_settings), R.drawable.ms_settings, R.drawable.ms_settings_fill1)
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
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium) }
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

}

@Composable
private fun RpcSetup(state: MainScreenState, callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    val focus = LocalFocusManager.current
    var showRpcUrl by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    val result = state.verifyMainnetResult
    val verifying = result.status == DiagStatus.Running
    val changed = state.savedRpcUrl.isBlank() || state.rpcInput.trim() != state.savedRpcUrl
    ExpressiveSettingsGroup(stringResource(R.string.ui_solana_mainnet), R.drawable.ms_dns, npn.withdrawWellBg, npn.withdrawWellFg) {
        OutlinedTextField(
            value = state.rpcInput,
            onValueChange = { state.rpcInput = it; state.verifyMainnetResult = DiagResult() },
            label = { Text(stringResource(R.string.ui_rpc_url)) },
            isError = result.status == DiagStatus.Fail,
            supportingText = {
                Text(result.detail.ifBlank { stringResource(R.string.ui_paste_your_private_https_link) },
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            },
            placeholder = { Text("https://…") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            visualTransformation = if (showRpcUrl) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = {
                IconButton(onClick = { showRpcUrl = !showRpcUrl }) {
                    Icon(
                        painter = painterResource(if (showRpcUrl) R.drawable.ms_visibility_off else R.drawable.ms_visibility),
                        contentDescription = if (showRpcUrl) stringResource(R.string.ui_hide_rpc_url) else stringResource(R.string.ui_show_rpc_url)
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = { help = true }) { Text(stringResource(R.string.ui_get_a_url)) }
            val verify = {
                focus.clearFocus()
                showRpcUrl = false
                callbacks.onVerifyMainnet()
            }
            val enabled = state.rpcInput.isNotBlank() && !verifying
            if (changed) {
                Button(enabled = enabled, onClick = verify) {
                    Text(if (state.isActive) stringResource(R.string.ui_save_restart) else stringResource(R.string.ui_verify_save))
                }
            } else {
                OutlinedButton(enabled = enabled, onClick = verify) { Text(stringResource(R.string.ui_verify_rpc)) }
            }
        }
        if (help) {
            AlertDialog(onDismissRequest = { help = false },
                title = { Text(stringResource(R.string.ui_get_a_solana_rpc_url)) },
                text = {
                    Text(stringResource(R.string.ui_1_open_your_solana_provider_s_dashboard) +
                        stringResource(R.string.ui_2_choose_a_plan_with_websockets_transaction) +
                        stringResource(R.string.ui_3_copy_the_full_https_endpoint_including),
                        Modifier.verticalScroll(rememberScrollState()))
                },
                confirmButton = { TextButton(onClick = { help = false }) { Text(stringResource(R.string.ui_got_it)) } })
        }
    }
}

@Composable
private fun WalletSetup(state: MainScreenState, callbacks: MainScreenCallbacks, start: Boolean) {
    val npn = LocalNpnColors.current
    ExpressiveSettingsGroup(stringResource(R.string.ui_operator_wallet), R.drawable.ms_account_balance_wallet, npn.solIconBg, npn.solIconFg) {
        Text(stringResource(R.string.ui_kora_signs_automatically_and_pays_sol_fees),
            style = MaterialTheme.typography.bodyMedium)
        if (start) {
            Text(stringResource(R.string.ui_next_add_sol_and_review_listing_costs),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = callbacks::onStartNode, enabled = state.startEnabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_create_wallet_start))
            }
            OutlinedButton(onClick = callbacks::onManageWallets, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ui_choose_or_restore_a_wallet))
            }
        } else {
            SettingsButton(if (state.manualSelection) stringResource(R.string.ui_choose_a_wallet) else stringResource(R.string.ui_manage_wallets),
                !state.isTransitioning, callbacks::onManageWallets)
        }
    }
}

@Composable
private fun NodeTab(
    state: MainScreenState,
    callbacks: MainScreenCallbacks,
    onOpenWallet: () -> Unit,
    onOpenActivity: () -> Unit,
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
        if (state.needsProvider) {
            Text(stringResource(R.string.ui_connect_to_solana), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.ui_kora_needs_a_provider_to_check_balances),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            RpcSetup(state, callbacks)
        } else if (state.needsWallet) {
            WalletSetup(state, callbacks, start = state.canCreateAndStart)
        } else Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = listOfNotNull(
                    stringResource(R.string.ui_solana_mainnet),
                    state.pricingBadge(
                        stringResource(R.string.ui_custom), stringResource(R.string.ui_free),
                        stringResource(R.string.ui_markup_format, state.savedFees.margin.ifBlank { "50" })
                    ),
                    stringResource(R.string.ui_community_build).takeIf { state.isCustomPackage }
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            OperatorPowerButton(state, callbacks)
            Text(
                text = state.statusHeadline,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                }
            )
            Text(
                text = state.statusSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.isErrorState) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                minLines = 2
            )
            if (state.setupActionLabel.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    if (state.setupActionNeedsSol && !state.relayNeedsSetup && state.walletCreated) {
                        OutlinedButton(onClick = callbacks::onOpenDepositQr) { Text(stringResource(R.string.ui_show_qr_code)) }
                    }
                    Button(onClick = { if (state.relayNeedsSetup) state.focusRelayNonce++ else callbacks.onSetupAction() }) {
                        Text(state.setupActionLabel)
                    }
                }
            } else if (state.isErrorState) {
                TextButton(onClick = { if (state.walletCreated) state.focusRpcNonce++ else callbacks.onManageWallets() }) {
                    Text(if (state.walletCreated) stringResource(R.string.ui_check_connection) else stringResource(R.string.ui_manage_wallets))
                }
            }
        }
        if (!state.walletCreated) return@Column

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (narrowLayout()) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ExpressiveKpiTile(
                modifier = Modifier.weight(1f),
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
                label = stringResource(R.string.ui_operator_sol),
                onClick = onOpenWallet
            )

            ExpressiveKpiTile(
                modifier = Modifier.weight(1f),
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
                label = stringResource(R.string.ui_neiro_available),
                onClick = onOpenWallet
            )
        }

        NodeActivitySummary(state, onOpenActivity)

        QuickActionsRow(callbacks)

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
                contentDescription = if (state.isActive) stringResource(R.string.ui_stop_operator) else stringResource(R.string.ui_start_operator),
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
                Text(stringResource(R.string.ui_recent_activity), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                TextButton(onClick = onOpenActivity) { Text(stringResource(R.string.ui_view_activity)) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.ui_fees_earned), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state.neiroEarned, style = MaterialTheme.typography.titleSmall.tabular())
            }
            HorizontalDivider()
            LatestActivityRow(
                stringResource(R.string.ui_latest_quote), latestQuote,
                latestQuote?.let { if (it.feeNeiro.isNotBlank()) stringResource(R.string.ui_neiro_quoted, it.feeNeiro) else stringResource(R.string.ui_sol_quoted, TransferQuote.units(it.feeLamports, 9)) },
                if (waiting) stringResource(R.string.ui_loading) else stringResource(R.string.ui_no_quotes_yet)
            )
            HorizontalDivider()
            LatestActivityRow(
                stringResource(R.string.ui_latest_payment), latestPayment,
                latestPayment?.let { if (it.status == "finalized") stringResource(R.string.ui_neiro_earned, it.feeNeiro) else it.status.replaceFirstChar { c -> c.uppercase() } },
                if (waiting) stringResource(R.string.ui_loading) else stringResource(R.string.ui_no_payments_yet)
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
                    text = stringResource(R.string.ui_your_listing),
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
                            modifier = Modifier.size(48.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    painter = painterResource(if (copiedUrl) R.drawable.ms_check else R.drawable.ms_content_copy),
                                    contentDescription = if (copiedUrl) stringResource(R.string.ui_copied_url) else stringResource(R.string.ui_copy_url),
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
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (narrowLayout()) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                            Text(state.receiptButtonLabel)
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
                            Text(stringResource(R.string.ui_leave_network))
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
                    color = MaterialTheme.colorScheme.onSurface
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
private fun narrowLayout() = LocalConfiguration.current.screenWidthDp < 360 * LocalDensity.current.fontScale

@Composable
private fun QuickActionsRow(callbacks: MainScreenCallbacks) {
    val npn = LocalNpnColors.current
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        maxItemsInEachRow = if (narrowLayout()) 2 else 4,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.ui_fund),
            icon = R.drawable.ms_south_west,
            wellBg = npn.solIconBg,
            wellFg = npn.solIconFg,
            onClick = callbacks::onFundSol
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.ui_withdraw),
            icon = R.drawable.ms_north_east,
            wellBg = npn.withdrawWellBg,
            wellFg = npn.withdrawWellFg,
            onClick = callbacks::onWithdraw
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.ui_swap),
            icon = R.drawable.ms_swap_horiz,
            wellBg = npn.swapWellBg,
            wellFg = npn.swapWellFg,
            onClick = callbacks::onOpenSwap
        )
        QuickActionSquircle(
            modifier = Modifier.weight(1f),
            label = stringResource(R.string.ui_receive),
            icon = R.drawable.ms_qr_code,
            wellBg = MaterialTheme.colorScheme.secondaryContainer,
            wellFg = MaterialTheme.colorScheme.onSecondaryContainer,
            onClick = callbacks::onOpenDepositQr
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
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier,
        onClick = onClick,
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
                    .background(wellBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = wellFg,
                    modifier = Modifier.size(21.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center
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
            text = stringResource(when (badge) {
                "Listed" -> R.string.ui_listed
                "Pending" -> R.string.ui_pending
                "Checking" -> R.string.ui_checking_2
                else -> R.string.ui_not_listed
            }),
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
        if (!state.walletCreated) {
            WalletSetup(state, callbacks, start = false)
            return@Column
        }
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
                            Text(stringResource(R.string.ui_operator_wallet), style = MaterialTheme.typography.titleLarge)
                            if (state.storageProtection.isNotBlank()) {
                                Text(state.storageProtection, style = MaterialTheme.typography.bodySmall, color = npn.heroSubtext)
                            }
                            Text(stringResource(R.string.ui_manage_wallets), style = MaterialTheme.typography.labelLarge, color = npn.heroAccent)
                        }
                        Icon(painterResource(R.drawable.ms_chevron_right), null)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = stringResource(R.string.ui_sol_balance),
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
                            text = stringResource(R.string.ui_neiro_available_2),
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
                                contentDescription = if (copiedAddr) stringResource(R.string.ui_copied) else stringResource(R.string.ui_copy_address),
                                tint = npn.heroAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        QuickActionsRow(callbacks)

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
            RpcSetup(state, callbacks)
        }

        item(key = "price-feed") {
            ExpressiveSettingsGroup(title = stringResource(R.string.ui_price_feed), icon = R.drawable.ms_bar_chart,
                iconBg = npn.swapWellBg, iconFg = npn.swapWellFg) {
                PriceFeedControls(state, callbacks, onOpenKey = { keySheet = it })
            }
        }

        item(key = "public-relay") {
            ExpressiveSettingsGroup(title = stringResource(R.string.ui_public_relay), icon = R.drawable.ms_dns,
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
                            text = stringResource(R.string.ui_custom_kora_toml_active),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = stringResource(R.string.ui_controlled_by_custom_toml),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                            Button(
                                onClick = callbacks::onOpenTomlEditor,
                                shape = CircleShape
                            ) { Text(stringResource(R.string.ui_edit_toml)) }
                            OutlinedButton(
                                onClick = callbacks::onResetTomlToForm,
                                shape = CircleShape
                            ) { Text(if (state.isActive) stringResource(R.string.ui_use_form_restart) else stringResource(R.string.ui_use_form)) }
                        }
                    }
                }
            }
        }

        // Card 1: Customer Pricing
        item(key = "pricing") {
            ExpressiveSettingsGroup(
                title = stringResource(R.string.ui_customer_pricing),
                icon = R.drawable.ms_swap_horiz,
                iconBg = npn.neiroIconBg,
                iconFg = npn.neiroIconFg
            ) {
                val modes = listOf("margin" to stringResource(R.string.ui_margin), "fixed" to stringResource(R.string.ui_fixed), "free" to stringResource(R.string.ui_free))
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
                                    label = { Text(stringResource(R.string.ui_markup)) },
                                    suffix = { Text("%") },
                                    singleLine = true,
                                    shape = MaterialTheme.shapes.medium,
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
                                    label = { Text(stringResource(R.string.ui_customer_fee)) },
                                    suffix = { Text("NEIRO") },
                                    singleLine = true,
                                    shape = MaterialTheme.shapes.medium,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .toggleable(value = state.strictFee, enabled = formEnabled, role = Role.Switch) { state.strictFee = it }
                                        .heightIn(min = 48.dp)
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.ui_only_accept_payments_that_cover_costs),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                                    )
                                    Switch(
                                        checked = state.strictFee,
                                        onCheckedChange = null,
                                        enabled = formEnabled
                                    )
                                }
                            }
                            else -> {
                                Text(
                                    text = stringResource(R.string.ui_you_cover_all_sol_fees_customers_pay),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                if (formEnabled) {
                    SettingsButton(
                        label = if (state.isActive) stringResource(R.string.ui_save_pricing_restart) else stringResource(R.string.ui_save_pricing),
                        enabled = state.feeInputs() != state.savedFees,
                        onClick = callbacks::onSavePricing
                    )
                }
            }
        }

        // Card 2: Signing Limits
        item(key = "policy") {
            ExpressiveSettingsGroup(
                title = stringResource(R.string.ui_limits),
                icon = R.drawable.ms_bolt,
                iconBg = npn.solIconBg,
                iconFg = npn.solIconFg
            ) {
                OutlinedTextField(
                    value = state.capSol,
                    onValueChange = { state.capSol = it },
                    enabled = formEnabled,
                    label = { Text(stringResource(R.string.ui_sol_limit_per_transaction)) },
                    suffix = { Text("SOL") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = if (formEnabled) state.rateLimit else stringResource(R.string.ui_from_custom_toml),
                    onValueChange = { if (formEnabled) state.rateLimit = it },
                    enabled = formEnabled,
                    label = { Text(stringResource(R.string.ui_requests_per_second)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyLarge.tabular(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (formEnabled) {
                    SettingsButton(
                        label = if (state.isActive) stringResource(R.string.ui_save_limits_restart) else stringResource(R.string.ui_save_limits),
                        enabled = state.limitInputs() != state.savedLimits,
                        onClick = callbacks::onSaveLimits
                    )
                }
            }
        }

        item(key = "diagnostics") {
            ExpressiveSettingsGroup(
                title = stringResource(R.string.ui_diagnostics),
                icon = R.drawable.ms_bolt,
                iconBg = npn.swapWellBg,
                iconFg = npn.swapWellFg
            ) {
                DiagnosticRow(
                    title = stringResource(R.string.ui_check_rpc),
                    subtitle = if (state.operatorRunningForProbe) stringResource(R.string.ui_blockhash_via_kora) else stringResource(R.string.ui_node_offline),
                    result = state.diagRpc,
                    enabled = state.operatorRunningForProbe && state.diagRpc.status != DiagStatus.Running,
                    onClick = callbacks::onCheckRpc
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                DiagnosticRow(
                    title = stringResource(R.string.ui_test_fee_quote),
                    subtitle = if (state.operatorRunningForProbe) stringResource(R.string.ui_read_only_estimate) else stringResource(R.string.ui_node_offline),
                    result = state.diagQuote,
                    enabled = state.operatorRunningForProbe && state.diagQuote.status != DiagStatus.Running,
                    onClick = callbacks::onTestFeeQuote
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                DiagnosticRow(
                    title = stringResource(R.string.ui_test_signer),
                    subtitle = stringResource(R.string.ui_mainnet_ed25519),
                    result = state.diagDevice,
                    enabled = state.diagDevice.status != DiagStatus.Running,
                    onClick = callbacks::onTestDevice
                )
            }
        }

        item(key = "language") { LanguagePreference() }

        item(key = "software-update") {
            val scope = rememberCoroutineScope()
            ExpressiveSettingsGroup(stringResource(R.string.ui_software_updates), R.drawable.ms_arrow_downward,
                MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer) {
                Text("NPN Kora ${BuildConfig.VERSION_NAME} · Kora ${BuildConfig.KORA_VERSION}")
                when {
                    !updates.official -> Text(stringResource(R.string.ui_update_through_the_person_who_signed_this))
                    else -> {
                        if (updates.error.isNotEmpty()) Text(updates.error)
                        if (updates.available) {
                            Button(enabled = !updates.checking && !updates.downloading, onClick = startUpdate) { Text(stringResource(R.string.ui_update_to, updates.latest)) }
                        } else {
                            if (updates.latest.isNotEmpty() && updates.error.isEmpty() && !updates.checking) {
                                Text(if (updates.latest == BuildConfig.VERSION_NAME) stringResource(R.string.ui_you_re_up_to_date)
                                    else stringResource(R.string.ui_latest_published_version_this_device_has, updates.latest, BuildConfig.VERSION_NAME))
                            }
                        }
                        TextButton(enabled = !updates.checking && !updates.downloading, onClick = { scope.launch { updates.check(true) } }) {
                            Text(if (updates.checking) stringResource(R.string.ui_checking) else stringResource(R.string.ui_check_for_updates))
                        }
                    }
                }
            }
        }

        // Card 5: Advanced
        item(key = "advanced") {
            ExpressiveSettingsGroup(
                title = stringResource(R.string.ui_advanced),
                icon = R.drawable.ms_code,
                iconBg = MaterialTheme.colorScheme.secondaryContainer,
                iconFg = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                SettingsActionRow(
                    title = stringResource(R.string.ui_battery),
                    subtitle = stringResource(R.string.ui_background_execution),
                    icon = R.drawable.ms_bolt,
                    onClick = callbacks::onOpenBatterySettings
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                SettingsActionRow(
                    title = stringResource(R.string.ui_edit_toml),
                    subtitle = if (formEnabled) stringResource(R.string.ui_raw_config) else stringResource(R.string.ui_custom_active),
                    icon = R.drawable.ms_code,
                    onClick = callbacks::onOpenTomlEditor
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                SettingsActionRow(
                    title = stringResource(R.string.ui_npn_preset),
                    subtitle = stringResource(R.string.ui_review_50_markup_and_0_25_sol),
                    icon = R.drawable.ms_receipt_long,
                    onClick = callbacks::onReviewPreset
                )
            }
        }

    }

    keySheet?.let { mode ->
        JupiterKeySheet(state, callbacks, mode, onDismiss = { keySheet = null })
    }
}

@Composable
private fun SettingsButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Button(onClick = onClick, enabled = enabled) { Text(label) }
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
                        contentDescription = stringResource(R.string.ui_passed),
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
                        contentDescription = stringResource(R.string.ui_failed),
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
internal fun SettingsActionRow(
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
        title = { Text(stringResource(R.string.ui_kora_configuration_toml)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.ui_manage_rpc_keys_and_the_price_feed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = MaterialTheme.typography.bodySmall.mono(),
                    label = { Text("Kora TOML") },
                    minLines = 5,
                    maxLines = 14,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                TextButton(onClick = onResetToForm) { Text(if (running) stringResource(R.string.ui_use_form_restart) else stringResource(R.string.ui_use_form)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.ui_cancel)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(draft) }, enabled = draft.isNotBlank()) { Text(if (running) stringResource(R.string.ui_save_restart) else stringResource(R.string.ui_save_toml)) }
        }
    )
}
