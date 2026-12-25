package com.arnav.nook.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import com.arnav.nook.crypto.MediaCrypto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.coroutines.resume

/**
 * A direct phone-to-phone link (a WebRTC data channel) used beside the relay, so a busy chat
 * doesn't spend relay quota. It carries exactly the same encrypted envelopes as the relay, so the
 * end-to-end encryption doesn't change; WebRTC adds its own DTLS layer on top.
 *
 * Setting up: the phone that wants the link sends one "offer" and gets one "answer", both inside
 * the encrypted session over the relay (see [Signals]). Because those travel inside the session,
 * nobody in between can swap in their own link. Addresses come from Google's public STUN server;
 * there is no TURN relay, so on some mobile networks no direct route exists and Nook just keeps
 * using the relay.
 *
 * Every time Nook comes to the screen it tries to go direct straight away: the offer through the
 * relay doubles as the ping that wakes the other phone's link. It retries a few times while the
 * app stays open, and the link stays up for [LINGER_MS] after the app is closed on both phones.
 * Anything sent while it is down goes through the relay straight away.
 */
class DirectLink(private val app: Context, private val scope: CoroutineScope, private val signals: Signals) {

    /** What the link needs from the rest of the app. */
    interface Signals {
        /** True when the relay is connected, so an offer can actually reach the other phone. */
        fun relayConnected(): Boolean
        /** Queues an encrypted signalling message ("t":"rt") for the other phone through the relay. */
        suspend fun sendSignal(json: JSONObject): Boolean
        /** An envelope arrived over the link. Returns once it is safely stored. */
        suspend fun onEnvelope(payload: String)
        /** A file the other phone pushed has been stored; photo downloads can look for it. */
        fun onFileStored()
    }

    enum class State { OFF, CONNECTING, DIRECT }

    private val _state = MutableStateFlow(State.OFF)
    val state: StateFlow<State> = _state

    /** True when envelopes can go over the link right now. */
    val isUp: Boolean get() = _state.value == State.DIRECT && channel?.state() == DataChannel.State.OPEN &&
        iceState != PeerConnection.IceConnectionState.DISCONNECTED

    private val lock = Mutex()
    private val random = SecureRandom()
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    @Volatile private var channel: DataChannel? = null

    /** Identifies the current attempt, so a late answer for an old one is ignored. */
    private var sessionId = 0L
    private var offering = false
    private var attempt: Job? = null

    @Volatile private var appOpen = false
    /** Attempts in a row that found no route; after [MAX_TRIES] it waits for a new network or app open. */
    @Volatile private var failures = 0
    @Volatile private var wantUntil = 0L
    @Volatile private var remoteWants = false
    /** What this phone last told the other about wanting the link, so changes get sent. */
    @Volatile private var toldWant: Boolean? = null
    @Volatile private var lastTraffic = 0L
    @Volatile private var lastAttemptAt = 0L
    /** Set when no route was found; cleared when the network changes or the chat is opened again. */
    @Volatile private var gaveUp = false

    private val nextSeq = AtomicLong(1)
    private val acks = ConcurrentHashMap<Long, CompletableDeferred<Unit>>()
    private val fileAcks = ConcurrentHashMap<Long, CompletableDeferred<Boolean>>()
    private val inbox = Channel<Incoming>(Channel.UNLIMITED)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private sealed class Incoming {
        class Text(val json: JSONObject) : Incoming()
        class Bytes(val data: ByteArray) : Incoming()
    }

    private val inDir = File(app.noBackupFilesDir, "direct-in").apply { mkdirs() }
    private var receiving: ReceivingFile? = null

    private class ReceivingFile(val id: Long, val hash: String, val size: Long, val file: File, val out: FileOutputStream) {
        var written = 0L
    }

