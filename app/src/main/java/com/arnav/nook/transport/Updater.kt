package com.arnav.nook.transport

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.arnav.nook.BuildConfig
import com.arnav.nook.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Updates from GitHub Releases, since Nook isn't on the Play Store. Checks the latest release of
 * [BuildConfig.UPDATE_REPO] at most once a day (or when you tap the button), downloads its APK,
 * and hands it to Android's installer, which asks you to confirm. Android only installs it if it
 * was signed with the same key as the Nook already on the phone.
 */
class Updater(private val app: Context, private val settings: SettingsStore) {

    sealed class State {
        /** No repository is set in app/build.gradle.kts. */
        data object NotSetUp : State()
        data object Idle : State()
        data object Checking : State()
        data object UpToDate : State()
        /** [prerelease]: a test build (1.0.3-dev.…), only ever offered from Settings, never in the chat. */
        data class Available(
            val version: String,
            val apkUrl: String,
            val sizeBytes: Long,
            val notes: String,
            val prerelease: Boolean = false,
        ) : State()
        data class Downloading(val version: String, val percent: Int, val prerelease: Boolean = false) : State()
        data class Failed(val reason: String) : State()
    }

    val repo: String = BuildConfig.UPDATE_REPO.trim().trim('/')
    val currentVersion: String = BuildConfig.VERSION_NAME

    private val _state = MutableStateFlow<State>(if (repo.isBlank()) State.NotSetUp else State.Idle)
    val state: StateFlow<State> = _state

    /** The chat banner can be closed until the next check finds something. */
    val bannerDismissed = MutableStateFlow(false)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Quietly checks if a day has passed since the last check. */
    fun checkIfDue(scope: CoroutineScope) {
        if (repo.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheck.value < DAY_MS) return
        if (_state.value is State.Checking || _state.value is State.Downloading) return
        scope.launch { check() }
    }

    /**
     * Asks GitHub for recent releases and picks the highest version with an APK attached.
     */
    /**
     * The daily check (and the chat banner) only ever offers stable releases, on every phone.
     * [includeTestBuilds] is for the "Check for updates" button in Settings: it also offers a
     * test build if one is newer than both this version and the newest stable.
     */
    suspend fun check(includeTestBuilds: Boolean = false): State {
        if (repo.isBlank()) return State.NotSetUp.also { _state.value = it }
        _state.value = State.Checking
        val result = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/$repo/releases?per_page=20")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "Nook/$currentVersion")
                    .build()
                client.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 -> State.Failed("Repo not found on GitHub (it must be public)")
                        !response.isSuccessful -> State.Failed("GitHub said ${response.code}")
                        else -> parse(response.body?.string().orEmpty(), includeTestBuilds)
                    }
                }
            } catch (e: Exception) {
                Log.w("NookUpdate", "Check failed: ${e.message}")
                State.Failed("Couldn't reach GitHub")
            }
        }
        if (result !is State.Failed) settings.setLastUpdateCheck(System.currentTimeMillis())
        if (result is State.Available && !result.prerelease) bannerDismissed.value = false
        _state.value = result
        return result
    }

    private fun parse(body: String, includeTestBuilds: Boolean): State {
        val releases = JSONArray(body)
        if (releases.length() == 0) return State.Failed("No releases on GitHub yet")
        var best: State.Available? = null
        for (r in 0 until releases.length()) {
            val json = releases.getJSONObject(r)
            if (json.optBoolean("draft")) continue
            val version = json.optString("tag_name").trim().removePrefix("v").removePrefix("V")
            if (version.isBlank()) continue
            // Test builds (alpha, dev) are only considered when asked for from Settings.
            val prerelease = json.optBoolean("prerelease") || splitVersion(version).second != null
            if (prerelease && !includeTestBuilds) continue
            if (best != null && compareVersions(version, best.version) <= 0) continue
            val assets = json.optJSONArray("assets") ?: continue
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    best = State.Available(version, url, a.optLong("size"), json.optString("body").take(600), prerelease)
                    break
                }
            }
        }
        val found = best ?: return State.Failed("No release has an APK attached")
        return if (isNewer(found.version, currentVersion)) found else State.UpToDate
    }

    /** Downloads the update, then opens Android's installer (or first, the permission to install it). */
    suspend fun downloadAndInstall(context: Context) {
        val available = _state.value as? State.Available ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            // One-time: let Nook install updates. Back in Nook, tap Update again.
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }
        _state.value = State.Downloading(available.version, 0, available.prerelease)
        val file = withContext(Dispatchers.IO) { download(available) }
        if (file == null) {
            _state.value = State.Failed("Download failed. Try again later.")
            return
        }
        _state.value = available
        install(context, file)
    }

    private fun download(update: State.Available): File? {
        val dir = File(app.cacheDir, "updates").also { it.mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "nook-${update.version}.apk")
        return try {
            val request = Request.Builder().url(update.apkUrl).header("User-Agent", "Nook/$currentVersion").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                val total = body.contentLength().takeIf { it > 0 } ?: update.sizeBytes
                body.byteStream().use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var lastPercent = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val p = (done * 100 / total).toInt().coerceIn(0, 100)
                                if (p != lastPercent) {
                                    lastPercent = p
                                    _state.value = State.Downloading(update.version, p, update.prerelease)
                                }
                            }
                        }
                    }
                }
            }
            out
        } catch (e: Exception) {
            Log.w("NookUpdate", "Download failed: ${e.message}")
            out.delete()
            null
        }
    }

    private fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            _state.value = State.Failed("Couldn't open the installer")
        }
    }

    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** True if [a] is a higher version than [b]. */
        fun isNewer(a: String, b: String): Boolean = compareVersions(a, b) > 0

        /**
         * Compares versions the semantic-versioning way: "1.2.10" by number, part by part, and a
         * pre-release is lower than its release (1.0.1-alpha.2 < 1.0.1-alpha.10 < 1.0.1).
         */
        fun compareVersions(a: String, b: String): Int {
            val (coreA, preA) = splitVersion(a)
            val (coreB, preB) = splitVersion(b)
            for (i in 0 until maxOf(coreA.size, coreB.size)) {
                val d = coreA.getOrElse(i) { 0 }.compareTo(coreB.getOrElse(i) { 0 })
                if (d != 0) return d
            }
            if (preA == null && preB == null) return 0
            if (preA == null) return 1
            if (preB == null) return -1
            val idsA = preA.split('.')
            val idsB = preB.split('.')
            for (i in 0 until minOf(idsA.size, idsB.size)) {
                val x = idsA[i]
                val y = idsB[i]
                val nx = x.toIntOrNull()
                val ny = y.toIntOrNull()
                val d = when {
                    nx != null && ny != null -> nx.compareTo(ny)
                    nx != null -> -1 // numbers rank below words
                    ny != null -> 1
                    else -> x.compareTo(y)
                }
                if (d != 0) return d
            }
            return idsA.size.compareTo(idsB.size)
        }

        private fun splitVersion(v: String): Pair<List<Int>, String?> {
            val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            val core = clean.substringBefore('-')
            val pre = if (clean.contains('-')) clean.substringAfter('-') else null
            val numbers = core.split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
            return numbers to pre
        }
    }
}
