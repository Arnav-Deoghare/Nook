package com.arnav.nook

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.room.withTransaction
import com.arnav.nook.chat.PhotoSource
import com.arnav.nook.chat.PickedFile
import com.arnav.nook.crypto.BackupCrypto
import com.arnav.nook.crypto.KeyVault
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.LaptopRelay
import com.arnav.nook.data.PhotoStore
import com.arnav.nook.data.StickerStore
import com.arnav.nook.data.VideoPrep
import com.arnav.nook.data.VoicePlayer
import com.arnav.nook.data.VoiceRecorder
import com.arnav.nook.data.SettingsStore
import com.arnav.nook.data.db.NookDatabase
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.OutboxEntity
import com.arnav.nook.data.db.preview
import com.arnav.nook.transport.Notifications
import com.arnav.nook.transport.NtfyClient
import com.arnav.nook.crypto.MediaCrypto
import com.arnav.nook.data.PeerProfile
import com.arnav.nook.data.PeerTheme
import com.arnav.nook.ui.theme.Accents
import com.arnav.nook.ui.theme.WallpaperNames
import com.arnav.nook.util.Format
import kotlinx.coroutines.Job
import java.security.SecureRandom
import com.arnav.nook.transport.RelayService
import com.arnav.nook.transport.CallManager
import com.arnav.nook.transport.DirectLink
import com.arnav.nook.data.Received
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.groupId
import com.arnav.nook.data.db.groupNotificationText
import com.arnav.nook.transport.ScheduleReceiver
import com.arnav.nook.transport.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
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
        // First, so that a crash while Nook starts is recorded too.
        CrashLog.install(this)
        Format.use24Hour = android.text.format.DateFormat.is24HourFormat(this)
        container = AppContainer(this)
        // Every time Nook comes to the screen, try to go direct with the other phone.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                when (event) {
                    androidx.lifecycle.Lifecycle.Event.ON_START -> {
                        Format.use24Hour = android.text.format.DateFormat.is24HourFormat(this)
                        container.direct.setAppOpen(true)
                        container.calls.setOnScreen(true)
                        container.laptopWake.trySend(Unit)
                        container.updater.setOnScreen(true)
                    }
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                        container.direct.setAppOpen(false)
                        container.calls.setOnScreen(false)
                        container.updater.setOnScreen(false)
                    }
                    else -> Unit
                }
            }
        )
    }
}

/**
 * Keeps the last few crashes in a plain text file in Nook's private storage, for Settings > Report a
 * problem. Nothing is ever sent from here: the file leaves the phone only if you share it yourself.
 */
object CrashLog {
    private const val FILE = "crash-log.txt"
    private const val KEEP = 5
    private const val MAX_ENTRY = 4_000
    private const val MAX_FRAMES = 25
    private const val MAX_CAUSES = 4
    private const val SEPARATOR = "\n----------\n"

    // The file isn't encrypted, so anything that could be part of a message, a link or a key stays out.
    private val ADDRESS = Regex("""\w+://\S+""")
    private val KEY = Regex("""[A-Za-z0-9+/=_-]{32,}""")

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Records every uncaught exception, then lets Android close Nook as usual. */
    fun install(context: Context) {
        val app = context.applicationContext
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(app, thread.name, error)
            } catch (_: Throwable) {
                // Out of memory or storage: the crash itself must still go through.
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** The saved crashes, newest first. */
    @Synchronized
    fun entries(context: Context): List<String> = try {
        file(context).readText().split(SEPARATOR).filter { it.isNotBlank() }
    } catch (e: java.io.IOException) {
        emptyList()
    }

    @Synchronized
    fun clear(context: Context) {
        file(context).delete()
    }

    /** What "Report a problem" shows and shares: the app and phone, then the crashes. */
    fun report(entries: List<String>): String =
        "Nook ${BuildConfig.VERSION_NAME}\n" +
            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}\n\n" +
            if (entries.isEmpty()) "No crashes recorded." else entries.joinToString(SEPARATOR)

