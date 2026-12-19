package com.arnav.nook

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.room.withTransaction
import com.arnav.nook.crypto.BackupCrypto
import com.arnav.nook.crypto.KeyVault
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.PhotoStore
import com.arnav.nook.data.StickerStore
import com.arnav.nook.data.VideoPrep
import com.arnav.nook.data.VoicePlayer
import com.arnav.nook.data.VoiceRecorder
import com.arnav.nook.data.SettingsStore
import com.arnav.nook.data.db.NookDatabase
import com.arnav.nook.transport.Notifications
import com.arnav.nook.transport.NtfyClient
import com.arnav.nook.crypto.MediaCrypto
import com.arnav.nook.data.PeerProfile
import com.arnav.nook.data.PeerTheme
import com.arnav.nook.ui.theme.Accents
import com.arnav.nook.ui.theme.WallpaperNames
import kotlinx.coroutines.Job
import java.security.SecureRandom
import com.arnav.nook.transport.RelayService
import com.arnav.nook.transport.DirectLink
import com.arnav.nook.data.Received
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.notificationText
import com.arnav.nook.transport.ScheduleReceiver
import com.arnav.nook.transport.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class NookApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Every time Nook comes to the screen, try to go direct with the other phone.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_START -> container.direct.setAppOpen(true)
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> container.direct.setAppOpen(false)
                    else -> Unit
                }
            }
        )
    }
}

enum class Connection { OFFLINE, CONNECTING, CONNECTED }

/** ntfy.sh refuses attachments larger than this (encrypted size). */
private const val RELAY_FILE_LIMIT = 15_000_000

/** Holds the shared database, repositories and relay. Reach it from anywhere with context.appContainer. */
class AppContainer(private val app: Application) {

    /** For work that must finish even if the screen goes away, such as posting a message. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = SettingsStore(app)
    private val database = NookDatabase.open(app)
    val photos = PhotoStore(app)
    val stickers = StickerStore(app)
    val chat = ChatRepository(database, photos)
    val voiceRecorder = VoiceRecorder(app, photos)
    val voicePlayer by lazy { VoicePlayer(app) }
    val videoPrep = VideoPrep(app, photos)
    val relay = NtfyClient(settings)

    /** The direct phone-to-phone link, used instead of the relay while it is open. */
    val direct = DirectLink(app, appScope, object : DirectLink.Signals {
        override fun relayConnected() = connection.value == Connection.CONNECTED
        override suspend fun sendSignal(json: JSONObject): Boolean {
            val env = chat.signalEnvelope(json) ?: return false
            return relay.publish(env.topic, env.payload) is NtfyClient.PublishResult.Ok
        }
        override suspend fun onEnvelope(payload: String) = onReceived(chat.receive(null, payload))
        override fun onFileStored() = kickMedia()
    })
    val updater = Updater(app, settings)

    /** True while "Pair again" is showing the pairing screen over an existing chat. */
    val repairing = MutableStateFlow(false)

    /** True while a backup is being written, so Settings can show it. */
    val backupRunning = MutableStateFlow(false)

    /** State of the receiving connection, updated by [RelayService]. */
    val connection = MutableStateFlow(Connection.OFFLINE)

    /** Last reason the outbox could not post, or null when everything went through. */
    val sendProblem = MutableStateFlow<String?>(null)

    /** True while the chat screen is on screen, so we skip notifications and send read receipts. */
    val chatVisible = MutableStateFlow(false)

    /** Forces screenshot blocking on, e.g. while a view-once photo is open. */
    val forceSecure = MutableStateFlow(false)

    /** Something shared to Nook from another app, until the chat takes it. */
    val incomingShare = MutableStateFlow<SharedContent?>(null)

    /** Profile photos: yours, and theirs as their phone sent it. Null shows the initial instead. */
    val myPhoto = MutableStateFlow<Bitmap?>(null)
    val peerPhoto = MutableStateFlow<Bitmap?>(null)

