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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
    private var pendingExport: Pair<String, ByteArray>? = null // Address and encrypted document only.
    private var restoreBytes: ByteArray? = null
    private var prompt: CancellationSignal? = null
    private var loaded by mutableStateOf(false)

    private val createDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val export = pendingExport
        pendingExport = null
        if (uri == null) { message = getString(R.string.ui_backup_canceled); return@registerForActivityResult }
        if (export == null) { message = getString(R.string.ui_open_the_wallet_and_export_again); return@registerForActivityResult }
        task {
            withContext(Dispatchers.IO) {
                val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException(getString(R.string.ui_could_not_open_backup_file))
                out.use { it.write(export.second) }
                exportHistory().edit().putBoolean(export.first, true).apply()
            }
            message = getString(R.string.ui_encrypted_backup_saved)
        }
    }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            restoreBytes = withContext(Dispatchers.IO) {
                val input = contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.ui_could_not_read_backup))
                input.use { stream ->
                    val result = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        require(result.size() + count <= WalletBackup.MAX_FILE) { getString(R.string.ui_choose_an_npn_wallet_backup) }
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
            catch (_: AEADBadTagException) { message = getString(R.string.ui_incorrect_passphrase_or_damaged_backup) }
            catch (_: org.json.JSONException) { message = getString(R.string.ui_could_not_read_the_wallet_data) }
            catch (e: Exception) { message = e.localizedMessage ?: getString(R.string.ui_wallet_operation_failed) }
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
            Form.List -> getString(R.string.ui_operator_wallets)
            Form.Create -> getString(R.string.ui_create_wallet)
            Form.Switch -> getString(R.string.ui_switch_wallet)
            Form.Backup -> getString(R.string.ui_export_wallet)
            Form.Restore, Form.RestoreChoice, Form.ImportWords -> getString(R.string.ui_restore_wallet)
            Form.Words -> getString(R.string.ui_recovery_phrase)
            Form.Privy -> getString(R.string.ui_connect_privy)
            Form.Cloud -> "Google Cloud KMS"
        }
        val notifications = remember { SnackbarHostState() }
        LaunchedEffect(message,form) {
            if (form == Form.List && message.isNotEmpty()) notifications.showSnackbar(message, withDismissAction = true)
        }
        Scaffold(snackbarHost = { SnackbarHost(notifications) }, topBar = {
            TopAppBar(title = { Text(title) }, navigationIcon = {
                IconButton(onClick = ::goBack, enabled = !busy) { Icon(painterResource(R.drawable.ms_arrow_back), getString(R.string.ui_back)) }
            })
        }) { padding ->
            val scroll = rememberScrollState()
            LaunchedEffect(form, message) {
                if (form != Form.List || message.isBlank()) scroll.scrollTo(0)
            }
            Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scroll).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (form != Form.List && message.isNotEmpty()) Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                when (form) {
                    Form.List -> if (loaded) WalletList(wallets, busy, onAction = { wallet, action ->
                        target = wallet
                        message = ""
                        when (action) {
                            WalletAction.Select -> form = Form.Switch
                            WalletAction.Export -> form = Form.Backup
                            WalletAction.Phrase -> authorize(getString(R.string.ui_show_recovery_phrase), approved = {
                                task {
                                    val phrase = withContext(Dispatchers.IO) { catalog.recoveryPhrase(wallet.address) }
                                    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                                        revealed = phrase; form = Form.Words
                                    }
                                }
                            })
                            WalletAction.Restore -> task {
                                withContext(Dispatchers.IO) { catalog.restoreToList(wallet.address) }
                                refresh(); setResult(RESULT_OK); message = getString(R.string.ui_restored_to_wallet_list)
                            }
                            else -> dialog = action
                        }
                    }, onCreate = { message = ""; form = Form.Create },
                        onImport = { message = ""; form = Form.RestoreChoice },
                        onPrivy = { message = ""; form = Form.Privy },
                        onCloud = { message = ""; form = Form.Cloud })
                    Form.Create, Form.Restore -> key(form) {
                        val restore = form == Form.Restore
                        var name by remember { mutableStateOf(getString(R.string.ui_wallet_2, wallets.size + 1)) }
                        var pass by remember { mutableStateOf("") }
                        OutlinedTextField(name, { if (it.length <= 48) name = it }, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_wallet_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (restore) PasswordField(getString(R.string.ui_backup_passphrase), pass) { pass = it }
                        else Text(getString(R.string.ui_android_keystore_protects_your_wallet_back_it))
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && name.isNotBlank() && (!restore || pass.isNotEmpty()), onClick = {
                            val titleText = name.trim()
                            if (restore) {
                                val file = restoreBytes ?: return@Button
                                val password = pass.toCharArray(); pass = ""
                                task {
                                    try { withContext(Dispatchers.IO) { catalog.restore(titleText, file, password) } }
                                    finally { password.fill('\u0000') }
                                    restoreBytes = null; refresh(); form = Form.List; setResult(RESULT_OK)
                                    message = getString(R.string.ui_wallet_restored)
                                }
                            } else task {
                                withContext(Dispatchers.IO) { catalog.create(titleText) }
                                refresh(); form = Form.List; setResult(RESULT_OK)
                                message = getString(R.string.ui_wallet_created_open_its_menu_to_back)
                            }
                        }) { Text(if (restore) getString(R.string.ui_restore_wallet) else getString(R.string.ui_create_wallet)) }
                    }
                    Form.Words -> {
                        LaunchedEffect(Unit) { kotlinx.coroutines.delay(60_000); if (form == Form.Words) goBack() }
                        Text(getString(R.string.ui_write_these_words_down_in_order_anyone))
                        Text(revealed, style = MaterialTheme.typography.titleMedium)
                        Button(onClick = ::goBack) { Text(getString(R.string.ui_done)) }
                    }
                    Form.RestoreChoice -> {
                        Button(onClick = { openDocument.launch(arrayOf("*/*")) }) { Text(getString(R.string.ui_open_encrypted_backup)) }
                        OutlinedButton(onClick = { form = Form.ImportWords }) { Text(getString(R.string.ui_enter_recovery_phrase)) }
                    }
                    Form.ImportWords -> {
                        var words by remember { mutableStateOf("") }
                        var name by remember { mutableStateOf(getString(R.string.ui_wallet_2, wallets.size + 1)) }
                        OutlinedTextField(name, { if (it.length <= 48) name = it }, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_wallet_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        PasswordField(getString(R.string.ui_12_or_24_recovery_words), words) { words = it }
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && words.isNotBlank() && name.isNotBlank(), onClick = {
                            val bytes = words.trim().toByteArray(); words = ""
                            task {
                                try { withContext(Dispatchers.IO) { catalog.restorePhrase(name,bytes) } }
                                finally { bytes.fill(0) }
                                refresh(); form = Form.List; setResult(RESULT_OK); message = getString(R.string.ui_wallet_restored)
                            }
                        }) { Text(getString(R.string.ui_restore_wallet)) }
                    }
                    Form.Privy -> PrivyForm()
                    Form.Cloud -> CloudForm()
                    Form.Switch -> target?.let { wallet ->
                        Text(wallet.name, style = MaterialTheme.typography.titleMedium)
                        Text(wallet.address)
                        Text(getString(R.string.ui_kora_will_use_this_wallet_the_next))
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                            authorize(getString(R.string.ui_use_for_kora, wallet.name), approved = {
                                task {
                                    withContext(Dispatchers.IO) { catalog.select(wallet.address) }
                                    refresh(); form = Form.List; setResult(RESULT_OK); message = getString(R.string.ui_active_wallet_changed)
                                }
                            })
                        }) { Text(getString(R.string.ui_use_this_wallet)) }
                    }
                    Form.Backup -> target?.let { wallet ->
                        var pass by remember { mutableStateOf("") }
                        var confirm by remember { mutableStateOf("") }
                        Text(wallet.name, style = MaterialTheme.typography.titleMedium)
                        Text(getString(R.string.ui_choose_where_to_save_the_encrypted_file))
                        PasswordField(getString(R.string.ui_backup_passphrase), pass, getString(R.string.ui_use_a_long_unique_passphrase_at_least)) { pass = it }
                        PasswordField(getString(R.string.ui_confirm_passphrase), confirm) { confirm = it }
                        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && pass.length >= 8 && pass == confirm, onClick = {
                            val password = pass.toCharArray()
                            pass = ""; confirm = ""
                            authorize(getString(R.string.ui_export, wallet.name), approved = {
                                task {
                                    try { pendingExport = wallet.address to withContext(Dispatchers.IO) { catalog.backup(wallet.address, password) } }
                                    finally { password.fill('\u0000') }
                                    form = Form.List
                                    createDocument.launch("NPN-${wallet.address.take(8)}.npn-wallet")
                                }
                            }, canceled = { password.fill('\u0000') })
                        }) { Text(getString(R.string.ui_verify_and_save_backup)) }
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
            title = { Text(when { details -> wallet.name; delete && wallet.remote -> getString(R.string.ui_forget_connection_2, wallet.provider); delete -> getString(R.string.ui_delete_private_key); else -> getString(R.string.ui_remove_from_list_2) }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!details) Text(wallet.name, style = MaterialTheme.typography.titleSmall)
                    SelectionContainer { Text(wallet.address, style = MaterialTheme.typography.bodySmall.mono()) }
                    Text(when {
                        wallet.remote && details -> getString(R.string.ui_holds_the_signing_key_reconnect_through_your, wallet.provider)
                        wallet.remote && delete && wallet.provider == "Google Cloud KMS" -> getString(R.string.ui_the_signing_key_stays_in_google_cloud)
                        wallet.remote && delete -> getString(R.string.ui_this_removes_the_device_credential_the_wallet, wallet.provider)
                        wallet.remote -> getString(R.string.ui_this_connection_can_be_restored_from_removed)
                        details && wallet.recoverable -> getString(R.string.ui_android_keystore_protects_this_wallet_on_your)
                        details -> getString(R.string.ui_the_private_key_was_created_inside_this)
                        delete && wallet.recoverable -> getString(R.string.ui_this_erases_the_key_on_this_device)
                        delete -> getString(R.string.ui_this_permanently_destroys_the_only_signing_key)
                        else -> getString(R.string.ui_the_key_stays_on_this_phone_you)
                    })
                    if (delete && !wallet.remote) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = acknowledged, role = Role.Checkbox,
                            onValueChange = { acknowledged = it }), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = acknowledged, onCheckedChange = null)
                            Text(if (wallet.recoverable) getString(R.string.ui_i_have_a_backup_or_no_longer) else getString(R.string.ui_i_have_moved_everything_this_address_controls),
                                Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            dismissButton = if (details) null else {{ TextButton(onClick = { dialog = null }) { Text(getString(R.string.ui_cancel)) } }},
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
                            message = if (delete && wallet.remote) getString(R.string.ui_remote_connection_forgotten) else if (delete) getString(R.string.ui_key_deleted_from_this_device) else getString(R.string.ui_wallet_moved_to_removed_wallets)
                        }
                    }
                    if (delete) authorize(getString(R.string.ui_permanently_delete, wallet.name), approved = applyChange) else applyChange()
                }) {
                    Text(when { details -> getString(R.string.ui_done); delete && wallet.remote -> getString(R.string.ui_forget); delete -> getString(R.string.ui_delete_key); else -> getString(R.string.ui_remove) },
                        color = if (delete && !busy && (acknowledged || wallet.remote)) MaterialTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified)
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
                message = getString(R.string.ui_open_google_cloud_console_in_a_browser)
            }
        }
        fun verify() {
            val email = account
            val path = version
            authorize(getString(R.string.ui_verify_google_cloud_wallet), approved = {
                task {
                    val address = withContext(Dispatchers.IO) { catalog.connectCloud(email,path) }
                    refresh()
                    target = wallets.first { it.address == address }
                    setResult(RESULT_OK)
                    form = if (target?.active == true) Form.List else Form.Switch
                    message = getString(R.string.ui_google_verified_the_signature_no_sol_spent)
                }
            })
        }
        if (!registering) {
            Text(getString(R.string.ui_choose_your_signing_key), style = MaterialTheme.typography.titleLarge)
            Text(getString(R.string.ui_use_an_ed25519_key_in_your_own))
            if (fields) {
                listOf(getString(R.string.ui_project_id), "Location", getString(R.string.ui_key_ring), getString(R.string.ui_key_name), getString(R.string.ui_version_number)).forEachIndexed { index, label ->
                    OutlinedTextField(parts[index], { raw ->
                        val id = raw.trim()
                        if (id.length <= 128 && id.all { it.isLetterOrDigit() || it in "_-" }) {
                            parts = parts.copyOf().also { it[index] = id }
                            message = ""
                        } else message = getString(R.string.ui_enter_the_public_name_only)
                    }, enabled = !busy, singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(label) }, modifier = wide,
                        keyboardOptions = KeyboardOptions(keyboardType = if (index == 4) KeyboardType.Number else KeyboardType.Text))
                }
            } else {
                OutlinedTextField(version, { raw ->
                    val path = raw.trim()
                    if (path.length <= 768 && path.all { it.isLetterOrDigit() || it in "/_-:." }) {
                        version = path; message = ""
                    } else { version = ""; message = getString(R.string.ui_paste_the_public_key_version_name_only) }
                }, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_key_version_name)) }, modifier = wide, enabled = !busy, maxLines = 5,
                    supportingText = { Text(getString(R.string.ui_copy_the_resource_name_from_the_key)) })
            }
            TextButton(enabled = !busy, onClick = {
                if (fields) version = if (parts.all { it.isNotBlank() }) parts.joinToString("/") else ""
                else if (version.isNotBlank()) {
                    val segments = runCatching { CloudKms.resourceName(version).split("/") }.getOrNull()
                    parts = Array(5) { segments?.get(2*it+1) ?: "" }
                }
                fields = !fields; message = ""
            }) { Text(if (fields) getString(R.string.ui_paste_key_version_instead) else getString(R.string.ui_enter_details_separately)) }
            OutlinedTextField(account, { raw ->
                val email = raw.trim()
                if (email.length <= 160 && email.all { it.isLetterOrDigit() || it in "@.-" }) {
                    account = email; message = ""
                } else { account = ""; message = getString(R.string.ui_use_the_service_account_email_only) }
            }, enabled = !busy, singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_service_account_email)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = wide,
                supportingText = { Text(getString(R.string.ui_use_a_dedicated_account_allowed_to_read)) })
            Button(modifier = wide, enabled = !busy && account.isNotBlank() &&
                (if (fields) parts.all { it.isNotBlank() } else version.isNotBlank()), onClick = {
                task {
                    val name = CloudKms.resourceName(if (fields) parts.joinToString("/") else version)
                    val email = account
                    existing = withContext(Dispatchers.IO) { CloudKms.registeredLocally(email,name) }
                    version = name
                    registering = true
                }
            }) { Text(getString(R.string.ui_continue)) }
            TextButton(enabled = !busy, onClick = { openGoogle("https://console.cloud.google.com/security/kms/keyrings") }) {
                Text(getString(R.string.ui_find_key_in_google_cloud))
            }
            return
        }
        BackHandler(enabled = !busy) { edit() }
        val ids = version.split("/")
        Text(getString(R.string.ui_link_this_phone), style = MaterialTheme.typography.titleLarge)
        FilledTonalButton(enabled = !busy, onClick = { edit() }) { Text(getString(R.string.ui_change_key_or_account)) }
        Text(getString(R.string.ui_key) + ids[7] + getString(R.string.ui_version) + ids[9], style = MaterialTheme.typography.titleMedium)
        SelectionContainer { Text(account) }
        if (existing || file.isNotEmpty()) {
            if (file.isNotEmpty()) {
                Text(getString(R.string.ui_in_google_cloud_select_this_service_account))
                Text(getString(R.string.ui_upload) + file + getString(R.string.ui_from_downloads_then_return_here), style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(modifier = wide, enabled = !busy, onClick = {
                    openGoogle(CloudKms.iamUrl(account,version))
                }) { Text(getString(R.string.ui_open_google_cloud)) }
            } else {
                Text(getString(R.string.ui_this_phone_has_a_certificate_verify_your))
            }
            Button(modifier = wide, enabled = !busy, onClick = { verify() }) { Text(getString(R.string.ui_verify_wallet)) }
            Text(getString(R.string.ui_checks_an_off_chain_signature_no_sol),
                style = MaterialTheme.typography.bodySmall)
        } else {
            Text(getString(R.string.ui_save_this_phone_s_public_certificate_then))
        }
        val save = {
            authorize(getString(R.string.ui_save_public_certificate), approved = {
                task {
                    file = withContext(Dispatchers.IO) { CloudKms.saveCertificate(applicationContext,account,version) }
                }
            })
        }
        if (existing || file.isNotEmpty()) {
            TextButton(enabled = !busy, onClick = save) { Text(getString(R.string.ui_save_public_certificate_again)) }
        } else {
            Button(modifier = wide, enabled = !busy, onClick = save) { Text(getString(R.string.ui_save_to_downloads)) }
            Text(getString(R.string.ui_google_must_allow_public_key_uploads_for), style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable private fun PrivyForm() {
        var appId by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }
        var walletId by remember { mutableStateOf("") }
        var authKey by remember { mutableStateOf("") }
        Text(getString(R.string.ui_privy_signs_a_test_message_this_costs))
        OutlinedTextField(appId, { appId = it }, enabled = !busy, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_privy_app_id)) }, modifier = Modifier.fillMaxWidth())
        PasswordField(getString(R.string.ui_privy_app_secret),secret) { secret = it }
        OutlinedTextField(walletId, { walletId = it }, enabled = !busy, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(getString(R.string.ui_privy_wallet_id)) },
            supportingText = { Text(getString(R.string.ui_find_the_id_in_your_privy_dashboard)) }, modifier = Modifier.fillMaxWidth())
        PasswordField(getString(R.string.ui_authorization_key_if_required),authKey) { authKey = it }
        Button(modifier = Modifier.fillMaxWidth(), enabled = !busy && appId.isNotBlank() && walletId.isNotBlank() && secret.isNotBlank(), onClick = {
            authorize(getString(R.string.ui_connect_privy_wallet), approved = {
                val config = org.json.JSONObject().put("app_id",appId.trim()).put("app_secret",secret.trim())
                    .put("wallet_id",walletId.trim()).put("auth_key",authKey.trim()).toString().toByteArray()
                task {
                    try {
                        val address = withContext(Dispatchers.IO) { catalog.connectPrivy(getString(R.string.ui_privy_wallet),config) }
                        secret = ""; authKey = ""
                        refresh(); target = wallets.first { it.address == address }; setResult(RESULT_OK)
                        form = if (target?.active == true) Form.List else Form.Switch
                        message = getString(R.string.ui_privy_signature_verified)
                    } finally { config.fill(0) }
                }
            })
        }) { Text(getString(R.string.ui_verify_and_connect)) }
    }

    override fun onPause() {
        if (form == Form.Words) { revealed = ""; form = Form.List }
        super.onPause()
    }

    @Composable private fun PasswordField(label: String, value: String, hint: String? = null, change: (String) -> Unit) {
        OutlinedTextField(value, change, enabled = !busy, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = MaterialTheme.shapes.medium, label = { Text(label) },
            supportingText = hint?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
    }
    override fun onDestroy() { prompt?.cancel(); pendingExport = null; restoreBytes = null; super.onDestroy() }
}