    @Synchronized
    private fun record(context: Context, thread: String, error: Throwable) {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.US).format(java.util.Date())
        val entry = "$time, Nook ${BuildConfig.VERSION_NAME}, thread $thread\n" + describe(error)
        val kept = (listOf(entry.take(MAX_ENTRY)) + entries(context)).take(KEEP)
        // Written beside the old log and swapped in, so dying halfway can't lose the earlier crashes.
        val fresh = File(context.filesDir, "$FILE.new")
        fresh.writeText(kept.joinToString(SEPARATOR))
        fresh.renameTo(file(context))
    }

    /** A shortened stack trace that keeps the root cause, which a plain cut-off would lose. */
    private fun describe(error: Throwable): String {
        val causes = generateSequence(error) { it.cause }.take(20).toList()
        val shown = if (causes.size <= MAX_CAUSES) causes else causes.take(MAX_CAUSES - 1) + causes.last()
        val frames = MAX_FRAMES / shown.size
        return shown.withIndex().joinToString("\n") { (i, e) ->
            val trace = e.stackTrace
            (if (i == 0) "" else "Caused by: ") + e.javaClass.name + message(e) +
                trace.take(frames).joinToString("") { "\n  at $it" } +
                if (trace.size > frames) "\n  ... ${trace.size - frames} more" else ""
        }
    }

    private fun message(e: Throwable): String {
        // JSON errors quote the text they couldn't read, which can be a decrypted message, and an
        // error wrapped around one repeats it.
        if (generateSequence(e) { it.cause }.take(20).any { it is org.json.JSONException }) return ""
        val m = e.message?.replace(ADDRESS, "<address>")?.replace(KEY, "<hidden>") ?: return ""
        return ": " + m.replace('\n', ' ').take(300)
    }
}

enum class Connection { OFFLINE, CONNECTING, CONNECTED }

/** ntfy.sh refuses attachments larger than this (encrypted size). */
private const val NTFY_SH_FILE_LIMIT = 2_000_000

/** Other relays take 15 MB unless their owner changed it. */
private const val RELAY_FILE_LIMIT = 15_000_000

/** Receipts for the main relay wait this long, so a burst needs only one and a read receipt can do the job. */
private const val RECEIPT_DELAY_MS = 3_000L

/** After hearing from the other phone through the laptop, it counts as reachable there this long. */
private const val LAPTOP_FRESH_MS = 60_000L

/** How long the other phone gets to answer an "are you there?" through the laptop. */
private const val LAPTOP_PING_MS = 4_000L

