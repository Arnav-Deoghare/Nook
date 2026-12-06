package com.arnav.nook

import android.app.Application
import android.content.Context
import android.util.Log
import com.arnav.nook.crypto.KeyVault
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.PhotoStore
import com.arnav.nook.data.VideoPrep
import com.arnav.nook.data.VoicePlayer
import com.arnav.nook.data.VoiceRecorder
import com.arnav.nook.data.SettingsStore
import com.arnav.nook.data.db.NookDatabase
import com.arnav.nook.transport.Notifications
import com.arnav.nook.transport.NtfyClient
import com.arnav.nook.transport.RelayService
import com.arnav.nook.transport.ScheduleReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class NookApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

enum class Connection { OFFLINE, CONNECTING, CONNECTED }

/** Holds the shared database, repositories and relay. Reach it from anywhere with context.appContainer. */
class AppContainer(private val app: Application) {

    /** For work that must finish even if the screen goes away, such as posting a message. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settings = SettingsStore(app)
    private val database = NookDatabase.open(app)
    val photos = PhotoStore(app)
    val chat = ChatRepository(database, photos)
    val voiceRecorder = VoiceRecorder(app, photos)
    val voicePlayer by lazy { VoicePlayer(app) }
    val videoPrep = VideoPrep(app, photos)
    val relay = NtfyClient(settings)

    /** State of the receiving connection, updated by [RelayService]. */
    val connection = MutableStateFlow(Connection.OFFLINE)

    /** Last reason the outbox could not post, or null when everything went through. */
    val sendProblem = MutableStateFlow<String?>(null)

    /** True while the chat screen is on screen, so we skip notifications and send read receipts. */
    val chatVisible = MutableStateFlow(false)

    /** Forces screenshot blocking on, e.g. while a view-once photo is open. */
    val forceSecure = MutableStateFlow(false)

    /** Until when to show "typing…" for the other person (epoch millis). */
    val peerTypingUntil = MutableStateFlow(0L)

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready

    private val outboxKick = Channel<Unit>(Channel.CONFLATED)
    private val mediaKick = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var lastTypingSent = 0L

    init {
        Notifications.createChannels(app)
        appScope.launch {
            try {
                chat.identity()
                photos.clearOpenCopies()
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
        if (!settings.typingIndicator.value || connection.value != Connection.CONNECTED) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 8_000L) return
        lastTypingSent = now
        appScope.launch {
            try {
                val env = chat.typingEnvelope() ?: return@launch
                relay.publish(env.topic, env.payload)
            } catch (_: Exception) {
            }
        }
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
                uploads@ for (m in chat.pendingUploads()) {
                    val sealed = chat.readSealed(m)
                    if (sealed == null) {
                        chat.failUpload(m.id, "Photo file missing")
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
        KeyVault.destroy(app)
        settings.clear()
        Notifications.cancelAll(app)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as NookApplication).container
