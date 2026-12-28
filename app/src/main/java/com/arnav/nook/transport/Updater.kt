package com.arnav.nook.transport

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.arnav.nook.BuildConfig
import com.arnav.nook.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Updates from GitHub Releases, since Nook isn't on the Play Store. Checks the latest release of
 * [BuildConfig.UPDATE_REPO] at most once a day (or when you tap the button). Once you choose to
 * update, it downloads the APK in the background and gives it to Android, which asks you to confirm
 * only if it has to. Android only installs it if it was signed with the same key as the Nook already
 * on the phone.
 *
 * [busy] is true while closing Nook would lose something, such as a half-written message.
 */
class Updater(
    private val app: Context,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val busy: () -> Boolean,
) {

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
        /** Downloaded, and installed as soon as that doesn't get in the way. */
        data class Ready(val version: String, val prerelease: Boolean = false) : State()
        data class Installing(val version: String, val prerelease: Boolean = false) : State()
        /** [retry]: the update that didn't make it, or null if it was the check that failed. */
        data class Failed(val reason: String, val retry: Available? = null) : State()
    }

    val repo: String = BuildConfig.UPDATE_REPO.trim().trim('/')
    val currentVersion: String = BuildConfig.VERSION_NAME

    private val _state = MutableStateFlow<State>(if (repo.isBlank()) State.NotSetUp else State.Idle)
    val state: StateFlow<State> = _state

    /** The chat banner can be closed until the next check finds something. */
    val bannerDismissed = MutableStateFlow(false)

    private val dir = File(app.cacheDir, "updates")
    private fun apkFile(version: String) = File(dir, "nook-$version.apk")

    private var job: Job? = null
    /** Waits for you to have really left Nook. */
    private var settle: Job? = null
    @Volatile private var onScreen = false
    /** Android wants a yes for every install on this phone: always before 12, sometimes after. */
    @Volatile private var androidAsks = Build.VERSION.SDK_INT < 31
    /** Android's question is showing. */
    @Volatile private var asking = false
    /** You said no to Android's question, so it only comes back when you tap Install. */
    @Volatile private var declined = false
    @Volatile private var sessionId = -1
    private var listening = false

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Quietly checks if a day has passed since the last check. */
    fun checkIfDue(scope: CoroutineScope) {
        if (repo.isBlank()) return
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheck.value < DAY_MS) return
        if (_state.value is State.Checking || settings.pendingUpdate() != null) return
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

    /**
     * Updates to [update]: downloads it in the background and installs it, whatever screen is showing.
     * The choice is saved, so if Nook is closed on the way it carries on the next time it runs.
     */
    fun start(update: State.Available) {
        settings.setPendingUpdate(
            JSONObject().put("version", update.version).put("url", update.apkUrl)
                .put("size", update.sizeBytes).put("prerelease", update.prerelease).toString()
        )
        bannerDismissed.value = false
        declined = false
        run(update)
        // Asked for now, while you're here, instead of when the download is done.
        if (!canInstall()) askToAllowInstalls()
    }

    /** Carries on with an update chosen earlier, or cleans up after one that has been installed. */
    fun resume() {
        val pending = pending() ?: return
        if (isNewer(pending.version, currentVersion)) {
            run(pending)
        } else {
            forget()
            Notifications.cancelUpdate(app)
            // The update closed Nook, so say where it went.
            if (!onScreen) Notifications.update(app, "Nook is up to date", "Now on version $currentVersion. Tap to open.", silent = true)
        }
    }

    private fun pending(): State.Available? = try {
        settings.pendingUpdate()?.let { JSONObject(it) }?.let {
            State.Available(it.getString("version"), it.getString("url"), it.optLong("size"), "", it.optBoolean("prerelease"))
        }
    } catch (_: Exception) {
        null
    }

    private fun forget() {
        settings.setPendingUpdate(null)
        dir.deleteRecursively()
    }

    @Synchronized
    private fun run(update: State.Available) {
        if (job?.isActive == true || _state.value is State.Ready || _state.value is State.Installing) return
        _state.value = State.Downloading(update.version, 0, update.prerelease)
        job = scope.launch {
            val problem = download(update)
            withContext(Dispatchers.Main) {
                if (problem == null) {
                    _state.value = State.Ready(update.version, update.prerelease)
                    bannerDismissed.value = false
                    proceed()
                } else {
                    // Null once it was forgotten, because trying the same one again wouldn't help.
                    fail(problem, pending())
                }
            }
        }
    }

    private fun fail(reason: String, retry: State.Available?) {
        _state.value = State.Failed(reason, retry)
        if (onScreen) {
            Notifications.cancelUpdate(app)
        } else {
            Notifications.update(app, "Nook didn't update", reason)
        }
    }

    /**
     * Downloads [update], picking up where it stopped when the connection drops. Null once the whole
     * APK is there, otherwise what went wrong.
     */
    private suspend fun download(update: State.Available): String? {
        dir.mkdirs()
        val apk = apkFile(update.version)
        dir.listFiles()?.forEach { if (!it.name.startsWith(apk.name)) it.delete() }
        if (apk.exists()) return null
        val part = File(dir, apk.name + ".part")
        var failures = 0
        while (true) {
            val before = part.length()
            // Keeps the phone from dozing off halfway. Never held while waiting to try again.
            val awake = app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nook:update")
            val result = try {
                awake.acquire(10 * 60_000L)
                fetch(update, part)
            } catch (e: IOException) {
                Log.w("NookUpdate", "Download interrupted: ${e.message}")
                Fetch.RETRY
            } finally {
                if (awake.isHeld) awake.release()
            }
            when (result) {
                Fetch.DONE -> {
                    val name = app.packageManager.getPackageArchiveInfo(part.path, 0)?.packageName
                    if (name == app.packageName && part.renameTo(apk)) return null
                    part.delete()
                    return "The downloaded file was damaged"
                }
                Fetch.GONE -> {
                    forget()
                    return "This version is no longer on GitHub. Check for updates again"
                }
                Fetch.RETRY -> {
                    failures = if (part.length() > before) 1 else failures + 1
                    // About half an hour without a single byte. It tries again when Nook is next opened.
                    if (failures > MAX_FAILURES) return "No connection to GitHub"
                    delay(minOf(2_000L shl minOf(failures, 5), 60_000L))
                }
            }
        }
    }

    private enum class Fetch { DONE, RETRY, GONE }

    private fun fetch(update: State.Available, part: File): Fetch {
        val have = part.length()
        val request = Request.Builder().url(update.apkUrl).header("User-Agent", "Nook/$currentVersion")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        return client.newCall(request).execute().use { response ->
            when {
                response.code == 404 || response.code == 410 -> return Fetch.GONE
                // Nothing after what's already here: either that's all of it, or it's no use.
                response.code == 416 -> {
                    if (update.sizeBytes > 0 && have == update.sizeBytes) return Fetch.DONE
                    part.delete()
                    return Fetch.RETRY
                }
                !response.isSuccessful -> return Fetch.RETRY
            }
            val resumed = response.code == 206
            val body = response.body ?: return Fetch.RETRY
            var done = if (resumed) have else 0L
            val total = body.contentLength().takeIf { it > 0 }?.let { it + done } ?: update.sizeBytes
            var shown = -1
            body.byteStream().use { input ->
                FileOutputStream(part, resumed).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (total > 0) {
                            val p = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (p != shown) {
                                _state.value = State.Downloading(update.version, p, update.prerelease)
                                // Android drops notifications that change too often.
                                if (shown < 0 || p / 5 != shown / 5) Notifications.updateProgress(app, update.version, p)
                                shown = p
                            }
                        }
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                    }
                }
            }
            if (total > 0 && done < total) Fetch.RETRY else Fetch.DONE
        }
    }

    /** Called when Nook comes to the screen or leaves it. */
    fun setOnScreen(visible: Boolean) {
        onScreen = visible
        if (visible && _state.value is State.Installing && asking) {
            // Back from Android's question. If it was closed without an answer reaching us, offer it again.
            scope.launch(Dispatchers.Main) {
                delay(2_000L)
                if (asking) {
                    asking = false
                    declined = true
                    (_state.value as? State.Installing)?.let { _state.value = State.Ready(it.version, it.prerelease) }
                }
            }
        }
        if (visible && job?.isActive != true && _state.value !is State.Installing && _state.value !is State.Ready) {
            pending()?.let { if (isNewer(it.version, currentVersion)) run(it) }
        }
        proceed()
    }

    /** The Install button: right now, even though that closes Nook for a moment. */
    fun installNow() = proceed(tapped = true)

    fun canInstall(): Boolean = app.packageManager.canRequestPackageInstalls()

    /**
     * The next step once the update is downloaded. Installing closes Nook, so where Android allows
     * installing without asking (Android 12 and later) it waits until you've left Nook. Otherwise
     * Android's question is shown when you're looking at Nook, with a notification to bring you here.
     */
    private fun proceed(tapped: Boolean = false) {
        settle?.cancel()
        val ready = _state.value as? State.Ready ?: return
        when {
            !canInstall() ->
                if (tapped) {
                    askToAllowInstalls()
                } else if (!onScreen) {
                    Notifications.update(app, "Nook ${ready.version} is ready", "Tap to let Nook install it.")
                }
            tapped -> install(ready)
            declined -> Unit
            androidAsks ->
                if (onScreen) install(ready) else Notifications.update(app, "Nook ${ready.version} is ready", "Tap to install it.")
            onScreen -> Notifications.cancelUpdate(app)
            else -> settle = scope.launch(Dispatchers.Main) {
                // Not straight away: you may only be picking a photo, or about to come back.
                delay(LEFT_MS)
                while (busy()) delay(LEFT_MS)
                install(ready)
            }
        }
    }

    private fun askToAllowInstalls() {
        try {
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            Toast.makeText(app, "Allow this once so Nook can install its updates", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Log.w("NookUpdate", "No install permission screen: ${e.message}")
        }
    }

    /** Gives the APK to Android. It answers in [onInstallStatus], unless it closes Nook to install it. */
    private fun install(ready: State.Ready) {
        _state.value = State.Installing(ready.version, ready.prerelease)
        declined = false
        asking = false
        Notifications.cancelUpdate(app)
        scope.launch {
            try {
                listenForStatus()
                val installer = app.packageManager.packageInstaller
                sessionId = -1
                installer.mySessions.forEach { s -> runCatching { installer.abandonSession(s.sessionId) } }
                val apk = apkFile(ready.version)
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    setSize(apk.length())
                    if (Build.VERSION.SDK_INT >= 31) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val id = installer.createSession(params)
                sessionId = id
                installer.openSession(id).use { session ->
                    session.openWrite("nook.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                        session.fsync(out)
                    }
                    // Mutable, because Android adds its answer to it.
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    val answer = PendingIntent.getBroadcast(app, id, Intent(ACTION_STATUS).setPackage(app.packageName), flags)
                    session.commit(answer.intentSender)
                }
            } catch (e: Exception) {
                Log.w("NookUpdate", "Install failed: ${e.message}")
                withContext(Dispatchers.Main) { fail("Couldn't start the install", pending()) }
            }
        }
    }

    @Synchronized
    private fun listenForStatus() {
        if (listening) return
        listening = true
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = onInstallStatus(intent)
            },
            IntentFilter(ACTION_STATUS),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun onInstallStatus(intent: Intent) {
        if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != sessionId) return
        val ready = when (val now = _state.value) {
            is State.Installing -> State.Ready(now.version, now.prerelease)
            is State.Ready -> now
            else -> return
        }
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                androidAsks = true
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (onScreen && question != null) {
                    asking = true
                    app.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    // Android won't let a closed app open it; the notification brings you back for it.
                    _state.value = ready
                    proceed()
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                asking = false
                declined = true
                _state.value = ready
            }
            else -> {
                Log.w("NookUpdate", "Install refused ($status): ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                asking = false
                val retry = pending()
                forget()
                fail(
                    when (status) {
                        PackageInstaller.STATUS_FAILURE_STORAGE -> "Not enough free space on the phone"
                        PackageInstaller.STATUS_FAILURE_CONFLICT -> "It's signed with a different key than this Nook"
                        PackageInstaller.STATUS_FAILURE_BLOCKED -> "The phone blocked the install"
                        else -> "Android couldn't install it"
                    },
                    retry,
                )
            }
        }
    }

    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val ACTION_STATUS = "com.arnav.nook.action.UPDATE_STATUS"
        /** How long you have to be out of Nook before an update may close it. */
        private const val LEFT_MS = 20_000L
        private const val MAX_FAILURES = 30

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