    /** Your own photo as the chat background, when that's the chosen wallpaper. */
    val wallpaperPhoto = MutableStateFlow<Bitmap?>(null)

    /** Until when to show "typing…" for the other person (epoch millis). */
    val peerTypingUntil = MutableStateFlow(0L)

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    private val outboxKick = Channel<Unit>(Channel.CONFLATED)
    private val mediaKick = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lastTypingSent = 0L
    private var themeSendDelay: Job? = null

    init {
        Notifications.createChannels(app, settings)
        appScope.launch {
            try {
                if (settings.takeRestorePending()) chat.afterRestore()
                chat.identity()
                photos.clearOpenCopies()
                loadWallpaperPhoto()
                loadProfilePhotos()
                chat.deleteExpired()
                runScheduled()
            } catch (e: Exception) {
                Log.e("NookStartup", "Startup failed", e)
            } finally {
                _ready.value = true
            }
        }
        appScope.launch { runOutbox() }
        appScope.launch { runMedia() }
        // Copies of the same photo or video share one file; this folds together ones saved before that.
        appScope.launch {
            ready.first { it }
            try {
                chat.shareOldMedia()
            } catch (e: Exception) {
                Log.w("NookMedia", "Sharing old media failed: ${e.message}")
            }
        }
        // Every sticker or GIF either of you sends goes into the sticker panel.
        appScope.launch {
            ready.first { it }
            chat.keyboardImages.collect { list ->
                try {
                    stickers.importFrom(list, photos)
                } catch (e: Exception) {
                    Log.w("NookStickers", "Import failed: ${e.message}")
                }
            }
        }
        appScope.launch {
            direct.state.collect { s ->
                ChatRepository.directLinkUp = s == DirectLink.State.DIRECT
                if (s == DirectLink.State.DIRECT) {
                    kickOutbox()
                    kickMedia()
                }
            }
        }
        // Housekeeping: remove disappeared messages and catch any scheduled message the alarm missed.
        appScope.launch {
            while (true) {
                delay(30_000L)
                try {
                    chat.deleteExpired()
                    runScheduled()
                } catch (e: Exception) {
                    Log.w("NookHousekeeping", "Failed: ${e.message}")
                }
            }
        }
    }

    suspend fun loadWallpaperPhoto() {
        wallpaperPhoto.value = if (settings.wallpaper.value == SettingsStore.WALLPAPER_PHOTO) photos.wallpaper() else null
    }

    suspend fun loadProfilePhotos() {
        myPhoto.value = photos.profileBitmap(photos.myPhotoPath)
        peerPhoto.value = photos.profileBitmap(photos.peerPhotoPath)
    }

    /** Marks your profile as changed so it goes to the other phone as soon as there's a connection. */
    fun profileChanged() {
        settings.setProfileDirty(true)
        appScope.launch { loadProfilePhotos() }
        kickMedia()
    }

    /**
     * Sends your Instagram username and profile photo to the other phone. The photo is encrypted
     * with a fresh key and put on the relay like any photo; the key travels in the encrypted message.
     * Returns false to try again later.
     */
    private suspend fun syncProfile(): Boolean {
        if (chat.currentPeer() == null) return true
        val file = photos.myPhotoPath
        var photo: Triple<String, ByteArray, String>? = null
        if (file.exists()) {
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val sealed = MediaCrypto.seal(key, withContext(Dispatchers.IO) { file.readBytes() })
            when (val r = relay.uploadAttachment(sealed)) {
                is NtfyClient.UploadResult.Ok -> photo = Triple(r.url, key, MediaCrypto.digest(sealed))
                is NtfyClient.UploadResult.RetryLater -> return false
                is NtfyClient.UploadResult.Failed -> photo = null
            }
        }
        chat.sendProfile(settings.myInstagram.value, photo)
        kickOutbox()
        return true
    }

