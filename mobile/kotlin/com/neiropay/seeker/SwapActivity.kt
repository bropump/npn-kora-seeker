package com.neiropay.seeker

import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Button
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class SwapActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var auth: CancellationSignal? = null
    private var busy by mutableStateOf(false)
    private var status by mutableStateOf("")
    private var balanceChecked by mutableStateOf(false)
    private var balance by mutableStateOf<Long?>(null)
    private var quote by mutableStateOf<Swap?>(null)
    private var pending by mutableStateOf(false)
    private var swapVisible by mutableStateOf(false)
    private var newSubmission = false
    private var sig by mutableStateOf("")
    private lateinit var rpc: String
    private lateinit var payer: String
    private val journal by lazy { getSharedPreferences("swap-$payer", 0) }

    private fun syncReceipt() {
        val wasPending = pending
        pending = journal.contains("pending")
        if (wasPending && !pending) refreshBalance()
        sig = runCatching {
            if (pending) {
                val receipt = JSONObject(journal.getString("pending", "{}")!!)
                require(receipt.getLong("expiry") > 0)
                receipt.getString("sig").also {
                    require(it.matches(Regex("[1-9A-HJ-NP-Za-km-z]{64,88}")))
                }
            } else journal.getString("lastSig", "").orEmpty()
        }.getOrDefault("")
        if (pending && sig.isEmpty()) {
            status = getString(R.string.ui_the_saved_swap_receipt_is_unreadable_check)
        }
    }

    private fun task(work: () -> () -> Unit) {
        if (busy) return
        busy = true
        worker.execute {
            val done = try {
                work()
            } catch (e: Exception) {
                val msg = (e as? IllegalStateException)?.message
                    ?: getString(R.string.ui_request_interrupted_check_your_receipt_or_refresh)
                ({ status = msg; quote = null })
            }
            runOnUiThread {
                if (!isDestroyed) {
                    done()
                    syncReceipt()
                    busy = false
                }
            }
        }
    }

    private fun approve(q: Swap) {
        if (busy) return
        busy = true
        auth = CancellationSignal()
        BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.ui_approve_neiro_to_sol_swap))
            .setSubtitle(getString(R.string.ui_swap_2) + TransferQuote.units(q.amount, 6) + " NEIRO")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(auth!!, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(code: Int, msg: CharSequence) {
                    if (isDestroyed) return
                    busy = false
                    status = msg.toString()
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (isDestroyed || isFinishing) return
                    busy = false
                    quote = null
                    task {
                        Swap.submit(this@SwapActivity, q, journal)
                        ({ newSubmission = true; status = getString(R.string.ui_submitted_waiting_for_solana) })
                    }
                }
            })
    }

    private fun refreshBalance() {
        worker.execute {
            val value = runCatching { TransferQuote.operatorNeiro(rpc, payer) }.getOrNull()
            runOnUiThread {
                if (!isDestroyed) {
                    balance = value
                    balanceChecked = true
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val ready = runCatching {
            payer = WalletCatalog(this).info().getString("payer")
            rpc = SettingsVault.load(getSharedPreferences("settings", 0)).getString("rpc")
            status = if (journal.contains("pending")) getString(R.string.ui_checking_saved_swap) else journal.getString("last", "").orEmpty()
            syncReceipt()
        }.isSuccess
        if (ready) refreshBalance()

        setContent {
            NpnTheme {
                val npn = LocalNpnColors.current
                val uriHandler = LocalUriHandler.current
                val scope = rememberCoroutineScope()
                var amount by remember { mutableStateOf("") }
                var selectedPct by remember { mutableIntStateOf(-1) }
                var copiedSig by remember { mutableStateOf(false) }

                // Reopen an existing receipt once, then listen for that signature.
                // WebSocket events wake the verifier. Only a finalized RPC receipt clears the journal.
                LaunchedEffect(swapVisible, sig, pending, busy) {
                    if (!ready || !swapVisible || !pending || busy || sig.isEmpty()) return@LaunchedEffect
                    val watched = sig
                    var subscribe = newSubmission
                    newSubmission = false
                    var backoff = 1000L
                    while (swapVisible && pending && !busy && sig == watched) {
                        if (subscribe) {
                            val outcome = runInterruptible(Dispatchers.IO) {
                                Engine.waitSignature(rpc, watched, "finalized", 45_000)
                            }
                            if (outcome.startsWith("fallback:")) {
                                delay(backoff)
                                backoff = (backoff * 2).coerceAtMost(30_000L)
                            }
                        }
                        subscribe = true
                        val result = withContext(Dispatchers.IO) {
                            runCatching { Swap.check(rpc, journal, false) }
                                .getOrDefault(getString(R.string.ui_unable_to_check_the_swap_receipt_saved))
                        }
                        status = result
                        syncReceipt()
                    }
                }

                val q = quote
                val editable = !busy && !pending
                val avail = balance ?: 0L
                val raw = enteredUnits(amount, 6)
                val amountError = when {
                    amount.isBlank() || pending -> ""
                    raw == null -> getString(R.string.ui_enter_a_positive_amount_with_up_to_2)
                    balance != null && raw > avail -> getString(R.string.ui_amount_exceeds_your_available_neiro)
                    else -> ""
                }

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
                            title = { Text(getString(R.string.ui_swap_neiro_to_sol), style = MaterialTheme.typography.titleLarge) },
                            navigationIcon = {
                                IconButton(onClick = ::finish) {
                                    Icon(painterResource(R.drawable.ms_arrow_back), getString(R.string.ui_back))
                                }
                            },
                            actions = {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                                ) {
                                    Text(
                                        text = "Raydium",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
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
                                if (!pending) {
                                    Button(
                                        enabled = ready && !busy && amount.isNotBlank() && amountError.isEmpty(),
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 54.dp),
                                        onClick = {
                                            if (q != null) approve(q)
                                            else {
                                                if (raw != null && amountError.isEmpty()) {
                                                    task {
                                                        val next = Swap(rpc, payer, raw)
                                                        ({ quote = next; status = "" })
                                                    }
                                                }
                                            }
                                        }
                                    ) {
                                        if (busy) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(Modifier.width(10.dp))
                                        }
                                        Text(
                                            text = if (q == null) getString(R.string.ui_review_swap) else getString(R.string.ui_confirm_swap),
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }
                                } else {
                                    OutlinedButton(
                                        enabled = ready && !busy && sig.isNotEmpty(),
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 52.dp),
                                        onClick = {
                                            task {
                                                val s = Swap.check(rpc, journal, true)
                                                ({ status = s })
                                            }
                                        }
                                    ) {
                                        Text(getString(R.string.ui_retry_saved_swap), style = MaterialTheme.typography.titleSmall)
                                    }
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
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (!ready) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Text(
                                    text = getString(R.string.ui_start_the_operator_to_create_its_wallet),
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.padding(20.dp)
                                )
                            }
                            return@Column
                        }

                        // 1. Flagship NEIRO -> SOL Swap Input Card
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
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(R.drawable.neiro_coin),
                                            contentDescription = "NEIRO",
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clip(CircleShape)
                                        )
                                        Column {
                                            Text(
                                                text = getString(R.string.ui_swap_neiro),
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Text(
                                                text = balance?.let { getString(R.string.ui_available_neiro, TransferQuote.units(it, 6)) }
                                                    ?: if (balanceChecked) getString(R.string.ui_neiro_balance_unavailable) else getString(R.string.ui_checking_balance),
                                                style = MaterialTheme.typography.labelMedium.tabular(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { refreshBalance() },
                                        enabled = !busy
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ms_refresh),
                                            contentDescription = getString(R.string.ui_refresh_balance),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                AmountControls(getString(R.string.ui_amount_to_swap), amount, "NEIRO", 6, avail,
                                    selectedPct, editable, amountError) { value, percent ->
                                    amount = value
                                    selectedPct = percent
                                    quote = null
                                    status = ""
                                }
                            }
                        }

                        // 2. Structured Quote Breakdown Card
                        AnimatedVisibility(visible = q != null) {
                            if (q != null) {
                                Surface(
                                    shape = RoundedCornerShape(26.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer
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
                                                text = getString(R.string.ui_quote_breakdown),
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                            ) {
                                                Text(
                                                    text = getString(R.string.ui_0_5_slippage),
                                                    style = MaterialTheme.typography.labelSmall.tabular(),
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = getString(R.string.ui_estimated_return),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "+${TransferQuote.units(q.expected, 9)} SOL",
                                                style = MaterialTheme.typography.titleLarge.tabular(),
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                                        SwapDetailRow(getString(R.string.ui_minimum_received), "${TransferQuote.units(q.minimum, 9)} SOL")
                                        SwapDetailRow(getString(R.string.ui_network_fee), "${TransferQuote.units(q.fee, 9)} SOL")
                                        SwapDetailRow(getString(R.string.ui_temporary_account_rent), getString(R.string.ui_sol_returned, TransferQuote.units(q.rent, 9)))

                                        if (q.expected <= q.fee) {
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(12.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        painter = painterResource(R.drawable.ms_warning),
                                                        contentDescription = null,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                    Text(
                                                        text = getString(R.string.ui_the_network_fee_is_at_least_as),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = getString(R.string.ui_raydium_0_5_slippage_sol_rent_returns, TransferQuote.units(q.rent, 9)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (busy || pending) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape)
                            )
                        }

                        // 3. Receipt & Status Card
                        if (status.isNotBlank() || sig.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(26.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    if (status.isNotBlank()) {
                                        Text(
                                            text = when (status) {
                                                "Waiting for finality" -> getString(R.string.ui_swap_finalizing)
                                                "Swap finalized" -> getString(R.string.ui_swap_finalized)
                                                "Swap failed on mainnet" -> getString(R.string.ui_swap_failed)
                                                "Checking finality" -> getString(R.string.ui_swap_check)
                                                "Swap expired" -> getString(R.string.ui_swap_expired)
                                                "Waiting for confirmation" -> getString(R.string.ui_waiting_confirm)
                                                else -> status
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                        )
                                    }
                                    if (sig.isNotEmpty()) {
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                SelectionContainer(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = sig,
                                                        style = MaterialTheme.typography.bodySmall.mono(),
                                                        maxLines = 2
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        getSystemService(ClipboardManager::class.java)
                                                            .setPrimaryClip(ClipData.newPlainText(getString(R.string.ui_swap_signature), sig))
                                                        copiedSig = true
                                                        scope.launch {
                                                            delay(2000)
                                                            copiedSig = false
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        painter = painterResource(if (copiedSig) R.drawable.ms_check else R.drawable.ms_content_copy),
                                                        contentDescription = getString(R.string.ui_copy_signature),
                                                        tint = if (copiedSig) npn.successText else MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = { uriHandler.openUri("https://orbmarkets.io/tx/$sig") },
                                            shape = CircleShape,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(getString(R.string.ui_view_receipt_on_orb))
                                            Spacer(Modifier.width(8.dp))
                                            Icon(
                                                painter = painterResource(R.drawable.ms_open_in_new),
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        swapVisible = true
    }

    override fun onStop() {
        swapVisible = false
        super.onStop()
    }

    override fun onDestroy() {
        auth?.cancel()
        worker.shutdown()
        super.onDestroy()
    }
}

@androidx.compose.runtime.Composable
private fun SwapDetailRow(label: String, value: String) {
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
