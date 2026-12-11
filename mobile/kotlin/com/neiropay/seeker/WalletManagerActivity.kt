package com.neiropay.seeker

import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.crypto.AEADBadTagException

private enum class Form { List, Create, Switch, Backup, Restore, RestoreChoice, ImportWords, Words, Privy }

class WalletManagerActivity : ComponentActivity() {
    private val catalog by lazy { WalletCatalog(this) }
    private var wallets by mutableStateOf(emptyList<MobileWallet>())
    private var form by mutableStateOf(Form.List)
    private var dialog by mutableStateOf<WalletAction?>(null)
    private var target by mutableStateOf<MobileWallet?>(null)
    private var message by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var revealed by mutableStateOf("")
    private var backupBytes: ByteArray? = null // Encrypted document only.
    private var restoreBytes: ByteArray? = null
    private var prompt: CancellationSignal? = null
    private var loaded by mutableStateOf(false)

    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = backupBytes
        backupBytes = null
        if (uri == null) { message = "Backup canceled."; return@registerForActivityResult }
        if (bytes == null) { message = "Open the wallet and export again."; return@registerForActivityResult }
        task {
            withContext(Dispatchers.IO) {
                val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Could not open backup file")
                out.use { it.write(bytes) }
            }
            message = "Encrypted backup saved."
        }
    }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            restoreBytes = withContext(Dispatchers.IO) {
                val input = contentResolver.openInputStream(uri) ?: throw IOException("Could not read backup")
                input.use { stream ->
                    val result = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        require(result.size() + count <= WalletBackup.MAX_FILE) { "Choose an NPN wallet backup." }
                        result.write(buffer, 0, count)
                    }
                    result.toByteArray()
                }
            }
            form = Form.Restore
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent { NpnTheme { Content() } }
        task { refresh() }
    }

    private fun task(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        lifecycleScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: AEADBadTagException) { message = "Incorrect passphrase or damaged backup." }
            catch (_: org.json.JSONException) { message = "Could not read the wallet data." }
            catch (e: Exception) { message = e.localizedMessage ?: "Wallet operation failed." }
            finally { busy = false }
        }
    }

    private suspend fun refresh() {
        wallets = withContext(Dispatchers.IO) {
            val data = catalog.snapshot()
            val active = data.getString("active")
            val entries = data.getJSONArray("wallets")
            List(entries.length()) { i ->
                val row = entries.getJSONObject(i)
                val address = row.getString("address")
                val remote = WalletCatalog.privy(row)
                MobileWallet(row.getString("name"), address, !row.has("alias") && !remote, address == active, row.optBoolean("removed"), remote, WalletCatalog.mayHavePhrase(row))
            }
        }
        loaded = true
    }

    private fun authorize(title: String, approved: () -> Unit, canceled: () -> Unit = {}) {
        if (prompt != null) return
        val signal = CancellationSignal()
        prompt = signal
        BiometricPrompt.Builder(this).setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(signal, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(code: Int, reason: CharSequence) {
                    prompt = null
                    canceled()
                    if (!isDestroyed) message = reason.toString()
                }
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    prompt = null
                    if (!isDestroyed && !isFinishing) approved() else canceled()
                }
            })
    }

    private fun goBack() {
        if (busy) return
        if (form == Form.List) finish() else {
            revealed = ""
            form = Form.List
            dialog = null
            target = null
            restoreBytes = null
            message = ""
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun Content() {
        BackHandler(enabled = busy || form != Form.List) { goBack() }
        val title = when (form) {
            Form.List -> "Operator wallets"
            Form.Create -> "Create wallet"
            Form.Switch -> "Switch wallet"
            Form.Backup -> "Export wallet"
            Form.Restore, Form.RestoreChoice, Form.ImportWords -> "Restore wallet"
            Form.Words -> "Recovery phrase"
            Form.Privy -> "Connect Privy"
        }
        val notifications = remember { SnackbarHostState() }
        LaunchedEffect(message,form) {
            if (form == Form.List && message.isNotEmpty()) notifications.showSnackbar(message, withDismissAction = true)
        }
        Scaffold(snackbarHost = { SnackbarHost(notifications) }, topBar = {
            TopAppBar(title = { Text(title) }, navigationIcon = {
                IconButton(onClick = ::goBack, enabled = !busy) { Icon(painterResource(R.drawable.ms_arrow_back), "Back") }
            })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (form != Form.List && message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodyMedium)
                when (form) {
                    Form.List -> if (loaded) WalletList(wallets, busy, onAction = { wallet, action ->
                        target = wallet
                        message = ""
                        when (action) {
                            WalletAction.Select -> form = Form.Switch
                            WalletAction.Export -> form = Form.Backup
                            WalletAction.Phrase -> authorize("Show recovery phrase", approved = {
                                task {
                                    val phrase = withContext(Dispatchers.IO) { catalog.recoveryPhrase(wallet.address) }
                                    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                        revealed = phrase; form = Form.Words
                                    }
                                }
                            })
                            WalletAction.Restore -> task {
                                withContext(Dispatchers.IO) { catalog.restoreToList(wallet.address) }
                                refresh(); setResult(RESULT_OK); message = "Restored to wallet list."
                            }
                            else -> dialog = action
                        }
                    }, onCreate = { message = ""; form = Form.Create },
                        onImport = { message = ""; form = Form.RestoreChoice },
                        onPrivy = { message = ""; form = Form.Privy })
                    Form.Create, Form.Restore -> key(form) {
                        val restore = form == Form.Restore
                        var name by remember { mutableStateOf("Wallet ${wallets.size + 1}") }
                        var pass by remember { mutableStateOf("") }
                        OutlinedTextField(name, { if (it.length <= 48) name = it }, label = { Text("Wallet name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (restore) PasswordField("Backup passphrase", pass) { pass = it }
                        else Text("Android Keystore protects your wallet. Back it up with 12 recovery words or an encrypted file.")
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && name.isNotBlank() && (!restore || pass.isNotEmpty()), onClick = {
                            val titleText = name.trim()
                            if (restore) {
                                val file = restoreBytes ?: return@Button
                                val password = pass.toCharArray(); pass = ""
                                task {
                                    try { withContext(Dispatchers.IO) { catalog.restore(titleText, file, password) } }
                                    finally { password.fill('\u0000') }
                                    restoreBytes = null; refresh(); form = Form.List; setResult(RESULT_OK)
                                    message = "Wallet restored."
                                }
                            } else task {
                                withContext(Dispatchers.IO) { catalog.create(titleText) }
                                refresh(); form = Form.List; setResult(RESULT_OK)
                                message = "Wallet created. Open its menu to back it up."
                            }
                        }) { Text(if (restore) "Restore wallet" else "Create wallet") }
                    }
                    Form.Words -> {
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60_000); if (form == Form.Words) goBack() }
                        Text("Write these words down in order. Anyone with them can spend this wallet’s funds.")
                        Text(revealed, style = MaterialTheme.typography.titleMedium)
                        Button(onClick = ::goBack) { Text("Done") }
                    }
                    Form.RestoreChoice -> {
                        Button(onClick = { openDocument.launch(arrayOf("*/*")) }) { Text("Open encrypted backup") }
                        OutlinedButton(onClick = { form = Form.ImportWords }) { Text("Enter recovery phrase") }
                    }
                    Form.ImportWords -> {
                        var words by remember { mutableStateOf("") }
                        var name by remember { mutableStateOf("Wallet ${wallets.size + 1}") }
                        OutlinedTextField(name, { if (it.length <= 48) name = it }, label = { Text("Wallet name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        PasswordField("12 or 24 recovery words", words) { words = it }
                        Button(enabled = !busy && words.isNotBlank() && name.isNotBlank(), onClick = {
                            val bytes = words.trim().toByteArray(); words = ""
                            task {
                                try { withContext(Dispatchers.IO) { catalog.restorePhrase(name,bytes) } }
                                finally { bytes.fill(0) }
                                refresh(); form = Form.List; setResult(RESULT_OK); message = "Wallet restored."
                            }
                        }) { Text("Restore wallet") }
                    }
                    Form.Privy -> PrivyForm()
                    Form.Switch -> target?.let { wallet ->
                        Text(wallet.name, style = MaterialTheme.typography.titleMedium)
                        Text(wallet.address)
                        Text("Kora will use this wallet the next time it starts. Funds and network listings stay with their original wallet.")
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                            authorize("Use ${wallet.name} for Kora", approved = {
                                task {
                                    withContext(Dispatchers.IO) { catalog.select(wallet.address) }
                                    refresh(); form = Form.List; setResult(RESULT_OK); message = "Active wallet changed."
                                }
                            })
                        }) { Text("Use this wallet") }
                    }
                    Form.Backup -> target?.let { wallet ->
                        var pass by remember { mutableStateOf("") }
                        var confirm by remember { mutableStateOf("") }
                        Text(wallet.name, style = MaterialTheme.typography.titleMedium)
                        Text("Choose where to save the encrypted file. Store a copy off this phone and keep the passphrase separately.")
                        PasswordField("Backup passphrase", pass, "Use a long, unique passphrase (at least 8 characters).") { pass = it }
                        PasswordField("Confirm passphrase", confirm) { confirm = it }
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && pass.length >= 8 && pass == confirm, onClick = {
                            val password = pass.toCharArray()
                            pass = ""; confirm = ""
                            authorize("Export ${wallet.name}", approved = {
                                task {
                                    try { backupBytes = withContext(Dispatchers.IO) { catalog.backup(wallet.address, password) } }
                                    finally { password.fill('\u0000') }
                                    form = Form.List
                                    createDocument.launch("NPN-${wallet.address.take(8)}.npn-wallet")
                                }
                            }, canceled = { password.fill('\u0000') })
                        }) { Text("Verify and save backup") }
                    }
                }
            }
        }
        val wallet = target
        val action = dialog
        if (wallet != null && action != null) WalletDialog(wallet,action)
    }

    @Composable private fun WalletDialog(wallet: MobileWallet, action: WalletAction) {
        val delete = action == WalletAction.Delete
        val details = action == WalletAction.Details
        var acknowledged by remember(wallet.address, action) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { dialog = null },
            icon = { Icon(painterResource(if (delete) R.drawable.ms_warning else R.drawable.ms_account_balance_wallet), null) },
            title = { Text(when { details -> wallet.name; delete && wallet.remote -> "Forget Privy connection?"; delete -> "Delete private key?"; else -> "Remove from list?" }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!details) Text(wallet.name, style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(wallet.address, style = MaterialTheme.typography.bodySmall.mono()) }
                    Text(when {
                        wallet.remote && details -> "Privy holds the signing key. Reconnect this wallet using your own Privy account."
                        wallet.remote && delete -> "This removes the saved Privy credentials from this app. The wallet stays with Privy."
                        wallet.remote -> "This connection can be restored from Removed wallets."
                        details && wallet.recoverable -> "Android Keystore protects this wallet on your phone. Export an encrypted backup to recover it elsewhere."
                        details -> "The private key was created inside this phone’s secure hardware. Android can sign there, but cannot read or copy the key for a backup."
                        delete && wallet.recoverable -> "This erases the key on this device. You will need an existing backup and its passphrase to regain access."
                        delete -> "This permanently destroys the only signing key. Any assets or permissions still controlled by this address can become inaccessible."
                        else -> "The key stays on this phone. You can bring it back from Removed wallets."
                    })
                    if (delete && !wallet.remote) {
                        Row(Modifier.fillMaxWidth().toggleable(value = acknowledged, role = Role.Checkbox,
                            onValueChange = { acknowledged = it }), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = acknowledged, onCheckedChange = null)
                            Text(if (wallet.recoverable) "I have a backup or no longer need this wallet." else "I have moved everything this address controls.",
                                Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            dismissButton = if (details) null else {{ TextButton(onClick = { dialog = null }) { Text("Cancel") } }},
            confirmButton = {
                TextButton(enabled = !busy && (!delete || acknowledged || wallet.remote), onClick = {
                    dialog = null
                    if (details) return@TextButton
                    val applyChange = {
                        task {
                            withContext(Dispatchers.IO) {
                                if (delete) catalog.deleteRemoved(wallet.address) else catalog.remove(wallet.address)
                            }
                            refresh(); setResult(RESULT_OK)
                            message = if (delete && wallet.remote) "Privy connection forgotten." else if (delete) "Key deleted from this device." else "Wallet moved to Removed wallets."
                        }
                    }
                    if (delete) authorize("Permanently delete ${wallet.name}", approved = applyChange) else applyChange()
                }) {
                    Text(when { details -> "Done"; delete && wallet.remote -> "Forget"; delete -> "Delete key"; else -> "Remove" },
                        color = if (delete && acknowledged) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
                }
            })
    }

    @Composable private fun PrivyForm() {
        var appId by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }
        var walletId by remember { mutableStateOf("") }
        var authKey by remember { mutableStateOf("") }
        Text("Use your own Privy operator wallet. Setup signs an off-chain check. No SOL is spent.")
        OutlinedTextField(appId, { appId = it }, singleLine = true, label = { Text("Privy app ID") }, modifier = Modifier.fillMaxWidth())
        PasswordField("Privy app secret",secret) { secret = it }
        OutlinedTextField(walletId, { walletId = it }, singleLine = true, label = { Text("Privy wallet ID") },
            supportingText = { Text("Find the ID in your Privy dashboard under Wallets.") }, modifier = Modifier.fillMaxWidth())
        PasswordField("Authorization key (if required)",authKey) { authKey = it }
        Button(enabled = !busy && appId.isNotBlank() && walletId.isNotBlank() && secret.isNotBlank(), onClick = {
            authorize("Connect Privy wallet", approved = {
                val config = org.json.JSONObject().put("app_id",appId.trim()).put("app_secret",secret.trim())
                    .put("wallet_id",walletId.trim()).put("auth_key",authKey.trim()).toString().toByteArray()
                task {
                    try {
                        val address = withContext(Dispatchers.IO) { catalog.connectPrivy("Privy wallet",config) }
                        secret = ""; authKey = ""
                        refresh(); target = wallets.first { it.address == address }; setResult(RESULT_OK)
                        form = if (target?.active == true) Form.List else Form.Switch
                        message = "Privy signature verified."
                    } finally { config.fill(0) }
                }
            })
        }) { Text("Verify and connect") }
    }

    override fun onPause() {
        if (form == Form.Words) { revealed = ""; form = Form.List }
        super.onPause()
    }

    @Composable private fun PasswordField(label: String, value: String, hint: String? = null, change: (String) -> Unit) {
        OutlinedTextField(value, change, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
            supportingText = hint?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    }
    override fun onDestroy() { prompt?.cancel(); backupBytes = null; restoreBytes = null; super.onDestroy() }
}
