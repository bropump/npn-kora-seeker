package com.neiropay.seeker

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ClaimRelayActivity : ComponentActivity() {
    private lateinit var claim: CloudflareClaim
    private lateinit var nodeId: String
    private var pending by mutableStateOf<CloudflareClaim.Pending?>(null)
    private var busy by mutableStateOf("")
    private var error by mutableStateOf("")
    private var ready by mutableStateOf(false)
    private var inForeground = false
    private var linkedOrigin: String? = null
    private var browserCheck: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nodeId = intent.getStringExtra("node").orEmpty()
        if (runCatching { Listing.key(nodeId).size == 32 }.getOrDefault(false).not()) { finish(); return }
        claim = CloudflareClaim(this,nodeId)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent { NpnTheme { Content() } }
    }

    override fun onResume() {
        super.onResume()
        inForeground = true
        browserCheck?.cancel()
        if (!::claim.isInitialized || finishIfLinked()) return
        refresh()
    }

    override fun onPause() {
        inForeground = false
        super.onPause()
    }

    private fun finishIfLinked(): Boolean {
        val origin = linkedOrigin ?: return false
        if (inForeground && !isFinishing) {
            setResult(Activity.RESULT_OK,Intent().putExtra("origin",origin).putExtra("node",nodeId))
            finish()
        }
        return true
    }

    private fun refresh() = task(getString(R.string.ui_checking_cloudflare_claim)) {
        val p = withContext(Dispatchers.IO) { claim.pending() }
        pending = p
        ready = true
        if (p != null) {
            try {
                if (withContext(Dispatchers.IO) { claim.linkIfClaimed(p.origin) }) {
                    linkedOrigin = p.origin
                    finishIfLinked()
                }
            } finally {
                if (linkedOrigin == null) pending = withContext(Dispatchers.IO) { claim.pending() }
            }
        }
    }

    private fun task(label: String, work: suspend () -> Unit) {
        if (busy.isNotEmpty()) return
        busy = label
        error = ""
        lifecycleScope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (e: CloudflareClaim.Failure) { error = e.message.orEmpty() }
            catch (_: Exception) { error = getString(R.string.ui_couldn_t_finish_setup_check_your_connection) }
            finally { busy = "" }
        }
    }

    private fun browse(url: String): Boolean = try {
        // A Custom Tab uses the operator's browser session and provides a close button.
        val extras = Bundle().apply { putBinder("android.support.customtabs.extra.SESSION",null) }
        startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).putExtras(extras))
        true
    } catch (_: android.content.ActivityNotFoundException) {
        error = getString(R.string.ui_install_a_browser_to_open_cloudflare)
        false
    }

    private fun openClaim(p: CloudflareClaim.Pending) {
        if (!browse(p.url)) return
        browserCheck?.cancel()
        browserCheck = lifecycleScope.launch {
            // The browser owns sign-in. Record a completed claim even if the user
            // stays in its tab. Returning to the app always triggers a fresh check.
            var interval = 6_000L
            while (System.currentTimeMillis() + interval < p.expires) {
                delay(interval)
                if (inForeground) return@launch
                try {
                    if (withContext(Dispatchers.IO) { claim.linkIfClaimed(p.origin) }) {
                        linkedOrigin = p.origin
                        finishIfLinked()
                        return@launch
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch // Surface network errors on return, without hammering Cloudflare.
                }
                interval = (interval * 2).coerceAtMost(60_000L)
            }
        }
    }

    private fun prepare() = task(getString(R.string.ui_creating_your_relay)) {
        pending = withContext(Dispatchers.IO) { claim.prepare() }
        pending?.let(::openClaim)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    @Composable private fun Content() {
        val p = pending
        val available = busy.isEmpty()
        val expired = p != null && System.currentTimeMillis() >= p.expires
        val npn = LocalNpnColors.current
        Scaffold(topBar = {
            TopAppBar(title = { Text(getString(R.string.ui_cloudflare_relay)) }, navigationIcon = {
                IconButton(onClick = ::finish) { Icon(painterResource(R.drawable.ms_arrow_back),getString(R.string.ui_back)) }
            })
        }, bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                FlowRow(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = ::finish, enabled = available) { Text(if (p == null) getString(R.string.ui_cancel) else getString(R.string.ui_back)) }
                    if (p == null && ready) Button(onClick = ::prepare, enabled = available) { Text(getString(R.string.ui_accept_and_create_relay)) }
                    else if (p == null) OutlinedButton(onClick = { recreate() }, enabled = available) { Text(getString(R.string.ui_retry)) }
                    else if (!expired && p.url.isNotEmpty())
                        Button(onClick = { openClaim(p) }, enabled = available) { Text(getString(R.string.ui_open_cloudflare)) }
                    else if (p.claimed) Button(onClick = ::refresh, enabled = available) { Text(getString(R.string.ui_check_again)) }
                }
            }
        }) { inset ->
            Column(Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).npnHeroBackdrop(npn).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ms_dns), null, Modifier.size(32.dp), tint = npn.onHeroContainer)
                    Text(if (p == null) getString(R.string.ui_set_up_your_relay) else getString(R.string.ui_claim_your_relay), style = MaterialTheme.typography.headlineMedium,
                        color = npn.onHeroContainer)
                    Text(p?.origin?.removePrefix("https://") ?: getString(R.string.ui_this_creates_a_separate_cloudflare_account_for),
                        style = MaterialTheme.typography.bodyLarge, color = npn.heroSubtext)
                }
                if (p == null) {
                    Text(getString(R.string.ui_claim_it_within_one_hour_using_your))
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(getString(R.string.ui_installation_id),style = MaterialTheme.typography.labelLarge)
                            Text(nodeId.take(8) + "…" + nodeId.takeLast(8),style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Text(getString(R.string.ui_creating_a_relay_means_you_accept_cloudflare),
                        style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { browse(CloudflareClaim.TERMS) }) { Text(getString(R.string.ui_terms_of_service)) }
                        TextButton(onClick = { browse(CloudflareClaim.PRIVACY) }) { Text(getString(R.string.ui_privacy_policy)) }
                    }
                } else {
                    val time = DateTimeFormatter.ofPattern("HH:mm z").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(p.expires))
                    Text(when {
                        p.claimed -> getString(R.string.ui_cloudflare_confirmed_the_claim_checking_this_operator)
                        expired -> getString(R.string.ui_the_claim_window_ended_before_this_phone)
                        else -> getString(R.string.ui_finish_the_claim_in_cloudflare_by_then, time)
                    })
                    if (!expired && p.url.isNotEmpty())
                        OutlinedButton(onClick = ::refresh, enabled = available) { Text(getString(R.string.ui_check_again)) }
                    if (expired && !p.claimed) TextButton(onClick = {
                        task(getString(R.string.ui_clearing_expired_setup)) { withContext(Dispatchers.IO) { claim.forgetExpired() }; pending = null }
                    }, enabled = available) { Text(getString(R.string.ui_start_a_new_claim)) }
                }
                if (!available) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp),strokeWidth = 2.dp)
                    Text(busy)
                }
                if (error.isNotEmpty()) Text(error,color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
