package com.neiropay.seeker

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import javax.net.ssl.HttpsURLConnection

/** Private, local provisioner. Credentials are scoped to a newly created preview account. */
internal class CloudflareClaim(context: Context, private val node: String) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("cloudflare-claim", Context.MODE_PRIVATE)

    companion object {
        const val TERMS = "https://www.cloudflare.com/terms/"
        const val PRIVACY = "https://www.cloudflare.com/privacypolicy/"
        private const val API = "https://api.cloudflare.com/client/v4"
        private const val SCRIPT = "npn-seeker"
        private val serial = Any()

        fun forgetSetup(context: Context) = synchronized(serial) {
            PhoneRelay.remember(context, "")
            check(context.getSharedPreferences("cloudflare-claim",Context.MODE_PRIVATE).edit().clear().commit())
        }

    }

    class Failure(message: String) : Exception(message)
    data class Pending(val origin: String, val url: String, val expires: Long, val claimed: Boolean)
    private fun asPending(entry: JSONObject): Pending {
        val deadline = entry.getLong("expires")
        if (deadline <= System.currentTimeMillis() && entry.has("claim")) {
            entry.remove("claim")
            SettingsVault.save(prefs,entry)
        }
        return Pending(entry.getString("origin"),entry.optString("claim"),deadline,entry.optBoolean("claimed"))
    }
    private data class Reply(val status: Int, val json: JSONObject)

    private fun load(): JSONObject {
        val entry = SettingsVault.load(prefs)
        if (entry.length() == 0) return entry
        if (entry.has("node") && entry.getString("node") != node) throw Failure("This Cloudflare setup belongs to another installation.")
        if (!entry.has("node") && !entry.has("wallet")) throw Failure("The saved relay setup is incomplete. Check your existing Cloudflare account.")
        return entry
    }

    fun pending(): Pending? = synchronized(serial) {
        val entry = load()
        if (!entry.optBoolean("deployed")) return@synchronized null
        asPending(entry)
    }

    private fun http(url: String, method: String = "GET", token: String = "", data: ByteArray? = null,
                     contentType: String = "application/json"): Reply {
        require(token.isEmpty() || url.startsWith("$API/accounts/"))
        val connection = URL(url).openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = method
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 35_000
            connection.setRequestProperty("User-Agent","NPN-Kora-Seeker/" + BuildConfig.VERSION_NAME)
            if (token.isNotEmpty()) connection.setRequestProperty("Authorization","Bearer $token")
            if (data != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type",contentType)
                connection.setFixedLengthStreamingMode(data.size)
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { it.readNBytes(131073) } ?: byteArrayOf()
            if (bytes.size > 131072) throw Failure("Cloudflare returned an oversized response.")
            val json = runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrElse { JSONObject() }
            return Reply(status,json)
        } finally { connection.disconnect() }
    }

    private fun Reply.success(action: String): JSONObject {
        if (status !in 200..299 || !json.optBoolean("success")) {
            val code = json.optJSONArray("errors")?.optJSONObject(0)?.optInt("code")
            throw Failure(if (status == 429) "Cloudflare is rate limiting setup. Try again later."
                else "Cloudflare could not $action (HTTP $status${code?.let { ", code $it" } ?: ""}).")
        }
        return json
    }

    private fun jsonPost(url: String, body: JSONObject, action: String): JSONObject =
        http(url, "POST", data = body.toString().toByteArray()).success(action).getJSONObject("result")

    private fun create(): JSONObject {
        val challenge = jsonPost("$API/provisioning/previews/challenge", JSONObject(), "start setup")
        val k = challenge.getInt("k")
        val g = challenge.getInt("g")
        val seed = Base64.decode(challenge.getString("seed"), Base64.URL_SAFE or Base64.NO_WRAP)
        if (seed.size != 32 || k !in 1..65536 || g <= 0 || k.toLong()*g > 64_000_000L)
            throw Failure("Cloudflare returned an unsupported setup challenge.")
        val digest = MessageDigest.getInstance("SHA-256")
        var hash = digest.digest(seed)
        val checkpoints = ByteArray((k+1)*32)
        hash.copyInto(checkpoints)
        repeat(k) { segment ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            repeat(g) { digest.update(hash); digest.digest(hash,0,32) }
            hash.copyInto(checkpoints,(segment+1)*32)
        }
        val payload = JSONObject().put("termsOfService",TERMS).put("privacyPolicy",PRIVACY)
            .put("acceptTermsOfService","yes").put("challengeToken",challenge.getString("challengeToken"))
            .put("solution",JSONObject().put("checkpoints",Base64.encodeToString(checkpoints,Base64.NO_WRAP)))
        val res = jsonPost("$API/provisioning/previews",payload,"create the relay account")
        val account = res.getJSONObject("account")
        val claim = res.getJSONObject("claim")
        val link = Uri.parse(claim.getString("url"))
        require(link.scheme == "https" && link.encodedAuthority == "dash.cloudflare.com" &&
            link.path == "/claim-preview" && !link.getQueryParameter("claimToken").isNullOrEmpty() && link.fragment == null)
        val expires = Instant.parse(claim.getString("expiresAt")).toEpochMilli()
        require(expires > System.currentTimeMillis() && account.getString("id").matches(Regex("[a-f0-9]{32}")))
        return JSONObject().put("node",node).put("account",account.getString("id"))
            .put("token",account.getString("apiToken")).put("claim",link.toString()).put("expires",expires)
    }

    private fun metadata(deploymentId: String): JSONObject {
        val bindings = JSONArray()
        for ((name,klass) in listOf("RELAY" to "OperatorRelay","OWNER" to "PersonalOwner"))
            bindings.put(JSONObject().put("type","durable_object_namespace").put("name",name).put("class_name",klass))
        bindings.put(JSONObject().put("type","ratelimit").put("name","LIMIT").put("namespace_id","883024")
            .put("simple",JSONObject().put("limit",120).put("period",60)))
        bindings.put(JSONObject().put("type","plain_text").put("name","OWNER_NODE").put("text",node))
        bindings.put(JSONObject().put("type","plain_text").put("name","NPN_DEPLOYMENT_ID").put("text",deploymentId))
        return JSONObject().put("main_module","worker.mjs").put("compatibility_date","2026-03-01")
            .put("compatibility_flags",JSONArray().put("nodejs_compat")).put("bindings",bindings)
            .put("migrations",JSONObject().put("new_tag","personal-v1").put("steps",JSONArray().put(
                JSONObject().put("new_sqlite_classes",JSONArray().put("PersonalOwner").put("OperatorRelay")))))
    }

    private fun deploy(entry: JSONObject): String {
        val token = entry.getString("token")
        val base = "$API/accounts/${entry.getString("account")}/workers"
        val script = "$base/scripts/$SCRIPT"
        // A retry can follow a successful upload whose response was lost. Never overwrite another script.
        val existing = http("$script/settings",token=token)
        if (existing.status == 404) {
            val deploymentId = java.util.UUID.randomUUID().toString()
            entry.put("deploymentId", deploymentId)
            SettingsVault.save(prefs,entry)
            val body = app.assets.open("cloudflare/personal-worker.mjs").bufferedReader().use { it.readText() }
            val boundary = "npn-" + java.util.UUID.randomUUID()
            val parts = "--$boundary\r\nContent-Disposition: form-data; name=\"metadata\"\r\nContent-Type: application/json\r\n\r\n" +
                metadata(deploymentId).toString() + "\r\n--$boundary\r\nContent-Disposition: form-data; name=\"worker.mjs\"; filename=\"worker.mjs\"\r\n" +
                "Content-Type: application/javascript+module\r\n\r\n$body\r\n--$boundary--\r\n"
            http(script,"PUT",token,parts.toByteArray(),"multipart/form-data; boundary=$boundary").success("upload the relay")
        } else {
            val bindings = existing.success("check the existing relay").getJSONObject("result").getJSONArray("bindings")
            if ((0 until bindings.length()).none { i -> bindings.getJSONObject(i).let {
                    it.optString("type") == "plain_text" && ((it.optString("name") == "OWNER_NODE" && it.optString("text") == node) ||
                        (!entry.has("node") && entry.has("wallet") && it.optString("name") == "OWNER_WALLET" && it.optString("text") == entry.getString("wallet"))) } })
                throw Failure("This Worker name is already in use for a different relay.")
            val sameDeployment = (0 until bindings.length()).map(bindings::getJSONObject).any {
                it.optString("type") == "plain_text" && when (it.optString("name")) {
                    "NPN_DEPLOYMENT_ID" -> entry.has("deploymentId") && it.optString("text") == entry.getString("deploymentId")
                    "NPN_SETUP_CHECK" -> RelayOwnership.matches(entry.optString("setupDigest"), it.optString("text"))
                    else -> false
                }
            }
            if (!sameDeployment) throw Failure("A different Worker already uses this address.")

        }
        val domain = http("$base/subdomain",token=token).success("get the relay address").getJSONObject("result").getString("subdomain")
        val origin = "https://$SCRIPT.$domain.workers.dev"
        require(PersonalTunnel.isOrigin(origin))
        val route = http("$script/subdomain",token=token).success("check the public address").getJSONObject("result")
        if (!route.optBoolean("enabled")) http("$script/subdomain","POST",token,
            JSONObject().put("enabled",true).put("previews_enabled",false).toString().toByteArray()).success("enable the public address")
        return origin
    }

    // Only called after the operator accepts both policies. Reuse an unexpired partial deployment on retry.
    fun prepare(): Pending = synchronized(serial) {
        require(Listing.key(node).size == 32 && RelayIdentity.get(app).id == node)
        var entry = load()
        if (entry.optBoolean("deployed")) throw Failure("A relay is already waiting for you.")
        if (entry.length() > 0 && entry.optLong("expires") <= System.currentTimeMillis())
            throw Failure("This setup expired. Remove the expired setup before creating another.")
        if (entry.length() == 0) {
            entry = create()
            SettingsVault.save(prefs,entry)
        }
        val origin = deploy(entry)
        entry.put("origin",origin).put("deployed",true).remove("token")
        SettingsVault.save(prefs,entry)
        asPending(entry)
    }

    // A public Worker can answer before a claim. Only Cloudflare can confirm the
    // private claim issued for the account this installation provisioned.
    fun linkIfClaimed(origin: String): Boolean = synchronized(serial) {
        val entry = load()
        require(entry.optBoolean("deployed") && origin == entry.getString("origin") && PersonalTunnel.isOrigin(origin))
        val p = asPending(entry)
        if (!p.claimed) {
            if (p.url.isEmpty()) return@synchronized false
            val link = Uri.parse(p.url)
            require(link.scheme == "https" && link.encodedAuthority == "dash.cloudflare.com" && link.path == "/claim-preview")
            val token = requireNotNull(link.getQueryParameter("claimToken")).also { require(it.isNotBlank()) }
            val statusUrl = Uri.parse("$API/provisioning/previews/claims").buildUpon().appendPath(token).build().toString()
            val res = http(statusUrl)
            when (RelayOwnership.claimStatus(res.status, res.json, entry.getString("account"))) {
                RelayOwnership.Status.PENDING -> return@synchronized false
                RelayOwnership.Status.UNKNOWN -> throw Failure("Cloudflare couldn’t confirm this claim (HTTP ${res.status}). Try again.")
                RelayOwnership.Status.CLAIMED -> {
                    entry.put("claimed",true).remove("claim")
                    SettingsVault.save(prefs,entry)
                }
            }
        }
        val res = http("$origin/n/$node")
        if (!RelayOwnership.servesNode(res.status, res.json, node)) {
            val previousWallet = entry.optString("wallet")
            val awaitingMigration = !entry.has("node") && previousWallet.isNotEmpty() &&
                res.status == 409 && res.json.optString("protocol") == "npn-relay/2" &&
                res.json.optString("node") == node && res.json.optString("requiresLegacyWallet") == previousWallet
            if (awaitingMigration) {
                val activeWallet = MainActivity.base58(OperatorKey(app, OperatorKey.MAINNET).address)
                if (activeWallet != previousWallet) throw Failure("Use the original operator wallet to finish this Worker upgrade.")
            } else if (!entry.has("node")) {
                throw Failure("Update the existing Worker in your Cloudflare account. Its original operator wallet must connect once to bind this installation.")
            } else {
                throw Failure("Cloudflare confirmed the claim. Waiting for the relay to answer for this installation.")
            }
        }
        PhoneRelay.remember(app,origin)
        true
    }

    fun forgetExpired() = synchronized(serial) {
        val entry = load()
        check(entry.getLong("expires") <= System.currentTimeMillis())
        check(prefs.edit().clear().commit())
    }
}
