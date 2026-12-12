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
import androidx.compose.runtime.saveable.rememberSaveable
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

private enum class Form { List, Create, Switch, Backup, Restore, RestoreChoice, ImportWords, Words, Privy, Cloud }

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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (form == Form.Cloud) outState.putBoolean("registerCloud",true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean("registerCloud") == true) form = Form.Cloud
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
                val remote = WalletCatalog.remote(row)
                MobileWallet(row.getString("name"), address, !row.has("alias") && !remote, address == active, row.optBoolean("removed"), remote, WalletCatalog.mayHavePhrase(row), if (row.optString("provider") == "gcp") "Google Cloud KMS" else "Privy")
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
            Form.Cloud -> "Google Cloud KMS"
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
                        onPrivy = { message = ""; form = Form.Privy },
                        onCloud = { message = ""; form = Form.Cloud })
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
                    Form.Cloud -> CloudForm()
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
            title = { Text(when { details -> wallet.name; delete && wallet.remote -> "Forget ${wallet.provider} connection?"; delete -> "Delete private key?"; else -> "Remove from list?" }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!details) Text(wallet.name, style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(wallet.address, style = MaterialTheme.typography.bodySmall.mono()) }
                    Text(when {
                        wallet.remote && details -> "${wallet.provider} holds the signing key. Reconnect through your provider."
                        wallet.remote && delete && wallet.provider == "Google Cloud KMS" -> "The signing key stays in Google Cloud. This deletes the phone credential. Revoke its public certificate in Google IAM too."
                        wallet.remote && delete -> "This removes the device credential. The wallet stays with ${wallet.provider}."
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
                            message = if (delete && wallet.remote) "Remote connection forgotten." else if (delete) "Key deleted from this device." else "Wallet moved to Removed wallets."
                        }
                    }
                    if (delete) authorize("Permanently delete ${wallet.name}", approved = applyChange) else applyChange()
                }) {
                    Text(when { details -> "Done"; delete && wallet.remote -> "Forget"; delete -> "Delete key"; else -> "Remove" },
                        color = if (delete && acknowledged) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
                }
            })
    }

    @Composable private fun CloudForm() {
        // Only public identifiers survive an activity restart in the Google console.
        var account by rememberSaveable { mutableStateOf("") }
        var version by rememberSaveable { mutableStateOf("") }
        var fields by rememberSaveable { mutableStateOf(false) }
        var parts by rememberSaveable { mutableStateOf(arrayOf("", "", "", "", "")) }
        var registering by rememberSaveable { mutableStateOf(false) }
        var file by rememberSaveable { mutableStateOf("") }
        var existing by rememberSaveable { mutableStateOf(false) }
        val wide = Modifier.fillMaxWidth()
        fun edit() { registering = false; file = ""; existing = false; message = "" }
        fun openGoogle(url: String) {
            try {
                startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            } catch (_: android.content.ActivityNotFoundException) {
                message = "Open Google Cloud Console in a browser."
            }
        }
        fun verify() {
            val email = account
            val path = version
            authorize("Verify Google Cloud wallet", approved = {
                task {
                    val address = withContext(Dispatchers.IO) { catalog.connectCloud(email,path) }
                    refresh()
                    target = wallets.first { it.address == address }
                    setResult(RESULT_OK)
                    form = if (target?.active == true) Form.List else Form.Switch
                    message = "Google verified the signature. No SOL spent."
                }
            })
        }
        if (!registering) {
            Text("Choose your signing key", style = MaterialTheme.typography.titleLarge)
            Text("Use an Ed25519 key in your own Google Cloud project. This phone connects directly to Google.")
            if (fields) {
                listOf("Project ID", "Location", "Key ring", "Key name", "Version number").forEachIndexed { index, label ->
                    OutlinedTextField(parts[index], { raw ->
                        val id = raw.trim()
                        if (id.length <= 128 && id.all { it.isLetterOrDigit() || it in "_-" }) {
                            parts = parts.copyOf().also { it[index] = id }
                            message = ""
                        } else message = "Enter the public name only."
                    }, enabled = !busy, singleLine = true, label = { Text(label) }, modifier = wide,
                        keyboardOptions = KeyboardOptions(keyboardType = if (index == 4) KeyboardType.Number else KeyboardType.Text))
                }
            } else {
                OutlinedTextField(version, { raw ->
                    val path = raw.trim()
                    if (path.length <= 768 && path.all { it.isLetterOrDigit() || it in "/_-:." }) {
                        version = path; message = ""
                    } else { version = ""; message = "Paste the public key version name only." }
                }, label = { Text("Key version name") }, modifier = wide, enabled = !busy, maxLines = 5,
                    supportingText = { Text("Copy the resource name from the key’s Versions tab.") })
            }
            TextButton(enabled = !busy, onClick = {
                if (fields) version = if (parts.all { it.isNotBlank() }) parts.joinToString("/") else ""
                else if (version.isNotBlank()) {
                    val segments = runCatching { CloudKms.resourceName(version).split("/") }.getOrNull()
                    parts = Array(5) { segments?.get(2*it+1) ?: "" }
                }
                fields = !fields; message = ""
            }) { Text(if (fields) "Paste key version instead" else "Enter details separately") }
            OutlinedTextField(account, { raw ->
                val email = raw.trim()
                if (email.length <= 160 && email.all { it.isLetterOrDigit() || it in "@.-" }) {
                    account = email; message = ""
                } else { account = ""; message = "Use the service account email only." }
            }, enabled = !busy, singleLine = true, label = { Text("Service account email") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = wide,
                supportingText = { Text("Use a dedicated account allowed to read the public key and sign with this key only.") })
            Button(modifier = wide, enabled = !busy && account.isNotBlank() &&
                (if (fields) parts.all { it.isNotBlank() } else version.isNotBlank()), onClick = {
                task {
                    val name = CloudKms.resourceName(if (fields) parts.joinToString("/") else version)
                    val email = account
                    existing = withContext(Dispatchers.IO) { CloudKms.registeredLocally(email,name) }
                    version = name
                    registering = true
                }
            }) { Text("Continue") }
            TextButton(enabled = !busy, onClick = { openGoogle("https://console.cloud.google.com/security/kms/keyrings") }) {
                Text("Find key in Google Cloud")
            }
            return
        }
        BackHandler(enabled = !busy) { edit() }
        val ids = version.split("/")
        Text("Link this phone", style = MaterialTheme.typography.titleLarge)
        FilledTonalButton(enabled = !busy, onClick = { edit() }) { Text("Change key or account") }
        Text("Key " + ids[7] + " · Version " + ids[9], style = MaterialTheme.typography.titleMedium)
        SelectionContainer { Text(account) }
        if (existing || file.isNotEmpty()) {
            if (file.isNotEmpty()) {
                Text("In Google Cloud, select this service account. Choose Keys → Add key → Upload existing key.")
                Text("Upload " + file + " from Downloads, then return here.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(modifier = wide, enabled = !busy, onClick = {
                    openGoogle(CloudKms.iamUrl(account,version))
                }) { Text("Open Google Cloud") }
            } else {
                Text("This phone has a certificate. Verify your connection or save it again if you still need to register it.")
            }
            Button(modifier = wide, enabled = !busy, onClick = { verify() }) { Text("Verify wallet") }
            Text("Checks an off-chain signature. No SOL spent. You’ll review the address before switching.",
                style = MaterialTheme.typography.bodySmall)
        } else {
            Text("Save this phone’s public certificate, then register it with Google. The private credential stays in Android Keystore.")
        }
        val save = {
            authorize("Save public certificate", approved = {
                task {
                    file = withContext(Dispatchers.IO) { CloudKms.saveCertificate(applicationContext,account,version) }
                }
            })
        }
        if (existing || file.isNotEmpty()) {
            TextButton(enabled = !busy, onClick = save) { Text("Save public certificate again") }
        } else {
            Button(modifier = wide, enabled = !busy, onClick = save) { Text("Save to Downloads") }
            Text("Google must allow public key uploads for this account.", style = MaterialTheme.typography.bodySmall)
        }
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
