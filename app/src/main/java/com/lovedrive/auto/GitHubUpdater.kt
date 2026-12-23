package com.lovedrive.auto

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val htmlUrl: String
)

object GitHubUpdater {

    private const val REPO_OWNER = "xrvnsp"
    private const val REPO_NAME = "Love-Drive"
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    private const val FALLBACK_APK_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest/download/LoveDrive-debug.apk"
    private const val FALLBACK_RELEASE_URL = "https://github.com/$REPO_OWNER/$REPO_NAME/releases/latest"

    private const val PREFS_NAME = "love_drive_updater"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val AUTO_CHECK_COOLDOWN_MS = 3L * 60L * 60L * 1000L // 3 hours
    private const val MIN_VALID_APK_BYTES = 500_000L

    fun shouldRunAutoCheck(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        return (System.currentTimeMillis() - last) >= AUTO_CHECK_COOLDOWN_MS
    }

    fun markCheckedNow(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis())
            .apply()
    }

    /**
     * Queries GitHub Releases API synchronously. Must be called off the main thread.
     * Returns ReleaseInfo if a valid release was parsed, or null on network/API failure.
     */
    fun fetchLatestRelease(): ReleaseInfo? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "LoveDrive-Android/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null

            val bodyText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(bodyText)
            val tagName = json.optString("tag_name", "").trim()
            if (tagName.isEmpty()) return null

            val cleanVersion = tagName.removePrefix("v").removePrefix("V").trim()
            val htmlUrl = json.optString("html_url", FALLBACK_RELEASE_URL).ifBlank { FALLBACK_RELEASE_URL }
            val notes = json.optString("body", "").trim()
                .ifBlank { "New Love Drive release available on GitHub." }

            var apkUrl: String? = null
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (name.equals("LoveDrive-debug.apk", ignoreCase = true) && url.isNotBlank()) {
                        apkUrl = url
                        break
                    }
                    if (apkUrl == null && name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        apkUrl = url
                    }
                }
            }

            ReleaseInfo(
                tagName = tagName,
                versionName = cleanVersion,
                releaseNotes = notes,
                apkDownloadUrl = apkUrl ?: FALLBACK_APK_URL,
                htmlUrl = htmlUrl
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Semantic version comparator (e.g. "6.7" > "6.6", "6.10" > "6.9").
     */
    fun isNewerVersion(remoteVersion: String, localVersion: String = BuildConfig.VERSION_NAME): Boolean {
        val remoteParts = parseVersionParts(remoteVersion) ?: return false
        val localParts = parseVersionParts(localVersion) ?: return false
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int>? {
        val core = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("-")
            .substringBefore("+")
            .trim()
        if (core.isEmpty()) return null
        val parts = core.split(".")
        val nums = mutableListOf<Int>()
        for (part in parts) {
            val n = part.toIntOrNull() ?: return null
            nums.add(n)
        }
        return nums
    }

    /**
     * Downloads the APK into cacheDir/updates/LoveDrive-update.apk, following HTTP redirects.
     * Validates ZIP/APK magic bytes ("PK\x03\x04") and minimum size before returning the File.
     */
    fun downloadApk(
        context: Context,
        downloadUrl: String,
        cancelled: AtomicBoolean,
        onProgress: (percent: Int, downloadedKb: Long, totalKb: Long) -> Unit
    ): Result<File> {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "LoveDrive-update.apk")
        val tempFile = File(updatesDir, "LoveDrive-update.apk.part")
        if (tempFile.exists()) tempFile.delete()

        return try {
            var currentUrl = downloadUrl
            var conn: HttpURLConnection? = null
            var redirects = 0
            while (redirects < 6) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12000
                    readTimeout = 20000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "LoveDrive-Android/${BuildConfig.VERSION_NAME}")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) {
                        return Result.failure(IllegalStateException("Redirect missing Location header"))
                    }
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else {
                    break
                }
            }

            val activeConn = conn ?: return Result.failure(IllegalStateException("Connection failed"))
            try {
                if (activeConn.responseCode != HttpURLConnection.HTTP_OK) {
                    return Result.failure(IllegalStateException("HTTP ${activeConn.responseCode} downloading APK"))
                }

                val totalBytes = activeConn.contentLengthLong
                var downloadedBytes = 0L
                val buffer = ByteArray(16 * 1024)

                BufferedInputStream(activeConn.inputStream).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        var lastReportedPct = -1
                        while (true) {
                            if (cancelled.get()) {
                                tempFile.delete()
                                return Result.failure(IllegalStateException("Download cancelled"))
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            val pct = if (totalBytes > 0) {
                                ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (pct != lastReportedPct || totalBytes <= 0) {
                                lastReportedPct = pct
                                onProgress(pct, downloadedBytes / 1024L, if (totalBytes > 0) totalBytes / 1024L else -1L)
                            }
                        }
                        output.flush()
                    }
                }
            } finally {
                activeConn.disconnect()
            }

            if (tempFile.length() < MIN_VALID_APK_BYTES) {
                tempFile.delete()
                return Result.failure(IllegalStateException("Downloaded file is too small to be a valid APK"))
            }

            // Verify ZIP/APK magic header (PK\x03\x04)
            val header = ByteArray(4)
            tempFile.inputStream().use { it.read(header) }
            val isZip = header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            if (!isZip) {
                tempFile.delete()
                return Result.failure(IllegalStateException("Downloaded file is not a valid APK archive"))
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            Result.success(targetFile)
        } catch (e: Exception) {
            tempFile.delete()
            Result.failure(e)
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownSourcesIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun launchApkInstaller(context: Context, apkFile: File) {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