    /** Their phone sent its profile: keep the username now and fetch the photo in the background. */
    fun onPeerProfile(p: PeerProfile) {
        settings.setPeerInstagram(p.instagram)
        appScope.launch {
            val url = p.photoUrl
            val key = p.photoKey
            if (url == null || key == null) {
                photos.peerPhotoPath.delete()
            } else {
                repeat(5) { attempt ->
                    when (val r = relay.download(url)) {
                        is NtfyClient.DownloadResult.Ok -> {
                            val plain = if (p.photoHash.isNullOrBlank() || MediaCrypto.digest(r.bytes) == p.photoHash) {
                                MediaCrypto.open(key, r.bytes)
                            } else null
                            if (plain != null) photos.savePeerPhoto(plain)
                            return@repeat
                        }
                        is NtfyClient.DownloadResult.Gone -> return@repeat
                        is NtfyClient.DownloadResult.RetryLater -> delay(minOf(r.seconds * 1000L, 60_000L) * (attempt + 1))
                    }
                }
            }
            settings.bumpProfileVersion()
            loadProfilePhotos()
            // Their new photo also goes on the chat shortcut, so the share sheet shows it.
            chat.currentPeer()?.let { Notifications.publishShortcut(app, it.name) }
        }
    }

    /**
     * You changed the chat's look in Settings: it goes to the other phone too. Waits a moment so
     * tapping through a few colours sends only the last one.
     */
    fun themeChanged() {
        settings.setThemeAt(System.currentTimeMillis())
        settings.setThemeDirty(true)
        themeSendDelay?.cancel()
        themeSendDelay = appScope.launch {
            delay(2_500L)
            kickMedia()
        }
    }

    /** Sends the chat's look, with the wallpaper photo encrypted on the relay if it is one. False to try later. */
    private suspend fun syncTheme(): Boolean {
        if (chat.currentPeer() == null) return true
        val wallpaper = settings.wallpaper.value
        var photo: Triple<String, ByteArray, String>? = null
        val file = photos.wallpaperPath
        if (wallpaper == SettingsStore.WALLPAPER_PHOTO && file.exists()) {
            val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val sealed = MediaCrypto.seal(key, withContext(Dispatchers.IO) { file.readBytes() })
            when (val r = relay.uploadAttachment(sealed)) {
                is NtfyClient.UploadResult.Ok -> photo = Triple(r.url, key, MediaCrypto.digest(sealed))
                is NtfyClient.UploadResult.RetryLater -> return false
                is NtfyClient.UploadResult.Failed -> photo = null
            }
        }
        // Without its photo, a photo wallpaper can't be shared: they keep the wallpaper they have.
        val sentWallpaper = if (wallpaper == SettingsStore.WALLPAPER_PHOTO && photo == null) -1 else wallpaper
        val ok = chat.sendTheme(
            settings.dark.value, settings.accent.value, settings.bubbleStyle.value,
            sentWallpaper, settings.themeAt.value, photo,
        )
        kickOutbox()
        return ok
    }

    /** Their phone changed the chat's look: use it here too, unless this phone changed it later. */
    fun onPeerTheme(t: PeerTheme) {
        if (t.at < settings.themeAt.value) return
        settings.setThemeAt(t.at)
        settings.setThemeDirty(false)
        settings.setDark(t.dark)
        if (t.accent in Accents.indices) settings.setAccent(t.accent)
        if (t.bubbleStyle in 0..1) settings.setBubbleStyle(t.bubbleStyle)
        when {
            t.wallpaper in WallpaperNames.indices -> {
                settings.setWallpaper(t.wallpaper)
                photos.deleteWallpaper()
                wallpaperPhoto.value = null
            }
            t.wallpaper == SettingsStore.WALLPAPER_PHOTO && t.photoUrl != null && t.photoKey != null -> {
                val url = t.photoUrl
                val key = t.photoKey
                appScope.launch {
                    repeat(5) { attempt ->
                        when (val r = relay.download(url)) {
                            is NtfyClient.DownloadResult.Ok -> {
                                val plain = if (t.photoHash.isNullOrBlank() || MediaCrypto.digest(r.bytes) == t.photoHash) {
                                    MediaCrypto.open(key, r.bytes)
                                } else null
                                // A newer change may have come in while this downloaded.
                                if (plain != null && settings.themeAt.value == t.at && photos.saveSharedWallpaper(plain)) {
                                    settings.setWallpaper(SettingsStore.WALLPAPER_PHOTO)
                                    loadWallpaperPhoto()
                                }
                                return@launch
                            }
                            is NtfyClient.DownloadResult.Gone -> return@launch
                            is NtfyClient.DownloadResult.RetryLater -> delay(minOf(r.seconds * 1000L, 60_000L) * (attempt + 1))
                        }
                    }
                }
            }
        }
    }