    init {
        scope.launch { handleIncoming() }
        scope.launch { manage() }
        // A new network may have a route the old one didn't.
        try {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        gaveUp = false
                        failures = 0
                        wake.trySend(Unit)
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "No network callback: ${e.message}")
        }
        // Files from an interrupted transfer, or never picked up, don't need to stay.
        val old = System.currentTimeMillis() - 24 * 3_600_000L
        inDir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    }

    // ---------------------------------------------------------------- wanting the link

    /** Nook came to the screen (any screen) or went to the background on this phone. */
    fun setAppOpen(open: Boolean) {
        if (open && !appOpen) {
            // A fresh start every time the app opens: try at once, whatever happened before.
            gaveUp = false
            failures = 0
            lastAttemptAt = 0L
        }
        appOpen = open
        if (!open) wantUntil = System.currentTimeMillis() + LINGER_MS
        wake.trySend(Unit)
    }

    /** The relay connected: a good moment to try, now that an offer can get through. */
    fun relayReady() {
        wake.trySend(Unit)
    }

    private fun localWants() = appOpen || System.currentTimeMillis() < wantUntil

    /** Opens the link when it's wanted and closes it when neither phone wants it any more. */
    private suspend fun manage() {
        while (true) {
            withTimeoutOrNull(15_000L) { wake.receive() }
            try {
                val now = System.currentTimeMillis()
                when (_state.value) {
                    State.OFF -> if (localWants() && !gaveUp && signals.relayConnected() &&
                        now - lastAttemptAt > RETRY_GAP_MS
                    ) {
                        startOffer()
                    }
                    State.DIRECT -> {
                        val wants = localWants()
                        if (wants != toldWant) {
                            toldWant = wants
                            sendControl(JSONObject().put("t", "w").put("w", wants))
                        }
                        if (!wants && !remoteWants && now - lastTraffic > LINGER_MS) {
                            sendControl(JSONObject().put("t", "bye"))
                            delay(300)
                            lock.withLock { teardown() }
                        }
                    }
                    State.CONNECTING -> Unit
                }
            } catch (e: Exception) {
                Log.w(TAG, "Link management failed: ${e.message}")
            }
        }
    }

    // ---------------------------------------------------------------- setting up

    private suspend fun startOffer() = lock.withLock {
        teardown()
        lastAttemptAt = System.currentTimeMillis()
        val id = random.nextLong().let { if (it == Long.MIN_VALUE) 1 else kotlin.math.abs(it) }
        sessionId = id
        offering = true
        _state.value = State.CONNECTING
        val conn = newConnection() ?: return@withLock fail("Couldn't start WebRTC")
        val dc = conn.createDataChannel("nook", DataChannel.Init().apply { ordered = true })
        attach(dc)
        val offer = conn.awaitCreate(offer = true) ?: return@withLock fail("No offer")
        if (!conn.awaitSetLocal(offer)) return@withLock fail("Couldn't use offer")
        val sdp = conn.awaitGathered() ?: return@withLock fail("No addresses")
        val sent = signals.sendSignal(signal("o", id, sdp))
        if (!sent) return@withLock fail("Couldn't send the offer", counts = false)
        watchAttempt(id)
    }

    /** Handles an offer or answer that came through the relay. */
    suspend fun onSignal(json: JSONObject) {
        val kind = json.optString("k")
        val id = json.optString("sid").toLongOrNull() ?: return
        val age = kotlin.math.abs(System.currentTimeMillis() - json.optLong("ts"))
        if (age > SIGNAL_MAX_AGE_MS) return
        val sdp = unpack(json.optString("sdp")) ?: return
        when (kind) {
            "o" -> lock.withLock {
                // Both phones offered at once: the larger id wins, so exactly one answer is sent.
                if (offering && _state.value == State.CONNECTING && sessionId > id) return@withLock
                teardown()
                sessionId = id
                offering = false
                lastAttemptAt = System.currentTimeMillis()
                _state.value = State.CONNECTING
                val conn = newConnection() ?: return@withLock fail("Couldn't start WebRTC")
                if (!conn.awaitSetRemote(SessionDescription(SessionDescription.Type.OFFER, sdp))) {
                    return@withLock fail("Bad offer")
                }
                val answer = conn.awaitCreate(offer = false) ?: return@withLock fail("No answer")
                if (!conn.awaitSetLocal(answer)) return@withLock fail("Couldn't use answer")
                val local = conn.awaitGathered() ?: return@withLock fail("No addresses")
                if (!signals.sendSignal(signal("a", id, local))) return@withLock fail("Couldn't send the answer", counts = false)
                watchAttempt(id)
            }
            "a" -> lock.withLock {
                if (!offering || id != sessionId || _state.value != State.CONNECTING) return@withLock
                val conn = pc ?: return@withLock
                if (!conn.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, sdp))) fail("Bad answer")
            }
        }
    }

    /** Gives up on an attempt that hasn't connected in time: probably no direct route on this network. */
    private fun watchAttempt(id: Long) {
        attempt?.cancel()
        attempt = scope.launch {
            delay(CONNECT_TIMEOUT_MS)
            lock.withLock {
                if (sessionId == id && _state.value == State.CONNECTING) {
                    fail("No direct route")
                }
            }
        }
    }

    private fun signal(kind: String, id: Long, sdp: String) = JSONObject()
        .put("t", "rt").put("k", kind).put("sid", id.toString())
        .put("ts", System.currentTimeMillis()).put("sdp", pack(sdp))

    private fun newConnection(): PeerConnection? {
        val f = factory ?: try {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions()
            )
            PeerConnectionFactory.builder().createPeerConnectionFactory().also { factory = it }
        } catch (e: Throwable) {
            Log.w(TAG, "WebRTC unavailable: ${e.message}")
            return null
        }
        val servers = STUN.map { PeerConnection.IceServer.builder(it).createIceServer() }
        val config = PeerConnection.RTCConfiguration(servers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val conn = f.createPeerConnection(config, observer) ?: return null
        pc = conn
        return conn
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) {
            iceState = s
            when (s) {
                PeerConnection.IceConnectionState.FAILED, PeerConnection.IceConnectionState.CLOSED -> {
                    // Null while teardown closes the old connection, which must not fail the next attempt.
                    val conn = pc
                    scope.launch {
                        lock.withLock { if (conn != null && pc === conn && _state.value != State.OFF) fail("Link lost ($s)") }
                    }
                }
                // Often a phone that went to sleep or changed network. WebRTC can take half a minute
                // to call it failed; meanwhile messages would wait on a dead link, so give up sooner.
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    val conn = pc
                    scope.launch {
                        delay(DISCONNECT_GRACE_MS)
                        lock.withLock {
                            if (pc === conn && iceState == PeerConnection.IceConnectionState.DISCONNECTED) fail("Link went quiet")
                        }
                    }
                }
                else -> Unit
            }
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {
            if (s == PeerConnection.IceGatheringState.COMPLETE) gathered?.complete(Unit)
        }
        override fun onIceCandidate(c: IceCandidate?) {}
        override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
        override fun onAddStream(s: MediaStream?) {}
        override fun onRemoveStream(s: MediaStream?) {}
        override fun onDataChannel(dc: DataChannel?) {
            if (dc != null) attach(dc)
        }
        override fun onRenegotiationNeeded() {}
    }

    @Volatile private var gathered: CompletableDeferred<Unit>? = null
    @Volatile private var iceState: PeerConnection.IceConnectionState? = null

    private fun attach(dc: DataChannel) {
        channel = dc
        dc.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) {}
            override fun onStateChange() {
                when (dc.state()) {
                    DataChannel.State.OPEN -> {
                        attempt?.cancel()
                        failures = 0
                        gaveUp = false
                        lastTraffic = System.currentTimeMillis()
                        _state.value = State.DIRECT
                        Log.i(TAG, "Direct link open")
                        toldWant = null
                        wake.trySend(Unit)
                    }
                    DataChannel.State.CLOSED -> scope.launch {
                        lock.withLock { if (channel === dc && _state.value != State.OFF) fail("Channel closed") }
                    }
                    else -> Unit
                }
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                // The buffer is reused once this returns, so copy it out first.
                val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
                lastTraffic = System.currentTimeMillis()
                if (buffer.binary) {
                    inbox.trySend(Incoming.Bytes(bytes))
                } else {
                    val json = try { JSONObject(String(bytes)) } catch (e: Exception) { return }
                    inbox.trySend(Incoming.Text(json))
                }
            }
        })
    }

    /** Ends the attempt or link. [counts] is false when the relay was the problem, not the route. */
    private fun fail(reason: String, counts: Boolean = true) {
        if (counts && _state.value == State.CONNECTING) {
            failures++
            if (failures >= MAX_TRIES) gaveUp = true
        }
        Log.i(TAG, "Direct link off: $reason (failed tries: $failures)")
        teardown()
    }

    /** Closes everything. Callers hold [lock], except during shutdown. */
    private fun teardown() {
        attempt?.cancel()
        attempt = null
        offering = false
        remoteWants = false
        iceState = null
        val dc = channel
        val conn = pc
        channel = null
        pc = null
        _state.value = State.OFF
        acks.values.forEach { it.cancel() }
        acks.clear()
        fileAcks.values.forEach { it.complete(false) }
        fileAcks.clear()
        try { dc?.unregisterObserver(); dc?.close(); dc?.dispose() } catch (_: Throwable) {}
        try { conn?.close(); conn?.dispose() } catch (_: Throwable) {}
        receiving?.let { r -> try { r.out.close() } catch (_: Exception) {}; r.file.delete() }
        receiving = null
        wake.trySend(Unit)
    }

    // ---------------------------------------------------------------- sending

    /** Sends one envelope and waits for the other phone to store it. False means use the relay. */
    suspend fun sendEnvelope(payload: String): Boolean {
        if (!isUp) return false
        val seq = nextSeq.getAndIncrement()
        val ack = CompletableDeferred<Unit>()
        acks[seq] = ack
        val ok = sendText(JSONObject().put("t", "env").put("i", seq).put("p", payload))
        val acked = ok && withTimeoutOrNull(ACK_TIMEOUT_MS) { try { ack.await(); true } catch (e: Exception) { false } } == true
        acks.remove(seq)
        if (!acked && _state.value == State.DIRECT) {
            // The other phone didn't confirm: treat the link as dead so everything after this goes
            // through the relay at once instead of each message waiting here first.
            lock.withLock { if (_state.value == State.DIRECT) fail("No reply over the link") }
        }
        return acked
    }

    /** Sends an envelope that doesn't matter if lost, such as "typing". */
    suspend fun sendQuick(payload: String): Boolean =
        isUp && sendText(JSONObject().put("t", "env").put("i", 0).put("p", payload))

    /**
     * Pushes an already-encrypted file to the other phone. Returns the address to put in the photo
     * message once the other phone has all of it and checked it, or null to use the relay instead.
     */
    suspend fun sendFile(sealed: ByteArray, hash: String): String? {
        if (!isUp || sealed.size > MAX_FILE_BYTES) return null
        val id = nextSeq.getAndIncrement()
        val ack = CompletableDeferred<Boolean>()
        fileAcks[id] = ack
        try {
            if (!sendText(JSONObject().put("t", "fb").put("id", id).put("h", hash).put("n", sealed.size))) return null
            var offset = 0
            while (offset < sealed.size) {
                if (!isUp) return null
                // Don't flood the channel: WebRTC closes it when its send buffer overflows.
                while ((channel?.bufferedAmount() ?: 0L) > MAX_BUFFERED) {
                    if (!isUp) return null
                    delay(15)
                }
                val end = minOf(offset + CHUNK, sealed.size)
                val frame = ByteBuffer.allocate(8 + end - offset).putLong(id).put(sealed, offset, end - offset)
                frame.flip()
                if (channel?.send(DataChannel.Buffer(frame, true)) != true) return null
                offset = end
                lastTraffic = System.currentTimeMillis()
            }
            if (!sendText(JSONObject().put("t", "fe").put("id", id))) return null
            val timeout = 30_000L + sealed.size / 20L // allow for about 20 KB/s
            val ok = withTimeoutOrNull(timeout) { ack.await() } == true
            return if (ok) URL_PREFIX + hash else null
        } finally {
            fileAcks.remove(id)
        }
    }

    /** The encrypted file behind a [URL_PREFIX] address, if it arrived; it is removed once taken. */
    fun takeFile(url: String): ByteArray? {
        val hash = url.removePrefix(URL_PREFIX)
        if (!hash.matches(HASH_RE)) return null
        val f = File(inDir, hash)
        if (!f.exists()) return null
        val bytes = try { f.readBytes() } catch (e: Exception) { return null }
        f.delete()
        return bytes
    }

    private suspend fun sendControl(json: JSONObject) {
        if (channel?.state() == DataChannel.State.OPEN) sendText(json)
    }

    private suspend fun sendText(json: JSONObject): Boolean = withContext(Dispatchers.IO) {
        val dc = channel ?: return@withContext false
        if (dc.state() != DataChannel.State.OPEN) return@withContext false
        lastTraffic = System.currentTimeMillis()
        try {
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(json.toString().toByteArray()), false))
        } catch (e: Throwable) {
            false
        }
    }

    // ---------------------------------------------------------------- receiving

    /** Handles frames one at a time, in the order they came. */
    private suspend fun handleIncoming() {
        for (item in inbox) {
            try {
                when (item) {
                    is Incoming.Bytes -> onChunk(item.data)
                    is Incoming.Text -> onText(item.json)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Bad frame: ${e.message}")
            }
        }
    }

    private suspend fun onText(json: JSONObject) {
        when (json.optString("t")) {
            "env" -> {
                val payload = json.optString("p")
                if (payload.isNotEmpty()) signals.onEnvelope(payload)
                val seq = json.optLong("i")
                if (seq != 0L) sendControl(JSONObject().put("t", "ack").put("i", seq))
            }
            "ack" -> acks[json.optLong("i")]?.complete(Unit)
            "w" -> remoteWants = json.optBoolean("w")
            "bye" -> {
                remoteWants = false
                if (!localWants()) lock.withLock { teardown() }
            }
            "fb" -> {
                receiving?.let { r -> try { r.out.close() } catch (_: Exception) {}; r.file.delete() }
                receiving = null
                val hash = json.optString("h")
                val size = json.optLong("n")
                if (!hash.matches(HASH_RE) || size <= 0 || size > MAX_FILE_BYTES) return
                val part = File(inDir, "$hash.part")
                receiving = ReceivingFile(json.optLong("id"), hash, size, part, FileOutputStream(part))
            }
            "fe" -> {
                val r = receiving ?: return
                receiving = null
                r.out.close()
                val ok = r.id == json.optLong("id") && r.written == r.size &&
                    withContext(Dispatchers.IO) { MediaCrypto.digest(r.file.readBytes()) } == r.hash
                if (ok) {
                    r.file.renameTo(File(inDir, r.hash))
                    signals.onFileStored()
                } else {
                    r.file.delete()
                }
                sendControl(JSONObject().put("t", "fa").put("id", r.id).put("ok", ok))
            }
            "fa" -> fileAcks[json.optLong("id")]?.complete(json.optBoolean("ok"))
        }
    }

    private fun onChunk(data: ByteArray) {
        val r = receiving ?: return
        if (data.size < 8) return
        val id = ByteBuffer.wrap(data, 0, 8).long
        if (id != r.id) return
        val n = data.size - 8
        if (r.written + n > r.size) {
            try { r.out.close() } catch (_: Exception) {}
            r.file.delete()
            receiving = null
            return
        }
        r.out.write(data, 8, n)
        r.written += n
    }

    // ---------------------------------------------------------------- WebRTC helpers

    private suspend fun PeerConnection.awaitCreate(offer: Boolean): SessionDescription? =
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine { cont ->
                val obs = object : SdpObserver {
                    override fun onCreateSuccess(sdp: SessionDescription?) { if (cont.isActive) cont.resume(sdp) }
                    override fun onSetSuccess() {}
                    override fun onCreateFailure(error: String?) { if (cont.isActive) cont.resume(null) }
                    override fun onSetFailure(error: String?) {}
                }
                if (offer) createOffer(obs, MediaConstraints()) else createAnswer(obs, MediaConstraints())
            }
        }

    private suspend fun PeerConnection.awaitSetLocal(sdp: SessionDescription): Boolean {
        gathered = CompletableDeferred()
        return awaitSet { setLocalDescription(it, sdp) }
    }

    private suspend fun PeerConnection.awaitSetRemote(sdp: SessionDescription): Boolean =
        awaitSet { setRemoteDescription(it, sdp) }

    private suspend fun awaitSet(call: (SdpObserver) -> Unit): Boolean =
        withTimeoutOrNull(10_000L) {
            suspendCancellableCoroutine { cont ->
                call(object : SdpObserver {
                    override fun onCreateSuccess(sdp: SessionDescription?) {}
                    override fun onSetSuccess() { if (cont.isActive) cont.resume(true) }
                    override fun onCreateFailure(error: String?) {}
                    override fun onSetFailure(error: String?) { if (cont.isActive) cont.resume(false) }
                })
            }
        } == true

    /**
     * Waits until every address is known, so one message carries them all (no back-and-forth of
     * single addresses over the relay), then returns the full description.
     */
    private suspend fun PeerConnection.awaitGathered(): String? {
        if (iceGatheringState() != PeerConnection.IceGatheringState.COMPLETE) {
            withTimeoutOrNull(GATHER_TIMEOUT_MS) { gathered?.await() }
        }
        return localDescription?.description
    }

    companion object {
        private const val TAG = "NookDirect"

        /** Photo addresses for files pushed over the link instead of stored on the relay. */
        const val URL_PREFIX = "nookdirect:"

        /** How long the link stays up after the chat is closed on both phones. */
        const val LINGER_MS = 5 * 60_000L

        /** Files larger than this never go over the link. */
        const val MAX_FILE_BYTES = 50_000_000

        private val STUN = listOf("stun:stun.l.google.com:19302", "stun:stun1.l.google.com:19302")
        // Long enough for the offer and answer to cross the relay to a phone that was asleep.
        private const val CONNECT_TIMEOUT_MS = 40_000L
        private const val MAX_TRIES = 3
        private const val GATHER_TIMEOUT_MS = 5_000L
        private const val RETRY_GAP_MS = 20_000L
        private const val SIGNAL_MAX_AGE_MS = 120_000L
        private const val ACK_TIMEOUT_MS = 4_000L
        private const val DISCONNECT_GRACE_MS = 5_000L
        private const val CHUNK = 60_000
        private const val MAX_BUFFERED = 2_000_000L
        private val HASH_RE = Regex("[0-9a-f]{64}")

        /** Shrinks a session description so it fits in one relay message. */
        fun pack(sdp: String): String {
            val d = Deflater(Deflater.BEST_COMPRESSION)
            d.setInput(sdp.toByteArray())
            d.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            d.end()
            return Base64.getEncoder().encodeToString(out.toByteArray())
        }

        fun unpack(packed: String): String? {
            val inf = Inflater()
            try {
                inf.setInput(Base64.getDecoder().decode(packed))
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                    out.write(buf, 0, n)
                    if (out.size() > 64_000) return null
                }
                return String(out.toByteArray())
            } catch (e: Exception) {
                return null
            } finally {
                inf.end()
            }
        }
    }
}
