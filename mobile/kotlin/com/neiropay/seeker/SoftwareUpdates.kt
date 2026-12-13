package com.neiropay.seeker

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val REPO = "bropump/npn-kora-seeker"
private const val APK = "NPN-Kora-Seeker.apk"
private const val DAY_MS = 86_400_000L
private const val OFFICIAL_CERT = "09452c87bb018f3d7cbc6bd830f25845e9ca1e30b48d0832e3fe9fdba39e4b35"
private const val MAX_BYTES = 192L * 1024 * 1024
private val digestFormat = Regex("sha256:[0-9a-f]{64}")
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
    private var assetDigest = prefs.getString("digest", "") ?: ""
    private var assetSize = prefs.getLong("size", 0)
    var downloading by mutableStateOf(false)
        private set
    var percent by mutableIntStateOf(0)
        private set
    var checking by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
    val available get() = newerVersion(latest, BuildConfig.VERSION_NAME)

    suspend fun check(force: Boolean) {
        if (!official || checking || downloading) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checked", 0) in 0 until DAY_MS) return
        checking = true
        error = ""
        try {
            val (version, digest, size) = withContext(Dispatchers.IO) {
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
                    val assets = release.getJSONArray("assets")
                    val asset = (0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name") == APK }
                    val digest = asset.getString("digest")
                    val size = asset.getLong("size")
                    require(digestFormat.matches(digest) && size in 1..MAX_BYTES)
                    Triple(tag.drop(1), digest, size)
                } finally {
                    connection.disconnect()
                }
            }
            latest = version
            assetDigest = digest
            assetSize = size
            prefs.edit().putString("latest", version).putString("digest", digest)
                .putLong("size", size).putLong("checked", now).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = context.getString(R.string.ui_couldn_t_check_github_try_again)
        } finally {
            checking = false
        }
    }

    suspend fun install(context: Context) {
        if (!official || !available || checking || downloading) return
        val version = latest
        val expected = assetDigest
        val size = assetSize
        downloading = true
        percent = 0
        error = ""
        try {
            val file = withContext(Dispatchers.IO) {
                require(digestFormat.matches(expected) && size in 1..MAX_BYTES)
                val directory = File(context.cacheDir, "apk-updates")
                check(directory.isDirectory || directory.mkdirs())
                val target = File(directory, "npn-$version.apk")
                directory.listFiles()?.filter { it != target }?.forEach { it.delete() }
                if (!target.exists() || !verified(context, target, version, expected, size)) {
                    val temp = File.createTempFile("download-", ".apk", directory)
                    try {
                        fetch(version, temp, size)
                        check(verified(context, temp, version, expected, size)) { "Unverified APK" }
                        check(temp.renameTo(target))
                    } finally {
                        temp.delete()
                    }
                }
                target
            }
            currentCoroutineContext().ensureActive()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = context.getString(R.string.ui_couldn_t_download_verify_or_open_the)
        } finally {
            downloading = false
        }
    }

    private suspend fun fetch(version: String, temp: File, size: Long) {
        var url = URL("https://github.com/$REPO/releases/download/v$version/$APK")
        repeat(5) {
            val conn = url.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10000
                conn.readTimeout = 30000
                conn.instanceFollowRedirects = false
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val next = URL(url, requireNotNull(conn.getHeaderField("Location")))
                    require(next.protocol == "https" && next.userInfo == null && next.port in listOf(-1, 443) &&
                        (next.host == "github.com" || next.host.endsWith(".githubusercontent.com")))
                    url = next
                } else {
                    check(code == 200)
                    conn.inputStream.use { input -> temp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var count = 0L
                        var lastPercent = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            count += n
                            require(count <= size)
                            out.write(buffer, 0, n)
                            val progress = (100 * count / size).toInt()
                            if (progress != lastPercent) {
                                withContext(Dispatchers.Main) { percent = progress }
                                lastPercent = progress
                            }
                        }
                        check(count == size)
                    } }
                    return
                }
            } finally { conn.disconnect() }
        }
        error("Too many redirects")
    }

    private fun verified(context: Context, file: File, version: String, expected: String, size: Long): Boolean {
        if (file.length() != size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        if ("sha256:" + digest.digest().hex() != expected) return false
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())) ?: return false
        val cert = info.signingInfo?.apkContentsSigners?.singleOrNull() ?: return false
        return info.packageName == context.packageName && info.versionName == version &&
            info.longVersionCode > BuildConfig.VERSION_CODE &&
            digest.digest(cert.toByteArray()).hex() == OFFICIAL_CERT
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

class UpdateFileProvider : FileProvider()