    fun kickOutbox() {
        outboxKick.trySend(Unit)
    }

    /** Wakes the photo uploader/downloader, e.g. after sending a photo or when the network returns. */
    fun kickMedia() {
        mediaKick.trySend(Unit)
    }

    /** Starts the background receiver if this phone is paired. Safe to call repeatedly. */
    fun startRelayIfPaired(context: Context) {
        appScope.launch {
            if (chat.currentPeer() != null) RelayService.start(context)
        }
    }

    /** Sends any scheduled messages that are due and arms an alarm for the next one. */
    suspend fun runScheduled() {
        if (chat.sendDueScheduled() > 0) kickOutbox()
        ScheduleReceiver.arm(app, chat.nextScheduledAt())
    }

    /** Called while the user types. At most one signal every 8 seconds, and only if enabled. */
    fun onTyping() {
        if (!settings.typingIndicator.value) return
        if (connection.value != Connection.CONNECTED && !direct.isUp) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 8_000L) return
        lastTypingSent = now
        appScope.launch {
            try {
                val env = chat.typingEnvelope() ?: return@launch
                if (!direct.sendQuick(env.payload)) relay.publish(env.topic, env.payload)
            } catch (_: Exception) {
            }
        }
    }

    /** Acts on one envelope from the other phone, whether it came through the relay or directly. */
    suspend fun onReceived(r: Received) {
        when {
            r.typing -> peerTypingUntil.value = System.currentTimeMillis() + 12_000L
            r.stopTyping -> peerTypingUntil.value = 0L
        }
        r.profile?.let { onPeerProfile(it) }
        r.theme?.let { onPeerTheme(it) }
        r.signal?.let { s -> appScope.launch { direct.onSignal(s) } }
        r.message?.let { m ->
            if (m.hasMedia) kickMedia()
            onNewMessage()
        }
    }

    private suspend fun onNewMessage() {
        if (chatVisible.value) {
            if (chat.markRead(settings.readReceipts.value)) kickOutbox()
            return
        }
        val peer = chat.currentPeer() ?: return
        val unread = try { chat.unreadMessages() } catch (e: Exception) { emptyList() }
        Notifications.message(
            app,
            peerName = peer.name,
            lines = if (settings.notificationPreview.value) unread.map { it.notificationText() to it.localAt } else null,
            unread = unread.size.coerceAtLeast(1),
        )
    }

    /** Posts queued envelopes in order, one at a time, waiting politely when the relay pushes back. */
    private suspend fun runOutbox() {
        while (true) {
            val item = try { chat.nextOutgoing() } catch (e: Exception) { null }
            if (item == null) {
                sendProblem.value = null
                withTimeoutOrNull(60_000L) { outboxKick.receive() }
                continue
            }
            // Straight to the other phone when the direct link is open; the relay otherwise.
            if (direct.isUp && direct.sendEnvelope(item.payload)) {
                chat.markPosted(item)
                sendProblem.value = null
                continue
            }
            when (val r = relay.publish(item.topic, item.payload)) {
                is NtfyClient.PublishResult.Ok -> {
                    chat.markPosted(item)
                    sendProblem.value = null
                }
                is NtfyClient.PublishResult.RetryLater -> {
                    sendProblem.value = r.reason
                    withTimeoutOrNull(r.seconds * 1000L) { outboxKick.receive() }
                }
            }
        }
    }

    /**
     * Uploads my encrypted photos and downloads theirs, one at a time. Downloads start as soon as
     * a photo message arrives, because the free relay only keeps files for a few hours.
     */
    private suspend fun runMedia() {
        while (true) {
            var wait = 60_000L
            try {
                if (settings.profileDirty.value && connection.value == Connection.CONNECTED) {
                    if (syncProfile()) settings.setProfileDirty(false) else wait = 30_000L
                }
                if (settings.themeDirty.value && connection.value == Connection.CONNECTED) {
                    val at = settings.themeAt.value
                    if (syncTheme()) {
                        // Changed again while sending? Then it stays marked and goes next round.
                        if (settings.themeAt.value == at) settings.setThemeDirty(false)
                    } else {
                        wait = 30_000L
                    }
                }
                uploads@ for (m in chat.pendingUploads()) {
                    val sealed = chat.readSealed(m)
                    if (sealed == null) {
                        chat.failUpload(m.id, "Photo file missing")
                        continue@uploads
                    }
                    // Over the direct link the file goes straight to their phone, with a bigger size limit.
                    val hash = m.mediaHash
                    if (direct.isUp && !hash.isNullOrBlank()) {
                        val url = direct.sendFile(sealed, hash)
                        if (url != null) {
                            chat.completeUpload(m.id, url)
                            kickOutbox()
                            continue@uploads
                        }
                    }
                    if (sealed.size > RELAY_FILE_LIMIT) {
                        chat.failUpload(m.id, "Too big without a direct connection. Retry with the chat open on both phones.")
                        continue@uploads
                    }
                    when (val r = relay.uploadAttachment(sealed)) {
                        is NtfyClient.UploadResult.Ok -> {
                            chat.completeUpload(m.id, r.url)
                            kickOutbox()
                        }
                        is NtfyClient.UploadResult.RetryLater -> {
                            chat.noteUploadProblem(m.id, r.reason)
                            wait = minOf(wait, r.seconds * 1000)
                            break@uploads
                        }
                        is NtfyClient.UploadResult.Failed -> chat.failUpload(m.id, r.reason)
                    }
                }
                downloads@ for (m in chat.pendingDownloads()) {
                    val url = m.mediaUrl
                    if (url == null) {
                        chat.markGone(m.id)
                        continue@downloads
                    }
                    if (url.startsWith(ChatRepository.DIRECT_URL_PREFIX)) {
                        // Sent over the direct link: it's already on this phone (or was lost).
                        val bytes = direct.takeFile(url)
                        if (bytes != null) chat.completeDownload(m.id, bytes) else chat.markGone(m.id)
                        continue@downloads
                    }
                    when (val r = relay.download(url)) {
                        is NtfyClient.DownloadResult.Ok -> chat.completeDownload(m.id, r.bytes)
                        is NtfyClient.DownloadResult.Gone -> chat.markGone(m.id)
                        is NtfyClient.DownloadResult.RetryLater -> {
                            wait = minOf(wait, r.seconds * 1000)
                            break@downloads
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("NookMedia", "Photo transfer failed: ${e.message}")
                wait = 15_000L
            }
            withTimeoutOrNull(wait) { mediaKick.receive() }
        }
    }

    // ---------------------------------------------------------------- backup and restore

    /**
     * Writes everything (messages, keys, media, settings) into one file sealed with [passphrase].
     *
     * Inside the encryption it is a zip: manifest.json, db.key (the database passphrase),
     * nook.db and nook.db-wal (the SQLCipher files as they are, still encrypted with db.key),
     * settings.json, wallpaper.jpg, me.jpg and peer.jpg (profile photos) and media/<file>
     * (already sealed, copied as they are).
     */
    suspend fun backup(out: OutputStream, passphrase: CharArray) = withContext(Dispatchers.IO) {
        backupRunning.value = true
        val work = File(app.cacheDir, "backup").apply { deleteRecursively(); mkdirs() }
        try {
            val dbVersion = copyDatabase(work)
            ZipOutputStream(BackupCrypto.sealing(out, passphrase)).use { zip ->
                // Media is already encrypted and won't shrink, so spend as little time as possible on it.
                zip.setLevel(Deflater.BEST_SPEED)
                fun putBytes(name: String, bytes: ByteArray) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                fun putFile(name: String, file: File) {
                    zip.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(zip, 64 * 1024) }
                    zip.closeEntry()
                }
                val manifest = JSONObject()
                    .put("format", BACKUP_FORMAT)
                    .put("db", dbVersion)
                    .put("app", BuildConfig.VERSION_NAME)
                    .put("created", System.currentTimeMillis())
                putBytes("manifest.json", manifest.toString().toByteArray())
                putBytes("db.key", KeyVault.databasePassphrase(app))
                putFile("nook.db", File(work, "nook.db"))
                File(work, "nook.db-wal").takeIf { it.exists() }?.let { putFile("nook.db-wal", it) }
                putBytes("settings.json", settings.backupJson().toByteArray())
                photos.wallpaperPath.takeIf { it.exists() }?.let { putFile("wallpaper.jpg", it) }
                photos.myPhotoPath.takeIf { it.exists() }?.let { putFile("me.jpg", it) }
                photos.peerPhotoPath.takeIf { it.exists() }?.let { putFile("peer.jpg", it) }
                photos.mediaDir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".tmp") }
                    ?.forEach { putFile("media/" + it.name, it) }
                stickers.dir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".tmp") }
                    ?.forEach { putFile("stickers/" + it.name, it) }
            }
        } finally {
            work.deleteRecursively()
            backupRunning.value = false
        }
    }

    /**
     * Copies the database files into [dir] while holding the database's write lock. Nothing can
     * write or checkpoint meanwhile, so the main file plus its write-ahead log are one consistent
     * snapshot. Returns the schema version.
     */
    private suspend fun copyDatabase(dir: File): Int = database.withTransaction {
        val main = app.getDatabasePath(NookDatabase.NAME)
        main.copyTo(File(dir, "nook.db"), overwrite = true)
        File(main.path + "-wal").takeIf { it.exists() }?.copyTo(File(dir, "nook.db-wal"), overwrite = true)
        database.openHelper.writableDatabase.version
    }

    /**
     * Restores a backup on a phone that isn't paired yet. Everything is unpacked and checked
     * first; only then is this install's database swapped out. Nook must restart afterwards.
     * Throws [BackupCrypto.WrongPassphraseException], [BackupCrypto.DamagedException] or
     * IllegalStateException with a message meant for the person.
     */
    suspend fun restore(input: InputStream, passphrase: CharArray) = withContext(Dispatchers.IO) {
        check(chat.currentPeer() == null) { "This phone is already paired. Restore only works on a fresh install." }
        val work = File(app.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        val mediaWork = File(work, "media").apply { mkdirs() }
        val stickersWork = File(work, "stickers").apply { mkdirs() }
        try {
            var manifest: JSONObject? = null
            var dbKey: ByteArray? = null
            var settingsJson: String? = null
            val safeName = Regex("[A-Za-z0-9._-]+")
            val opened = BackupCrypto.opening(input, passphrase)
            ZipInputStream(opened).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    when {
                        name == "manifest.json" -> manifest = JSONObject(zip.readBytes().decodeToString())
                        name == "db.key" -> dbKey = zip.readBytes()
                        name == "settings.json" -> settingsJson = zip.readBytes().decodeToString()
                        name == "nook.db" -> File(work, "nook.db").outputStream().use { zip.copyTo(it, 64 * 1024) }
                        name == "nook.db-wal" -> File(work, "nook.db-wal").outputStream().use { zip.copyTo(it, 64 * 1024) }
                        name == "wallpaper.jpg" -> File(work, "wallpaper.jpg").outputStream().use { zip.copyTo(it) }
                        name == "me.jpg" || name == "peer.jpg" -> File(work, name).outputStream().use { zip.copyTo(it) }
                        name.startsWith("media/") && name.removePrefix("media/").matches(safeName) ->
                            File(mediaWork, name.removePrefix("media/")).outputStream().use { zip.copyTo(it, 64 * 1024) }
                        name.startsWith("stickers/") && name.removePrefix("stickers/").matches(safeName) ->
                            File(stickersWork, name.removePrefix("stickers/")).outputStream().use { zip.copyTo(it, 64 * 1024) }
                    }
                    zip.closeEntry()
                }
                // Read to the very end so a file that was cut short is noticed.
                val sink = ByteArray(64 * 1024)
                while (opened.read(sink) != -1) Unit
            }
            val m = manifest ?: throw BackupCrypto.DamagedException("no manifest")
            check(m.optInt("format") == BACKUP_FORMAT) { "This backup was made by a newer Nook. Update Nook first." }
            check(m.optInt("db") in 1..NookDatabase.VERSION) { "This backup was made by a newer Nook. Update Nook first." }
            val key = dbKey?.takeIf { it.size == 32 } ?: throw BackupCrypto.DamagedException("no key")
            val restoredDb = File(work, "nook.db").takeIf { it.length() > 0 } ?: throw BackupCrypto.DamagedException("no database")

            // Point of no return: swap in the restored database, key, media and settings.
            RelayService.stop(app)
            ScheduleReceiver.arm(app, null)
            try { database.close() } catch (_: Exception) {}
            app.deleteDatabase(NookDatabase.NAME)
            val dbFile = app.getDatabasePath(NookDatabase.NAME).also { it.parentFile?.mkdirs() }
            moveFile(restoredDb, dbFile)
            File(work, "nook.db-wal").takeIf { it.exists() }?.let { moveFile(it, File(dbFile.path + "-wal")) }
            KeyVault.replacePassphrase(app, key)
            photos.deleteAll()
            mediaWork.listFiles()?.forEach { moveFile(it, File(photos.mediaDir, it.name)) }
            stickers.deleteAll()
            stickersWork.listFiles()?.forEach { moveFile(it, File(stickers.dir, it.name)) }
            photos.deleteWallpaper()
            File(work, "wallpaper.jpg").takeIf { it.exists() }?.let { moveFile(it, photos.wallpaperPath) }
            File(work, "me.jpg").takeIf { it.exists() }?.let { moveFile(it, photos.myPhotoPath) }
            File(work, "peer.jpg").takeIf { it.exists() }?.let { moveFile(it, photos.peerPhotoPath) }
            settings.restoreJson(settingsJson ?: "{}")
            Notifications.cancelAll(app)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun moveFile(from: File, to: File) {
        to.delete()
        if (!from.renameTo(to)) {
            from.copyTo(to, overwrite = true)
            from.delete()
        }
    }

    /**
     * Deletes keys, messages and settings. The database file and its Keystore key are destroyed,
     * so not even a leftover copy of the file can be opened. The app process exits afterwards.
     */
    fun wipeEverything() {
        RelayService.stop(app)
        ScheduleReceiver.arm(app, null)
        try { database.close() } catch (_: Exception) {}
        app.deleteDatabase(NookDatabase.NAME)
        photos.deleteAll()
        stickers.deleteAll()
        wallpaperPhoto.value = null
        myPhoto.value = null
        peerPhoto.value = null
        KeyVault.destroy(app)
        settings.clear()
        Notifications.cancelAll(app)
        Notifications.removeShortcuts(app)
    }
}

/** Version of the backup file's contents; bumped only if the layout inside changes. */
private const val BACKUP_FORMAT = 1

val Context.appContainer: AppContainer
    get() = (applicationContext as NookApplication).container
