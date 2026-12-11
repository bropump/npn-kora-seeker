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

    private fun refresh() = task("Checking Cloudflare claim") {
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
            catch (_: Exception) { error = "Couldn’t finish setup. Check your connection and try again." }
            finally { busy = "" }
        }
    }

    private fun browse(url: String): Boolean = try {
        // A Custom Tab uses the operator's browser session and provides a close button.
        val extras = Bundle().apply { putBinder("android.support.customtabs.extra.SESSION",null) }
        startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).putExtras(extras))
        true
    } catch (_: android.content.ActivityNotFoundException) {
        error = "Install a browser to open Cloudflare."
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

    private fun prepare() = task("Creating your relay") {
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
            TopAppBar(title = { Text("Cloudflare relay") }, navigationIcon = {
                IconButton(onClick = ::finish) { Icon(painterResource(R.drawable.ms_arrow_back),"Back") }
            })
        }, bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                FlowRow(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = ::finish, enabled = available) { Text(if (p == null) "Cancel" else "Back") }
                    if (p == null && ready) Button(onClick = ::prepare, enabled = available) { Text("Accept and create relay") }
                    else if (p == null) OutlinedButton(onClick = { recreate() }, enabled = available) { Text("Retry") }
                    else if (!expired && p.url.isNotEmpty())
                        Button(onClick = { openClaim(p) }, enabled = available) { Text("Open Cloudflare") }
                    else if (p.claimed) Button(onClick = ::refresh, enabled = available) { Text("Check again") }
                }
            }
        }) { inset ->
            Column(Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).npnHeroBackdrop(npn).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(painterResource(R.drawable.ms_dns), null, Modifier.size(32.dp), tint = npn.onHeroContainer)
                    Text(if (p == null) "Set up your relay" else "Claim your relay", style = MaterialTheme.typography.headlineMedium,
                        color = npn.onHeroContainer)
                    Text(p?.origin?.removePrefix("https://") ?: "This creates a separate Cloudflare account for this Worker.",
                        style = MaterialTheme.typography.bodyLarge, color = npn.heroSubtext)
                }
                if (p == null) {
                    Text("Claim it within one hour using your usual Cloudflare login. It will appear as another account in your dashboard.")
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Installation ID",style = MaterialTheme.typography.labelLarge)
                            Text(nodeId.take(8) + "…" + nodeId.takeLast(8),style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Text("Creating a relay means you accept Cloudflare’s Terms of Service and Privacy Policy.",
                        style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { browse(CloudflareClaim.TERMS) }) { Text("Terms of Service") }
                        TextButton(onClick = { browse(CloudflareClaim.PRIVACY) }) { Text("Privacy Policy") }
                    }
                } else {
                    val time = DateTimeFormatter.ofPattern("HH:mm z").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(p.expires))
                    Text(when {
                        p.claimed -> "Cloudflare confirmed the claim. Checking this operator’s relay."
                        expired -> "The claim window ended before this phone could confirm it."
                        else -> "Finish the claim in Cloudflare by $time, then close the browser tab. Your phone will check it automatically."
                    })
                    if (!expired && p.url.isNotEmpty())
                        OutlinedButton(onClick = ::refresh, enabled = available) { Text("Check again") }
                    if (expired && !p.claimed) TextButton(onClick = {
                        task("Clearing expired setup") { withContext(Dispatchers.IO) { claim.forgetExpired() }; pending = null }
                    }, enabled = available) { Text("Start a new claim") }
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