/** How long to leave the laptop out of sending after it failed, or after the other phone didn't confirm. */
private const val LAPTOP_FAILED_MS = 30_000L
private const val LAPTOP_UNHEARD_MS = 300_000L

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
        override fun relayConnected() = online
        override suspend fun sendSignal(json: JSONObject): Boolean {
            val env = chat.signalEnvelope(json) ?: return false
            return publishNow(env)
        }
        override suspend fun onEnvelope(payload: String) = onReceived(chat.receive(null, payload))
        override fun onFileStored() = kickMedia()
    })
    /** Audio and video calls. They need the laptop relay to be on. */
    val calls = CallManager(app, object : CallManager.Host {
        override suspend fun laptop() = laptopIfHeard()
        override suspend fun sendSignal(json: JSONObject): Boolean {
            val env = chat.signalEnvelope(json) ?: return false
            // Both ways at once, for speed; the copy that arrives second is dropped as a repeat.
            val sentDirectly = direct.sendQuick(env.payload)
            val laptop = if (laptopConnected.value) relay.laptop() else null
            if (laptop != null && relay.publish(env.topic, env.payload, laptop) is NtfyClient.PublishResult.Ok) return true
            return relay.publish(env.topic, env.payload) is NtfyClient.PublishResult.Ok || sentDirectly
        }
        override suspend fun addNotice(text: String) = chat.addNotice(text)
        override suspend fun peerName() = chat.currentPeer()?.name ?: "them"
        override fun stopOtherAudio() {
            appScope.launch(Dispatchers.Main) {
                voiceRecorder.cancel()
                voicePlayer.stop()
            }
        }
        override suspend fun missed(video: Boolean, at: Long) {
            val name = chat.currentPeer()?.name ?: return
            chat.addNotice((if (video) "Missed video call" else "Missed voice call") + " · ${Format.time(at)}")
            Notifications.missedCall(app, name, video)
        }
    })
    val updater = Updater(app, settings, appScope) {
        // Installing closes Nook, which would lose these.
        backupRunning.value || draft.text.isNotBlank() || pickedPhoto.value != null ||
            pickedStack.value.isNotEmpty() || pickedFile.value != null || calls.state.value != null
    }

    /** True while "Pair again" is showing the pairing screen over an existing chat. */
    val repairing = MutableStateFlow(false)

    /** True while a backup is being written, so Settings can show it. */
    val backupRunning = MutableStateFlow(false)

    /** State of the main relay's receiving connection, updated by [RelayService]. */
    val publicConnection = MutableStateFlow(Connection.OFFLINE)

    /** True while this phone is connected to the laptop relay. */
    val laptopConnected = MutableStateFlow(false)

    /** Connected to either relay, or else how the main one is doing. */
    val connection: StateFlow<Connection> = combine(publicConnection, laptopConnected) { main, laptop ->
        if (laptop) Connection.CONNECTED else main
    }.stateIn(appScope, SharingStarted.Eagerly, Connection.OFFLINE)

    /** The same as [connection] being CONNECTED, but true from the very moment a relay connects. */
    private val online: Boolean get() = laptopConnected.value || publicConnection.value == Connection.CONNECTED

    /** Makes the laptop connection retry at once instead of waiting out its pause. */
    val laptopWake = Channel<Unit>(Channel.CONFLATED)

    /** Skip the laptop for sending until then: it failed, or the other phone didn't confirm in time. */
    @Volatile private var laptopPausedUntil = 0L

    /** When something last came from the other phone through the laptop, so it's surely listening there. */
    private val laptopHeardAt = MutableStateFlow(0L)
    private val laptopReceipts = Channel<String>(Channel.UNLIMITED)
    private val relayReceiptKick = Channel<Unit>(Channel.CONFLATED)

    /** Last reason the outbox could not post, or null when everything went through. */
    val sendProblem = MutableStateFlow<String?>(null)

    /** True while the chat screen is on screen, so we skip notifications and send read receipts. */
    val chatVisible = MutableStateFlow(false)

    /** Forces screenshot blocking on, e.g. while a view-once photo is open. */
    val forceSecure = MutableStateFlow(false)

    /**
     * What you were writing, and what you picked to send. Kept here so it's still there after another
     * screen, or the app lock, took the chat's place. In memory only.
     */
    @Volatile var draft = Draft()
    val pickedPhoto = MutableStateFlow<PhotoSource?>(null)
    val pickedStack = MutableStateFlow<List<Uri>>(emptyList())
    val pickedFile = MutableStateFlow<PickedFile?>(null)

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
    private var petSendDelay: Job? = null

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
        // An update that was on its way when Nook was closed carries on.
        appScope.launch {
            ready.first { it }
            updater.resume()
        }
        appScope.launch { runOutbox() }
        appScope.launch { runMedia() }
        appScope.launch { runLaptopReceipts() }
        appScope.launch { runRelayReceipts() }
        // How big a file can be depends on which relay would take it.
        appScope.launch {
            combine(laptopConnected, settings.laptopConfirmed, settings.laptop, settings.relayUrl, chat.peer) { up, confirmed, _, main, peer ->
                val viaLaptop = up && peer != null && confirmed == settings.laptopKey(peer.pairedAt)
                if (viaLaptop || !isNtfySh(main)) ChatRepository.MAX_MEDIA_BYTES else ChatRepository.MAX_NTFY_SH_BYTES
            }.collect { ChatRepository.relayMediaBytes = it }
        }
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
     * Encrypts [file] with a fresh key and puts it on the relay. Gives its (url, key, hash), or null
     * if the relay won't take it; calls [retryLater] if it might later.
     */
    private suspend inline fun uploadPhoto(file: File, retryLater: () -> Nothing): Triple<String, ByteArray, String>? {
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val sealed = MediaCrypto.seal(key, withContext(Dispatchers.IO) { file.readBytes() })
        return when (val r = upload(sealed)) {
            is NtfyClient.UploadResult.Ok -> Triple(r.url, key, MediaCrypto.digest(sealed))
            is NtfyClient.UploadResult.RetryLater -> retryLater()
            is NtfyClient.UploadResult.Failed -> null
        }
    }

    /** Fetches and decrypts a photo the other phone put on the relay, trying up to 5 times. */
    private suspend fun downloadPhoto(url: String, key: ByteArray, hash: String?): ByteArray? {
        repeat(5) { attempt ->
            when (val r = relay.download(url)) {
                is NtfyClient.DownloadResult.Ok ->
                    return if (hash.isNullOrBlank() || MediaCrypto.digest(r.bytes) == hash) MediaCrypto.open(key, r.bytes) else null
                is NtfyClient.DownloadResult.Gone -> return null
                is NtfyClient.DownloadResult.RetryLater -> delay(minOf(r.seconds * 1000L, 60_000L) * (attempt + 1))
            }
        }
        return null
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
            photo = uploadPhoto(file) { return false }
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
                downloadPhoto(url, key, p.photoHash)?.let { photos.savePeerPhoto(it) }
            }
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
            photo = uploadPhoto(file) { return false }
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
                    val plain = downloadPhoto(url, key, t.photoHash)
                    // A newer change may have come in while this downloaded.
                    if (plain != null && settings.themeAt.value == t.at && photos.saveSharedWallpaper(plain)) {
                        settings.setWallpaper(SettingsStore.WALLPAPER_PHOTO)
                        loadWallpaperPhoto()
                    }
                }
            }
        }
    }

    /**
     * Your pet goes to the other phone, after a moment so that trying a few sends only the last one.
     * Also called after pairing, when their phone doesn't know it yet.
     */
    fun petChanged() {
        settings.setPetDirty(true)
        petSendDelay?.cancel()
        petSendDelay = appScope.launch {
            delay(2_500L)
            kickMedia()
        }
    }

    /** Their phone said which pet they have. */
    private fun onPeerPet(pet: Int) {
        // The first time means their Nook has only now learned about pets, so it missed mine if I
        // sent it before: say it again.
        val first = settings.peerPet.value == SettingsStore.PET_UNKNOWN
        settings.setPeerPet(pet)
        if (first) petChanged()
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
        if (!online && !direct.isUp) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 8_000L) return
        lastTypingSent = now
        appScope.launch {
            try {
                val env = chat.typingEnvelope() ?: return@launch
                if (!direct.sendQuick(env.payload)) publishNow(env)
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
        r.pet?.let { onPeerPet(it) }
        r.laptop?.let { onPeerLaptop(it) }
        r.signal?.let { s -> appScope.launch { direct.onSignal(s) } }
        r.call?.let { calls.onSignal(it) }
        if (r.confirms) chat.currentPeer()?.let { settings.relayConfirmedFor = it.pairedAt }
        r.resend?.let {
            chat.sendMediaAgain(it)
            kickMedia()
            kickOutbox()
        }
        if (r.mediaAgain) kickMedia()
        r.reaction?.let { (m, emoji) -> onReaction(m, emoji) }
        r.message?.let { m ->
            if (m.hasMedia) kickMedia()
            onNewMessage(m)
        }
        // After the read receipt, if there is one: that confirms them too.
        relayReceiptKick.trySend(Unit)
    }

    private suspend fun onReaction(m: MessageEntity, emoji: String) {
        if (chatVisible.value) return
        val peer = chat.currentPeer() ?: return
        Notifications.reaction(
            app, peer.name,
            if (settings.notificationPreview.value) "Reacted $emoji to “${m.preview()}”" else "Reacted to a message",
        )
    }

    private suspend fun onNewMessage(m: MessageEntity) {
        if (chatVisible.value) {
            if (chat.markRead(settings.readReceipts.value)) kickOutbox()
            return
        }
        val peer = chat.currentPeer() ?: return
        val unread = try { chat.unreadMessages() } catch (e: Exception) { emptyList() }
        // A stack of photos is one line and one count, and only its first photo makes a sound.
        val groups = unread.groupBy { it.groupId }.values
        Notifications.message(
            app,
            kind = Notifications.Kind.of(m),
            peerName = peer.name,
            lines = if (settings.notificationPreview.value) groups.map { it.groupNotificationText() to it.first().localAt } else null,
            unread = groups.size.coerceAtLeast(1),
            silent = m.stackId != null && unread.count { it.stackId == m.stackId } > 1,
        )
    }

    // ---------------------------------------------------------------- laptop relay

    /** The laptop relay if messages can go there now: connected, and the other phone listens there too. */
    private suspend fun laptopForSending(): NtfyClient.Server? {
        if (!laptopConnected.value || System.currentTimeMillis() < laptopPausedUntil) return null
        val peer = chat.currentPeer() ?: return null
        if (settings.laptopConfirmed.value != settings.laptopKey(peer.pairedAt)) return null
        return relay.laptop()
    }

    private fun pauseLaptop(ms: Long) {
        laptopPausedUntil = System.currentTimeMillis() + ms
    }

    /**
     * The laptop relay if the other phone is reachable there right now, asking it when that isn't
     * known. For things that aren't sent again when nobody confirms them: files and quick signals.
     */
    private suspend fun laptopIfHeard(): NtfyClient.Server? {
        val server = laptopForSending() ?: return null
        val asked = System.currentTimeMillis()
        if (asked - laptopHeardAt.value < LAPTOP_FRESH_MS) return server
        val ping = chat.pingEnvelope() ?: return null
        if (relay.publish(ping.topic, ping.payload, server) !is NtfyClient.PublishResult.Ok) {
            pauseLaptop(LAPTOP_FAILED_MS)
            return null
        }
        if (withTimeoutOrNull(LAPTOP_PING_MS) { laptopHeardAt.first { it >= asked } } != null) return server
        // Nobody there. Hearing from them again ends this early.
        pauseLaptop(LAPTOP_FAILED_MS)
        kickOutbox()
        return null
    }

    /** Posts something that is never queued: through the laptop if they're there, else the main relay. */
    private suspend fun publishNow(env: OutboxEntity): Boolean {
        val laptop = laptopIfHeard()
        if (laptop != null && relay.publish(env.topic, env.payload, laptop) is NtfyClient.PublishResult.Ok) return true
        return relay.publish(env.topic, env.payload) is NtfyClient.PublishResult.Ok
    }

    /** Puts an encrypted file on the laptop if they can fetch it there, else on the main relay. */
    private suspend fun upload(sealed: ByteArray): NtfyClient.UploadResult {
        val laptop = laptopIfHeard()
        if (laptop != null) {
            val r = relay.uploadAttachment(sealed, laptop)
            if (r is NtfyClient.UploadResult.Ok && r.url.startsWith(laptop.url + "/")) return r
        }
        val limit = if (isNtfySh(settings.relayUrl.value)) NTFY_SH_FILE_LIMIT else RELAY_FILE_LIMIT
        if (sealed.size > limit) {
            return NtfyClient.UploadResult.Failed("Too big without a direct connection. Retry with the chat open on both phones.")
        }
        return relay.uploadAttachment(sealed)
    }

    private fun isNtfySh(url: String) = url.trimEnd('/').equals(SettingsStore.DEFAULT_RELAY, ignoreCase = true)

    /** Sends receipts for messages that came through the main relay and no read receipt has confirmed. */
    private suspend fun runRelayReceipts() {
        while (true) {
            relayReceiptKick.receive()
            delay(RECEIPT_DELAY_MS)
            while (true) {
                val ids = chat.takeUnconfirmed()
                if (ids.isEmpty()) break
                val sent = try {
                    val env = chat.receiptEnvelope(ids)
                    env != null && (direct.sendQuick(env.payload) || publishNow(env))
                } catch (e: Exception) {
                    Log.w("NookRelay", "Receipt failed: ${e.message}")
                    false
                }
                if (!sent) {
                    // If this never works out they post the message again, and that is confirmed then.
                    chat.putBackUnconfirmed(ids)
                    delay(60_000L)
                }
            }
        }
    }

    /** The laptop connection opened; [key] is the setup it belongs to. Tells the other phone once. */
    fun laptopOpened(key: String) {
        laptopPausedUntil = 0L
        laptopConnected.value = true
        appScope.launch {
            if (settings.laptopTold != key && chat.sendLaptop(settings.laptop.value)) settings.laptopTold = key
            kickOutbox()
        }
        kickMedia()
        direct.relayReady()
    }

    fun laptopClosed() {
        if (!laptopConnected.value) return
        laptopConnected.value = false
        // Anything unconfirmed on the laptop goes out through the main relay now.
        kickOutbox()
    }

    /**
     * Acts on one envelope that came through the laptop, and lets the other phone know it arrived.
     * [sentAt] is when the laptop got it (epoch millis): stored messages that arrive after a reconnect
     * don't mean the other phone is there now.
     */
    suspend fun onLaptopReceived(r: Received, payload: String, sentAt: Long) {
        if (r.genuine) {
            if (kotlin.math.abs(System.currentTimeMillis() - sentAt) < LAPTOP_FRESH_MS) {
                laptopHeardAt.value = System.currentTimeMillis()
                laptopPausedUntil = 0L
            }
            if (r.wantsReceipt) laptopReceipts.trySend(ChatRepository.envelopeId(payload))
        }
        onReceived(r)
        kickOutbox()
    }

    /** Sends receipts for what came through the laptop, a moment later so a burst needs only one. */
    private suspend fun runLaptopReceipts() {
        while (true) {
            val ids = mutableListOf(laptopReceipts.receive())
            delay(700L)
            while (ids.size < 40) ids += laptopReceipts.tryReceive().getOrNull() ?: break
            try {
                val server = relay.laptop() ?: continue
                val env = chat.receiptEnvelope(ids) ?: continue
                // If this is lost they send the message again, and the copy is dropped here.
                relay.publish(env.topic, env.payload, server)
            } catch (e: Exception) {
                Log.w("NookLaptop", "Receipt failed: ${e.message}")
            }
        }
    }

    /** You changed the laptop relay in the hidden settings. A blank [url] turns it off on both phones. */
    fun setLaptop(url: String, token: String) {
        val clean = url.trim().trimEnd('/')
        val at = maxOf(System.currentTimeMillis(), settings.laptop.value.at + 1)
        settings.setLaptop(LaptopRelay(clean, if (clean.isBlank()) "" else token.trim(), at))
        // A new address is shared once this phone has reached it (see laptopOpened).
        if (clean.isBlank()) appScope.launch {
            chat.sendLaptop(settings.laptop.value)
            kickOutbox()
        }
    }

    /** Their phone told us about the laptop relay: use the same one, unless this phone set it later. */
    private suspend fun onPeerLaptop(theirs: LaptopRelay) {
        val mine = settings.laptop.value
        if (theirs.at < mine.at) return
        val peer = chat.currentPeer() ?: return
        if (theirs.at > mine.at) {
            settings.setLaptop(theirs)
            if (theirs.url != mine.url) {
                chat.addNotice(peer.name + if (theirs.isSet) " set up a private relay for this chat" else " turned off the private relay")
            }
        }
        if (theirs.isSet) settings.setLaptopConfirmed(settings.laptopKey(peer.pairedAt))
        kickOutbox()
    }

    // ---------------------------------------------------------------- sending and media

    /**
     * Posts queued envelopes in order, one at a time: over the direct link if it's open, else through
     * the laptop, else the main relay, waiting politely when that pushes back. What the laptop takes
     * stays queued until the other phone confirms it, and goes through the main relay if it doesn't.
     * Chat messages the main relay takes are kept as well, and posted again if they're still
     * unconfirmed when it's about to forget them.
     */
    private suspend fun runOutbox() {
        while (true) {
            val laptop = try { if (direct.isUp) null else laptopForSending() } catch (e: Exception) { null }
            val item = try { chat.nextOutgoing(viaLaptop = laptop != null, repost = theyConfirm()) } catch (e: Exception) { null }
            if (item == null) {
                sendProblem.value = null
                val held = try { chat.oldestHeldAt() } catch (e: Exception) { null }
                val wait = if (held == null) 60_000L else held + ChatRepository.HELD_MS - System.currentTimeMillis()
                withTimeoutOrNull(wait.coerceIn(500L, 60_000L)) { outboxKick.receive() }
                continue
            }
            if (laptop != null) {
                if (item.laptopAt == null) {
                    if (relay.publish(item.topic, item.payload, laptop) is NtfyClient.PublishResult.Ok) {
                        chat.markHeld(item)
                        sendProblem.value = null
                        continue
                    }
                    pauseLaptop(LAPTOP_FAILED_MS)
                } else {
                    // Not confirmed in time: they can't reach the laptop now, so don't make others wait too.
                    pauseLaptop(LAPTOP_UNHEARD_MS)
                }
                // Start over without the laptop, so older unconfirmed envelopes go first.
                continue
            }
            // Straight to the other phone when the direct link is open; the relay otherwise.
            if (direct.isUp && direct.sendEnvelope(item.payload)) {
                chat.markDelivered(item)
                sendProblem.value = null
                continue
            }
            when (val r = relay.publish(item.topic, item.payload)) {
                is NtfyClient.PublishResult.Ok -> {
                    chat.markRelayed(item)
                    sendProblem.value = null
                }
                is NtfyClient.PublishResult.RetryLater -> {
                    sendProblem.value = r.reason
                    withTimeoutOrNull(r.seconds * 1000L) { outboxKick.receive() }
                }
            }
        }
    }

    /** Their Nook confirms messages from the main relay. Older ones don't, so nothing is posted twice for them. */
    private suspend fun theyConfirm(): Boolean {
        val at = settings.relayConfirmedFor
        return at != 0L && chat.currentPeer()?.pairedAt == at
    }

    /**
     * Uploads my encrypted photos and downloads theirs, one at a time. Downloads start as soon as
     * a photo message arrives, because the free relay only keeps files for a few hours.
     */
    private suspend fun runMedia() {
        while (true) {
            var wait = 60_000L
            try {
                if (settings.profileDirty.value && online) {
                    if (syncProfile()) settings.setProfileDirty(false) else wait = 30_000L
                }
                if (settings.themeDirty.value && online) {
                    val at = settings.themeAt.value
                    if (syncTheme()) {
                        // Changed again while sending? Then it stays marked and goes next round.
                        if (settings.themeAt.value == at) settings.setThemeDirty(false)
                    } else {
                        wait = 30_000L
                    }
                }
                if (settings.petDirty.value) {
                    val pet = settings.myPet.value
                    // False only while there's nobody to tell; the outbox takes it from there.
                    if (chat.sendPet(pet)) {
                        if (settings.myPet.value == pet) settings.setPetDirty(false)
                        kickOutbox()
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
                    when (val r = upload(sealed)) {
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
                            // The laptop being off mustn't hold up photos that are somewhere else.
                            if (relay.laptop()?.let { url.startsWith(it.url + "/") } == true) continue@downloads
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
        CrashLog.clear(app)
        Notifications.cancelAll(app)
        Notifications.removeShortcuts(app)
    }
}

/** A message being written: its text, and what it answers or edits. */
class Draft(val text: String = "", val replyingTo: String? = null, val editing: String? = null)

/** Version of the backup file's contents; bumped only if the layout inside changes. */
private const val BACKUP_FORMAT = 1

val Context.appContainer: AppContainer
    get() = (applicationContext as NookApplication).container
