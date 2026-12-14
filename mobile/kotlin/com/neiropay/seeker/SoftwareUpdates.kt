package com.neiropay.seeker

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val REPO = "bropump/npn-kora-seeker"
private const val DAY_MS = 86_400_000L
private const val OFFICIAL_CERT = "09452c87bb018f3d7cbc6bd830f25845e9ca1e30b48d0832e3fe9fdba39e4b35"
private val stable = Regex("""(?:0|[1-9]\d{0,8})\.(?:0|[1-9]\d{0,8})\.(?:0|[1-9]\d{0,8})""")

internal fun newerVersion(candidate: String, current: String): Boolean {
    if (!stable.matches(candidate) || !stable.matches(current)) return false
    val installed = current.split('.').map { it.toInt() }
    candidate.split('.').forEachIndexed { index, part ->
        val comparison = part.toInt().compareTo(installed[index])
        if (comparison != 0) return comparison > 0
    }
    return false
}

internal class AppUpdates(private val context: Context) {
    private val prefs = context.getSharedPreferences("release-check", Context.MODE_PRIVATE)
    val official = context.packageName == BuildConfig.OFFICIAL_PACKAGE_ID &&
        BuildTrust.apkSignerSha256(context) == OFFICIAL_CERT
    var latest by mutableStateOf(prefs.getString("latest", "") ?: "")
        private set
    var checking by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    val available get() = newerVersion(latest, BuildConfig.VERSION_NAME)

    suspend fun check(force: Boolean) {
        if (!official || checking) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) in 0 until DAY_MS) return
        checking = true
        error = ""
        try {
            val version = withContext(Dispatchers.IO) {
                val connection = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 8000
                    connection.readTimeout = 8000
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    if (force) connection.setRequestProperty("Cache-Control", "no-cache")
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                    check(connection.responseCode == 200)
                    val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                    val tag = release.getString("tag_name")
                    require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
                    require(tag.startsWith("v") && stable.matches(tag.drop(1)))
                    tag.drop(1)
                } finally {
                    connection.disconnect()
                }
            }
            latest = version
            prefs.edit().putString("latest", version).putLong("checked", now).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = context.getString(R.string.ui_couldn_t_check_github_try_again)
        } finally {
            checking = false
        }
    }

    fun openRelease(activityContext: Context) {
        if (!official) return
        val version = latest
        val url = if (stable.matches(version)) {
            "https://github.com/$REPO/releases/tag/v$version"
        } else {
            "https://github.com/$REPO/releases/latest"
        }
        try {
            activityContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            error = context.getString(R.string.ui_couldn_t_check_github_try_again)
        }
    }
}
