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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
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
            status = "The saved swap receipt is unreadable. Check this wallet’s activity before making another swap."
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
                    ?: "Request interrupted. Check your receipt or refresh the quote."
                { status = msg; quote = null }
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
            .setTitle("Approve NEIRO to SOL swap")
            .setSubtitle("Swap " + TransferQuote.units(q.amount, 6) + " NEIRO")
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
                        ({ newSubmission = true; status = "Submitted · waiting for Solana" })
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
            status = if (journal.contains("pending")) "Checking saved swap…" else journal.getString("last", "").orEmpty()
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
                                .getOrDefault("Unable to check the swap. Receipt saved.")
                        }
                        status = result
                        syncReceipt()
                    }
                }

                val q = quote
                val editable = !busy && !pending
                val avail = balance ?: 0L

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
                            title = { Text("Swap NEIRO to SOL", style = MaterialTheme.typography.titleLarge) },
                            navigationIcon = {
                                IconButton(onClick = ::finish) {
                                    Icon(painterResource(R.drawable.ms_arrow_back), "Back")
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
                                        enabled = ready && !busy && amount.isNotBlank(),
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 54.dp),
                                        onClick = {
                                            if (q != null) approve(q)
                                            else {
                                                val raw = runCatching {
                                                    amount.trim().toBigDecimal().movePointRight(6).longValueExact()
                                                }.getOrNull()
                                                if (raw == null || raw <= 0) {
                                                    status = "Enter a positive amount with up to six decimal places."
                                                } else if (balance != null && raw > balance!!) {
                                                    status = "Amount exceeds your available NEIRO."
                                                } else {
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
                                            text = if (q == null) "Review swap" else "Confirm swap",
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
                                        Text("Retry saved swap", style = MaterialTheme.typography.titleSmall)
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
                                    text = "Start the operator to create its wallet first.",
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
                                                text = "Swap NEIRO",
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Text(
                                                text = balance?.let { "Available: ${TransferQuote.units(it, 6)} NEIRO" }
                                                    ?: if (balanceChecked) "NEIRO balance unavailable" else "Checking balance…",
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
                                            contentDescription = "Refresh balance",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                OutlinedTextField(
                                    value = amount,
                                    onValueChange = {
                                        amount = it
                                        selectedPct = -1
                                        quote = null
                                        status = ""
                                    },
                                    enabled = editable,
                                    label = { Text("Amount to swap") },
                                    placeholder = {
                                        Text(
                                            "0.00",
                                            style = MaterialTheme.typography.headlineMedium.tabular(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                        )
                                    },
                                    suffix = {
                                        Text(
                                            text = "NEIRO",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    textStyle = MaterialTheme.typography.headlineMedium.tabular(),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                // 25% / 50% / 75% / Max FilterChips
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf(25 to "25%", 50 to "50%", 75 to "75%", 100 to "Max").forEach { (pct, label) ->
                                        FilterChip(
                                            selected = selectedPct == pct,
                                            enabled = editable && avail > 0L,
                                            onClick = {
                                                val computed = if (pct == 100) {
                                                    TransferQuote.units(avail, 6)
                                                } else {
                                                    BigDecimal.valueOf(avail, 6)
                                                        .multiply(BigDecimal(pct))
                                                        .divide(BigDecimal(100), 6, RoundingMode.DOWN)
                                                        .stripTrailingZeros()
                                                        .toPlainString()
                                                }
                                                amount = computed
                                                selectedPct = pct
                                                quote = null
                                                status = ""
                                            },
                                            label = {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelMedium.tabular(),
                                                    maxLines = 1
                                                )
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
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
                                                text = "Quote breakdown",
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                            ) {
                                                Text(
                                                    text = "0.5% slippage",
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
                                                text = "Estimated return",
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

                                        SwapDetailRow("Minimum received", "${TransferQuote.units(q.minimum, 9)} SOL")
                                        SwapDetailRow("Network fee", "${TransferQuote.units(q.fee, 9)} SOL")
                                        SwapDetailRow("Temporary account rent", "${TransferQuote.units(q.rent, 9)} SOL · returned")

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
                                                        text = "The network fee is at least as much SOL as this swap returns.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        fontWeight = FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = "Raydium · 0.5% slippage. ${TransferQuote.units(q.rent, 9)} SOL rent returns in the same tx.",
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
                                            text = status,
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
                                                            .setPrimaryClip(ClipData.newPlainText("Swap signature", sig))
                                                        copiedSig = true
                                                        scope.launch {
                                                            delay(2000)
                                                            copiedSig = false
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        painter = painterResource(if (copiedSig) R.drawable.ms_check else R.drawable.ms_content_copy),
                                                        contentDescription = "Copy signature",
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
                                            Text("View receipt on Orb")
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
