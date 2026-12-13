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
                        // GitHub allows 60 API calls an hour per network (all phones and computers
                        // on the same Wi-Fi share them). When they're used up, read the releases'
                        // public feed instead, which doesn't count.
                        response.code == 403 || response.code == 429 -> fromFeed(includeTestBuilds)
                            ?: State.Failed(rateLimited(response.header("X-RateLimit-Reset")))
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

    private fun rateLimited(reset: String?): String {
        val minutes = reset?.toLongOrNull()?.let { ((it * 1000 - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1) }
        return "GitHub's limit for update checks on this network is used up. Try again" +
            (minutes?.let { " in $it min" } ?: " later")
    }

    /**
     * The fallback when the API is rate-limited: GitHub's public releases feed, newest first. It has
     * the tags but not the files, so the APK's address is built the way the release workflow names
     * it (nook-<version>.apk) and checked before it's offered. Test builds are the "-dev." ones.
     * Null if the feed can't be read either.
     */
    private fun fromFeed(includeTestBuilds: Boolean): State? = try {
        val feed = client.newCall(
            Request.Builder().url("https://github.com/$repo/releases.atom").header("User-Agent", "Nook/$currentVersion").build()
        ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        if (feed == null) {
            null
        } else {
            val versions = Regex("""<id>tag:github\.com,2008:Repository/\d+/v?([0-9][^<\s]*)</id>""")
                .findAll(feed).map { it.groupValues[1] }
                .filter { includeTestBuilds || !it.contains("-dev") }
                .toList()
            val best = versions.maxWithOrNull { a, b -> compareVersions(a, b) }
            when {
                best == null -> State.Failed("No releases on GitHub yet")
                !isNewer(best, currentVersion) -> State.UpToDate
                else -> {
                    val url = "https://github.com/$repo/releases/download/v$best/nook-$best.apk"
                    val exists = client.newCall(
                        Request.Builder().url(url).head().header("User-Agent", "Nook/$currentVersion").build()
                    ).execute().use { it.isSuccessful }
                    if (exists) State.Available(best, url, 0, "", prerelease = best.contains("-dev")) else null
                }
            }
        }
    } catch (e: Exception) {
        Log.w("NookUpdate", "Feed check failed: ${e.message}")
        null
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
            // Test builds (GitHub pre-releases) are only considered when asked for from Settings.
            val prerelease = json.optBoolean("prerelease")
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
         * Compares Nook versions: "0.0.1-202612121200" (stable), "0.0.1-dev.202612121130" (test
         * build) and plain "0.0.1". The base version (0.0.1, number by number) decides first; within
         * the same base the later timestamp (yyyyMMddHHmm) wins, whether it's a test build or not.
         * A plain base with no timestamp is the oldest of its base. Older names like
         * "1.0.1-alpha.2" read their last number as the timestamp.
         */
        fun compareVersions(a: String, b: String): Int {
            val (baseA, timeA) = splitVersion(a)
            val (baseB, timeB) = splitVersion(b)
            for (i in 0 until maxOf(baseA.size, baseB.size)) {
                val d = baseA.getOrElse(i) { 0L }.compareTo(baseB.getOrElse(i) { 0L })
                if (d != 0) return d
            }
            return timeA.compareTo(timeB)
        }

        /** The base version's numbers, and the timestamp after it (0 if there is none). */
        private fun splitVersion(v: String): Pair<List<Long>, Long> {
            val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            val base = clean.substringBefore('-')
            val suffix = if (clean.contains('-')) clean.substringAfter('-') else ""
            val numbers = base.split('.').map { p -> p.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L }
            val time = suffix.split('.', '-').lastOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toLongOrNull() ?: 0L
            return numbers to time
        }
    }
}
