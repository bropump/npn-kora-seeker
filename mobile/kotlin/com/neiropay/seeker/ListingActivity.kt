package com.neiropay.seeker

import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

internal enum class Stage { Checking, Ready, Fund, Withdraw, Retry, Done, Pending, Authorizing, Submitting }
internal data class Review(
    val stage: Stage = Stage.Checking,
    val rent: String? = null,
    val fee: String? = null,
    val total: String? = null,
    val price: String? = null,
    val limit: String? = null,
    val message: String = "",
    val update: Boolean = false,
    val signature: String = "",
    val receiptTitle: String = "",
    val ataRent: String? = null,
    val repair: Boolean = false,
    val canResend: Boolean = false
)

internal fun listingReceiptUpdates(initial: Review, readReceipt: () -> Review) = flow {
    var current = initial
    var interval = 2_000L
    while (current.stage == Stage.Pending) {
        try {
            current = readReceipt()
            interval = 2_000L
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            current = current.copy(message = "Couldn’t check mainnet. Retrying automatically.", canResend = false)
            interval = (interval * 2).coerceAtMost(30_000L)
        }
        emit(current)
        if (current.stage == Stage.Pending) delay(interval)
    }
}

class ListingActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var screen by mutableStateOf(Review())
    private var listing: Listing? = null
    private val leaving by lazy { intent.getBooleanExtra("leave", false) }
    private var terms = ""
    private var maxDebit = 0L
    private var refund = 0L
    private var tokenRefund = 0L
    private var sweep = ""
    private var auth: CancellationSignal? = null
    private val fund = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LaunchedEffect(screen.stage, screen.signature) {
                val operator = listing ?: return@LaunchedEffect
                if (screen.stage == Stage.Pending) {
                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                        listingReceiptUpdates(screen) {
                            synchronized(Listing.LOCK) { receipt(operator, operator.recover(false)) }
                        }.flowOn(Dispatchers.IO).collect { result ->
                            if (screen.stage == Stage.Pending) show(result)
                        }
                    }
                }
            }
            NpnTheme {
                ListingScreen(screen, leaving, listing?.url.orEmpty(), listing?.payer.orEmpty(),
                    onBack = ::finish, onAction = ::action, onResend = { submit(true) })
            }
        }
        try {
            val settings = SettingsVault.load(getSharedPreferences("settings", 0))
            val info = JSONObject(File(filesDir, "operator-info.json").readText())
            check(info.getString("genesis") == OperatorKey.MAINNET)
            listing = Listing(this, settings.getString("rpc"), info.getString("url"), info.optString("probeUrl", info.getString("url")), settings.getString("peer"), info.getString("payer"))
            val operator = requireNotNull(listing)
            val last = operator.journal.getString("last", "").orEmpty()
            if (intent.getBooleanExtra("receipt", false) && !operator.journal.contains("pending") && last.isNotEmpty())
                screen = receipt(operator, last)
            else load()
        } catch (_: Exception) {
            screen = Review(Stage.Done, message = "Start your operator to check its listing.")
        }
    }

    private fun load() {
        val operator = listing ?: return
        screen = Review()
        worker.execute {
            var quote = Review()
            try {
                if (operator.journal.contains("pending")) {
                    show(savedReceipt(operator))
                    return@execute
                }
                if (leaving) {
                    refund = operator.closePreview()
                    if (refund == 0L) quote = Review(Stage.Done, message = "This operator has no listing to remove.")
                    else {
                        val ata = FeeAccount.read(operator)
                        tokenRefund = if (ata.exists) ata.rent else 0
                        sweep = ata.tokens.toBigDecimal(6).stripTrailingZeros().toPlainString()
                        quote = Review(if (ata.tokens.signum() > 0) Stage.Withdraw else Stage.Ready, rent = sol(refund),
                            fee = sol(10000), total = sol(Math.addExact(refund, tokenRefund)), ataRent = sol(tokenRefund),
                            message = if (ata.tokens.signum() > 0) "Withdraw your $sweep NEIRO before closing the account." else "")
                    }
                } else {
                    operator.prepare()
                    if (operator.unchanged) {
                        show(Review(Stage.Done, message = "Your operator is already listed on mainnet."))
                        return@execute
                    }
                    val policy = JSONObject(operator.terms).getJSONObject("price")
                    val price = when (policy.getString("type")) {
                        "margin" -> policy.getString("margin").toBigDecimal().movePointRight(2).stripTrailingZeros().toPlainString() + "% markup"
                        "fixed" -> TransferQuote.units(policy.getLong("amount"), 6) + " NEIRO fixed"
                        "free" -> "Free"
                        else -> error("Unknown pricing model")
                    }
                    terms = operator.reviewId()
                    maxDebit = operator.setupCost()
                    quote = Review(Stage.Ready, sol(operator.rent), sol(operator.fee), sol(maxDebit),
                        price, sol(operator.sponsoredLimit), update = operator.rent == 0L, ataRent = sol(operator.ataRent()), repair = operator.recordMatches)
                    if (!operator.hasSetupFunds()) quote = quote.copy(stage = Stage.Fund, message = "Add SOL for setup and your operating balance.")
                }
                show(quote)
            } catch (e: Exception) {
                val pending = operator.journal.contains("pending")
                show(if (pending) savedReceipt(operator)
                    else quote.copy(stage = Stage.Retry, message = (e as? IllegalStateException)?.message ?: "Couldn’t check mainnet. Try again."))
            }
        }
    }

    private fun show(next: Review) = runOnUiThread {
        if (!isDestroyed && !isFinishing) {
            val wasChecking = screen.stage == Stage.Pending || screen.stage == Stage.Submitting
            screen = next
            if (wasChecking && next.stage == Stage.Done && next.signature.isNotEmpty() && !leaving) {
                startService(Intent(this, OperatorService::class.java).setAction(OperatorService.RECHECK))
            }
        }
    }
    private fun action() {
        when (screen.stage) {
            Stage.Ready -> approve()
            Stage.Fund -> fund.launch(Intent(this, OwnerActivity::class.java).putExtra("fund", true))
            Stage.Withdraw -> fund.launch(Intent(this, OwnerActivity::class.java).putExtra("neiro", true).putExtra("amount", sweep))
            Stage.Pending -> finish()
            Stage.Retry -> load()
            Stage.Done -> finish()
            else -> Unit
        }
    }
    private fun approve() {
        screen = screen.copy(stage = Stage.Authorizing, message = "")
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val signal = CancellationSignal()
        auth = signal
        BiometricPrompt.Builder(this).setTitle(if (leaving) "Close listing and return rent" else "Approve NPN Kora setup")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (isDestroyed || isFinishing) return
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    screen = screen.copy(stage = Stage.Ready, message = errString.toString())
                }
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (isDestroyed || isFinishing) return
                    if (leaving) startService(Intent(this@ListingActivity, OperatorService::class.java).setAction(OperatorService.STOP))
                    submit(false, approved = true)
                }
            })
    }
    private fun receipt(operator: Listing, result: String): Review {
        val pending = operator.journal.contains("pending")
        val complete = result.startsWith("Listing transaction finalized") || result.startsWith("Removed from the mainnet registry") ||
            result.startsWith("NEIRO fee account created") || result.startsWith("Verified on mainnet") || result.startsWith("No on-chain listing")
        val sig = if (pending) JSONObject(operator.journal.getString("pending", "{}")!!).optString("signature")
            else result.substringAfter(" · ", "")
        val title = when {
            pending && result.startsWith("Confirmed") -> "Confirmed"
            pending && result.startsWith("Submitted") -> "Submitted"
            pending -> "Awaiting confirmation"
            result.startsWith("NEIRO fee account created") -> "NEIRO account ready"
            result.startsWith("Removed from") -> "Listing removed"
            result.startsWith("Listing transaction finalized") -> "Listing finalized"
            else -> result.substringBefore(" · ")
        }
        val message = when {
            pending && result.startsWith("Confirmed") -> "Solana confirmed your transaction. Waiting for finality."
            pending -> "Checking Solana mainnet automatically. You can return to your operator."
            result.startsWith("Listing transaction finalized") -> "Your listing transaction is final on Solana mainnet."
            result.startsWith("NEIRO fee account created") -> "Your operator can now receive NEIRO fees."
            result.startsWith("Removed from") -> "Solana finalized the closure of your listing."
            else -> result.substringBefore(" · ")
        }
        return Review(if (pending) Stage.Pending else if (complete) Stage.Done else Stage.Retry,
            message = message, signature = sig.takeIf { it.matches(Regex("[1-9A-HJ-NP-Za-km-z]{64,88}")) }.orEmpty(), receiptTitle = title,
            canResend = pending && result.startsWith("Awaiting submission or confirmation"))
    }
    private fun savedReceipt(operator: Listing): Review = synchronized(Listing.LOCK) {
        receipt(operator, if (operator.journal.contains("pending")) "Checking submission"
            else operator.journal.getString("last", "").orEmpty())
    }
    private fun submit(retry: Boolean, approved: Boolean = false) {
        val operator = listing ?: return
        screen = screen.copy(stage = Stage.Submitting, message = "Waiting for mainnet confirmation…")
        worker.execute {
            try {
                val next = synchronized(Listing.LOCK) {
                    val result = if (!approved) operator.recover(retry) else if (leaving) operator.closeRecord(refund, tokenRefund) else operator.publish(terms, maxDebit)
                    receipt(operator, result)
                }
                show(next)
            } catch (e: Exception) {
                val pending = operator.journal.contains("pending")
                show(if (pending) savedReceipt(operator)
                    else Review(Stage.Retry, message = (e as? IllegalStateException)?.message ?: "Couldn’t complete setup. Review the current costs again."))
            }
        }
    }
    override fun onDestroy() { auth?.cancel(); worker.shutdown(); super.onDestroy() }
    private fun sol(value: Long) = TransferQuote.units(value, 9) + " SOL"
}
