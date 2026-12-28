package com.arnav.nook.transport

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.arnav.nook.crypto.Primitives
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionDependencies
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpTransceiver
import org.webrtc.SSLCertificateVerifier
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.resume

/** The call on this phone right now, for the call screen and the notifications. */
data class CallState(
    val id: String,
    val outgoing: Boolean,
    /** It was started as a video call. Either side can still turn the camera on or off. */
    val video: Boolean,
    val phase: Phase,
    /** [SystemClock.elapsedRealtime] when the two phones first connected; 0 before that. */
    val connectedAt: Long = 0L,
    val muted: Boolean = false,
    val camera: Boolean = false,
    val frontCamera: Boolean = true,
    val speaker: Boolean = false,
    val theirCamera: Boolean = false,
    val theyMuted: Boolean = false,
    /** Whether the laptop is carrying the call; null until that's known. */
    val viaLaptop: Boolean? = null,
    /** Why it ended, in [Phase.ENDED]. */
    val ended: String = "",
) {
    enum class Phase { CALLING, RINGING, INCOMING, CONNECTING, ACTIVE, RECONNECTING, ENDED }

    /** This phone's microphone may be in use (or is about to be). */
    val live: Boolean get() = phase != Phase.INCOMING && phase != Phase.ENDED
}

/**
 * Audio and video calls between the two phones, with WebRTC.
 *
 * What keeps them private:
 * - Every call makes new keys on the two phones (DTLS-SRTP). The fingerprints of those keys travel in
 *   the offer and answer, which go through the chat's own encrypted session, so whoever carries them
 *   can neither listen in nor put themselves in the middle.
 * - The media goes straight from phone to phone where the network allows it, else through the call
 *   relay on the laptop (a TURN server, behind Tailscale Funnel). That only sees encrypted packets.
 *   No public STUN or TURN server is involved.
 * - The microphone is only opened after you call or answer, and the camera only when you turn it on.
 *   The camera pauses while Nook isn't on the screen.
 *
 * Signals are {"t":"cl","k","c","ts",...} with c = the call's random id and k =
 * "o" offer (v = video call, sdp), "r" it's ringing here, "a" answer (sdp), "b" busy,
 * "h" hang up (d = declined), "u" new offer to reconnect a running call (sdp), "w" its answer (sdp).
 * Camera and mute changes go over a small data channel inside the call.
 *
 * Everything that changes the call runs on [scope], one thing at a time; after each suspension it has
 * to check that [current] is still the same call.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CallManager(private val app: Context, private val host: Host) {

    /** What calls need from the rest of the app. */
    interface Host {
        /** The laptop relay, when it's on and both phones use it; calls need it. */
        suspend fun laptop(): NtfyClient.Server?
        /** Sends one signal to the other phone, inside the encrypted session, as fast as possible. */
        suspend fun sendSignal(json: JSONObject): Boolean
        /** Puts a line such as "Voice call · 3:12" in the chat on this phone. */
        suspend fun addNotice(text: String)
        suspend fun peerName(): String
        /** A call starts to use the microphone and speaker: voice notes have to stop. */
        fun stopOtherAudio()
        /** Someone called while this phone couldn't be reached, or nobody picked up. */
        suspend fun missed(video: Boolean, at: Long)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val _state = MutableStateFlow<CallState?>(null)
    val state: StateFlow<CallState?> = _state

    /** The call goes on while you look at the chat. */
    val minimized = MutableStateFlow(false)

    /** Id of the call that was answered from its notification, until the call screen acts on it. */
    val answerRequested = MutableStateFlow<String?>(null)

    val localVideo = MutableStateFlow<VideoTrack?>(null)
    val remoteVideo = MutableStateFlow<VideoTrack?>(null)

    val egl: EglBase by lazy { EglBase.create() }

    private var current: Call? = null
    /** Calls that are over, so a late or reordered signal can't bring one back. */
    private val finished = ArrayDeque<String>()
    @Volatile private var onScreen = false

    private val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions()
        )
        val audio = JavaAudioDeviceModule.builder(app).createAudioDeviceModule()
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(audio)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
            .also { audio.release() } // the factory holds its own reference
    }

    private class Call(val id: String, val outgoing: Boolean, val video: Boolean) {
        /** Their offer, until the call is answered. */
        var offer: String? = null
        var offerSent = false
        var pc: PeerConnection? = null
        var control: DataChannel? = null
        var audioSource: AudioSource? = null
        var audioTrack: AudioTrack? = null
        var videoTransceiver: RtpTransceiver? = null
        var camera: CameraVideoCapturer? = null
        var cameraSource: VideoSource? = null
        var cameraTrack: VideoTrack? = null
        var cameraHelper: SurfaceTextureHelper? = null
        /** Completed once the addresses worth sending are known. */
        var gathered = CompletableDeferred<Unit>()
        var timeout: Job? = null
        var stats: Job? = null
        var reconnect: Job? = null
        var tone: ToneGenerator? = null
        var restarting = false
    }

    private inline fun update(change: (CallState) -> CallState) {
        _state.value = _state.value?.let(change)
    }

    private fun phase() = _state.value?.phase

    // ---------------------------------------------------------------- what the person does

    /** Calls the other phone. The microphone permission has to be granted already. */
    fun call(video: Boolean) = scope.launch {
        if (current != null) return@launch
        val c = begin(Primitives.hex(Primitives.randomBytes(16)), outgoing = true, video, CallState.Phase.CALLING)
        startAudio(c)
        setCamera(video)
        if (host.laptop() == null) {
            if (current === c) end(c, "Calls work while the laptop relay is on and both phones are connected to it.", null)
            return@launch
        }
        val sdp = try {
            if (current !== c || !connect(c)) return@launch
            describe(c, offer = true)
        } catch (e: Exception) {
            Log.w(TAG, "Call setup failed: ${e.message}")
            null
        }
        if (current !== c) return@launch
        // Set first: hanging up while this is on its way has to be told to them too.
        c.offerSent = sdp != null
        if (sdp == null || !send("o", c.id) { put("v", video).put("sdp", fit(sdp)) }) {
            if (current === c) end(c, "Couldn't start the call", null)
            return@launch
        }
        val name = host.peerName()
        if (current !== c || phase() != CallState.Phase.CALLING) return@launch
        c.timeout = scope.launch {
            delay(NO_REPLY_MS)
            if (current === c && phase() == CallState.Phase.CALLING) {
                end(c, "Couldn't reach $name. Both phones need the newest Nook and a connection.", "no answer", tell = true)
            }
        }
    }

    /** Answers the call that is ringing. The microphone permission has to be granted already. */
    fun answer(withCamera: Boolean) = scope.launch {
        val c = current ?: return@launch
        if (phase() != CallState.Phase.INCOMING) return@launch
        accept(c, withCamera)
    }

    private suspend fun accept(c: Call, withCamera: Boolean) {
        val offer = c.offer ?: return
        c.timeout?.cancel()
        update { it.copy(phase = CallState.Phase.CONNECTING) }
        startAudio(c)
        setCamera(withCamera)
        limitConnecting(c)
        val sdp = try {
            if (!connect(c)) return
            if (!c.set(remote = true, SessionDescription(SessionDescription.Type.OFFER, offer))) null
            else {
                adoptTransceivers(c)
                describe(c, offer = false)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Answering failed: ${e.message}")
            null
        }
        if (current !== c) return
        if (sdp == null || !send("a", c.id) { put("sdp", fit(sdp)) }) {
            if (current === c) end(c, "Couldn't connect the call", null, tell = true)
        }
    }

    /** Hangs up, cancels or declines, whichever fits. With [id], only that call. */
    fun hangUp(id: String? = null) = scope.launch {
        val c = current ?: return@launch
        if (id != null && id != c.id) return@launch
        when (phase()) {
            CallState.Phase.INCOMING -> end(c, "Declined", "declined", tell = true, declined = true)
            CallState.Phase.CALLING, CallState.Phase.RINGING -> end(c, "Call cancelled", "no answer", tell = true)
            CallState.Phase.ENDED, null -> Unit
            else -> end(c, "Call ended", null, tell = true)
        }
    }

    fun toggleMute() = scope.launch {
        val c = current ?: return@launch
        val muted = !(_state.value?.muted ?: return@launch)
        c.audioTrack?.setEnabled(!muted)
        update { it.copy(muted = muted) }
        tellStatus(c)
    }

    /** Turns this phone's camera on or off. The camera permission has to be granted already. */
    fun toggleCamera() = scope.launch {
        val s = _state.value ?: return@launch
        if (current == null || !s.live) return@launch
        // Without an earphone, looking at the screen means nobody holds the phone to their ear.
        if (!s.camera && !s.speaker && !headsetConnected()) update { it.copy(speaker = true) }
        setCamera(!s.camera)
        applyRoute()
    }

    fun flipCamera() = scope.launch {
        val c = current ?: return@launch
        c.camera?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(front: Boolean) {
                scope.launch { if (current === c) update { it.copy(frontCamera = front) } }
            }
            override fun onCameraSwitchError(error: String?) {
                Log.w(TAG, "Camera switch failed: $error")
            }
        })
    }

    fun toggleSpeaker() = scope.launch {
        if (current == null) return@launch
        update { it.copy(speaker = !it.speaker) }
        applyRoute()
    }

    /** Nook came to the screen or left it. The camera never runs while you can't see that it does. */
    fun setOnScreen(visible: Boolean) {
        onScreen = visible
        scope.launch { current?.let { syncCamera(it) } }
    }

    // ---------------------------------------------------------------- signals

    private suspend fun send(kind: String, id: String, more: JSONObject.() -> Unit = {}): Boolean =
        host.sendSignal(
            JSONObject().put("t", "cl").put("k", kind).put("c", id).put("ts", System.currentTimeMillis()).apply(more)
        )

    /** Handles one call signal from the other phone. It came through the encrypted session, so it's really theirs. */
    fun onSignal(json: JSONObject) = scope.launch {
        val id = json.optString("c")
        if (!ID.matches(id)) return@launch
        val c = current?.takeIf { it.id == id }
        val sdp = json.optString("sdp").takeIf { it.isNotEmpty() }?.let { DirectLink.unpack(it) }
        when (json.optString("k")) {
            "o" -> if (c == null && sdp != null) onOffer(id, json.optBoolean("v"), json.optLong("ts"), sdp)
            "r" -> if (c != null && c.outgoing && phase() == CallState.Phase.CALLING) {
                update { it.copy(phase = CallState.Phase.RINGING) }
                c.tone = try {
                    ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
                } catch (e: RuntimeException) {
                    null
                }
                c.timeout?.cancel()
                c.timeout = scope.launch {
                    delay(RING_MS)
                    if (current === c && phase() == CallState.Phase.RINGING) end(c, "No answer", "no answer", tell = true)
                }
            }
            "a" -> if (c != null && c.outgoing && sdp != null &&
                (phase() == CallState.Phase.CALLING || phase() == CallState.Phase.RINGING)
            ) {
                c.stopTone()
                c.timeout?.cancel()
                update { it.copy(phase = CallState.Phase.CONNECTING) }
                limitConnecting(c)
                if (!c.set(remote = true, SessionDescription(SessionDescription.Type.ANSWER, sdp)) && current === c) {
                    end(c, "Couldn't connect the call", null, tell = true)
                }
            }
            "b" -> if (c != null && c.outgoing) end(c, "${host.peerName()} is on another call", "busy")
            "h" -> if (c == null) {
                remember(id)
            } else if (phase() == CallState.Phase.INCOMING) {
                host.missed(c.video, System.currentTimeMillis())
                end(c, "Missed call", null)
            } else if (json.optBoolean("d")) {
                end(c, "Call declined", "declined")
            } else {
                end(c, "Call ended", null)
            }
            "u" -> if (c != null && !c.outgoing && sdp != null) onRestartOffer(c, sdp)
            "w" -> if (c != null && c.outgoing && c.restarting && sdp != null) {
                c.restarting = false
                c.set(remote = true, SessionDescription(SessionDescription.Type.ANSWER, sdp))
            }
        }
    }

    private suspend fun onOffer(id: String, video: Boolean, sentAt: Long, sdp: String) {
        if (id in finished) return
        // It waited on a relay while this phone was offline: they have long since given up.
        if (System.currentTimeMillis() - sentAt > OFFER_MAX_AGE_MS) {
            remember(id)
            host.missed(video, sentAt)
            return
        }
        val mine = current
        if (mine != null) {
            val waiting = phase() == CallState.Phase.CALLING || phase() == CallState.Phase.RINGING
            if (!mine.outgoing || !waiting) {
                remember(id)
                send("b", id)
                return
            }
            // Both called at the same moment. The larger id wins on both phones, and since both people
            // pressed call, the other one is answered straight away.
            if (mine.id > id) return
            val withCamera = _state.value?.camera == true
            release(mine)
            val c = begin(id, outgoing = false, video, CallState.Phase.CONNECTING)
            c.offer = sdp
            accept(c, withCamera)
            return
        }
        val c = begin(id, outgoing = false, video, CallState.Phase.INCOMING)
        c.offer = sdp
        c.timeout = scope.launch {
            // They normally hang up first; this is for when that gets lost.
            delay(RING_MS + 10_000L)
            if (current === c && phase() == CallState.Phase.INCOMING) {
                host.missed(video, sentAt)
                end(c, "Missed call", null)
            }
        }
        send("r", id)
    }

    // ---------------------------------------------------------------- setting up

    private fun begin(id: String, outgoing: Boolean, video: Boolean, phase: CallState.Phase): Call {
        val c = Call(id, outgoing, video)
        current = c
        minimized.value = false
        _state.value = CallState(id, outgoing, video, phase, speaker = video && !headsetConnected())
        return c
    }

    /** Creates the connection. False if the call ended meanwhile. */
    private suspend fun connect(c: Call): Boolean {
        val servers = turnServer()
        if (current !== c) return false
        val config = PeerConnection.RTCConfiguration(listOfNotNull(servers?.first)).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val deps = PeerConnectionDependencies.builder(observer(c))
        servers?.second?.let { leaf ->
            // WebRTC's own list of authorities lacks the one Tailscale uses (Let's Encrypt), so it
            // asks here. Only the exact certificate that Android itself just approved is accepted.
            deps.setSSLCertificateVerifier(SSLCertificateVerifier { MessageDigest.isEqual(it, leaf) })
        }
        val pc = factory.createPeerConnection(config, deps.createPeerConnectionDependencies())
            ?: throw IllegalStateException("no connection")
        c.pc = pc
        // Agreed beforehand on both sides, so it needs no announcement.
        c.control = pc.createDataChannel("ctl", DataChannel.Init().apply { negotiated = true; id = 0 })?.also { dc ->
            dc.registerObserver(controlObserver(c, dc))
        }
        val source = factory.createAudioSource(MediaConstraints())
        val track = factory.createAudioTrack("a0", source)
        track.setEnabled(_state.value?.muted != true)
        c.audioSource = source
        c.audioTrack = track
        if (c.outgoing) {
            val both = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
            pc.addTransceiver(track, both)
            // Always there, but empty until a camera is turned on: that needs no new negotiation then.
            c.videoTransceiver = pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, both)
            preferCodecs(c)
            publishVideo(c)
        }
        return true
    }

    /** The answering side uses the audio and video lanes that came with the offer. */
    private fun adoptTransceivers(c: Call) {
        for (t in c.pc?.transceivers.orEmpty()) {
            t.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
            when (t.mediaType) {
                MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO -> t.sender.setTrack(c.audioTrack, false)
                MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO -> c.videoTransceiver = t
                else -> Unit
            }
        }
        preferCodecs(c)
        publishVideo(c)
    }

    private fun publishVideo(c: Call) {
        remoteVideo.value = c.videoTransceiver?.receiver?.track() as? VideoTrack
        c.cameraTrack?.let { c.videoTransceiver?.sender?.setTrack(it, false) }
    }

    /** Leaves out codecs these calls never use, so that an offer fits in one encrypted message. */
    private fun preferCodecs(c: Call) {
        for (t in c.pc?.transceivers.orEmpty()) {
            val keep = if (t.mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO) setOf("opus") else setOf("vp8", "h264", "rtx")
            val codecs = factory.getRtpReceiverCapabilities(t.mediaType).codecs.filter { it.name.lowercase() in keep }
            if (codecs.isNotEmpty()) t.setCodecPreferences(codecs)
        }
    }

    /** Creates and applies this phone's description, and returns it with its addresses. */
    private suspend fun describe(c: Call, offer: Boolean, restart: Boolean = false): String? {
        val pc = c.pc ?: return null
        c.gathered = CompletableDeferred()
        val sdp = c.create(offer, restart) ?: return null
        if (current !== c || !c.set(remote = false, sdp)) return null
        withTimeoutOrNull(GATHER_MS) { c.gathered.await() }
        if (current !== c) return null
        return pc.localDescription?.description
    }

    /**
     * The laptop's call relay and the certificate it showed, or null if it can't be reached (then
     * only a direct route can work). The TLS handshake here is checked by Android, name included.
     */
    private suspend fun turnServer(): Pair<PeerConnection.IceServer, ByteArray>? {
        val laptop = host.laptop() ?: return null
        val name = try { URI(laptop.url).host } catch (e: Exception) { null } ?: return null
        val leaf = withContext(Dispatchers.IO) {
            try {
                Socket().use { plain ->
                    plain.connect(InetSocketAddress(name, RELAY_PORT), 4_000)
                    plain.soTimeout = 4_000
                    val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, name, RELAY_PORT, true) as SSLSocket
                    tls.use {
                        it.sslParameters = it.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                        it.startHandshake()
                        it.session.peerCertificates.first().encoded
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Call relay not reachable: ${e.javaClass.simpleName}")
                null
            }
        } ?: return null
        val server = PeerConnection.IceServer.builder("turns:$name:$RELAY_PORT?transport=tcp")
            .setUsername(RELAY_USER)
            .setPassword(relayPassword(laptop.token))
            .createIceServer()
        return server to leaf
    }

    /** Ends the call if the phones find no route to each other. */
    private fun limitConnecting(c: Call) {
        c.timeout?.cancel()
        c.timeout = scope.launch {
            delay(CONNECT_MS)
            if (current === c && phase() == CallState.Phase.CONNECTING) {
                end(c, "Couldn't connect. Check that the laptop's call relay is running.", "couldn't connect", tell = true)
            }
        }
    }

    // ---------------------------------------------------------------- while connected

    private fun observer(c: Call) = object : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            // With the laptop's address in hand the rest is hardly worth waiting for.
            if (" typ relay" in candidate.sdp) scope.launch {
                val g = c.gathered
                delay(400)
                g.complete(Unit)
            }
        }
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) scope.launch { c.gathered.complete(Unit) }
        }
        // The state of the whole connection: ACTIVE only once the encryption is agreed as well.
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) {
            scope.launch {
                if (current !== c) return@launch
                when (state) {
                    PeerConnection.PeerConnectionState.CONNECTED -> onConnected(c)
                    PeerConnection.PeerConnectionState.DISCONNECTED -> onInterrupted(c, 3_000L)
                    PeerConnection.PeerConnectionState.FAILED -> onInterrupted(c, 0L)
                    else -> Unit
                }
            }
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}
    }

    private fun onConnected(c: Call) {
        c.timeout?.cancel()
        c.reconnect?.cancel()
        c.reconnect = null
        update {
            it.copy(
                phase = CallState.Phase.ACTIVE,
                connectedAt = if (it.connectedAt == 0L) SystemClock.elapsedRealtime() else it.connectedAt,
            )
        }
        if (c.stats == null) c.stats = scope.launch {
            while (true) {
                checkRoute(c)
                delay(4_000)
            }
        }
    }

    /** The route broke, for example because a phone left the Wi-Fi: the caller's phone looks for a new one. */
    private fun onInterrupted(c: Call, grace: Long) {
        // Before the first connection, the time limit on connecting decides.
        if ((_state.value?.connectedAt ?: 0L) == 0L || c.reconnect != null) return
        update { it.copy(phase = CallState.Phase.RECONNECTING) }
        c.reconnect = scope.launch {
            val giveUpAt = SystemClock.elapsedRealtime() + RECONNECT_MS
            delay(grace)
            while (SystemClock.elapsedRealtime() < giveUpAt) {
                if (c.outgoing) {
                    // A new offer can only follow a settled one.
                    if (c.restarting) c.set(remote = false, SessionDescription(SessionDescription.Type.ROLLBACK, ""))
                    c.restarting = true
                    val sdp = describe(c, offer = true, restart = true)
                    if (sdp != null) send("u", c.id) { put("sdp", fit(sdp)) }
                }
                delay(9_000)
            }
            if (current === c) end(c, "Connection lost", null, tell = true)
        }
    }

    private suspend fun onRestartOffer(c: Call, sdp: String) {
        if (!c.set(remote = true, SessionDescription(SessionDescription.Type.OFFER, sdp))) return
        val answer = describe(c, offer = false) ?: return
        send("w", c.id) { put("sdp", fit(answer)) }
    }

    /** Sees whether the laptop carries the call, and keeps the video small enough for that if so. */
    private suspend fun checkRoute(c: Call) {
        val report = withTimeoutOrNull(3_000L) {
            suspendCancellableCoroutine<RTCStatsReport?> { cont ->
                val pc = c.pc
                if (pc == null) cont.resume(null) else pc.getStats { if (cont.isActive) cont.resume(it) }
            }
        } ?: return
        if (current !== c) return
        val all = report.statsMap
        val pair = all.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId")?.let { all[it] } ?: return
        val relayed = listOf("localCandidateId", "remoteCandidateId").any {
            all[pair.members[it]]?.members?.get("candidateType") == "relay"
        }
        update { it.copy(viaLaptop = relayed) }
        applyVideoLimit(c)
    }

    private fun applyVideoLimit(c: Call) {
        // Until the route is known, assume the slow one.
        val direct = _state.value?.viaLaptop == false
        val limit = if (direct) DIRECT_VIDEO_BPS else LAPTOP_VIDEO_BPS
        val sender = c.videoTransceiver?.sender ?: return
        val p = sender.parameters
        if (p.encodings.isNotEmpty() && p.encodings.any { it.maxBitrateBps != limit }) {
            p.encodings.forEach { it.maxBitrateBps = limit }
            sender.parameters = p
        }
        if (direct) c.cameraSource?.adaptOutputFormat(1280, 720, 30) else c.cameraSource?.adaptOutputFormat(640, 360, 24)
    }

    private fun controlObserver(c: Call, dc: DataChannel) = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previous: Long) {}
        override fun onStateChange() {
            scope.launch { if (current === c) tellStatus(c) }
        }
        override fun onMessage(buffer: DataChannel.Buffer) {
            val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
            val json = try { JSONObject(String(bytes)) } catch (e: Exception) { return }
            scope.launch {
                if (current !== c || c.control !== dc) return@launch
                update { it.copy(theirCamera = json.optBoolean("v"), theyMuted = json.optBoolean("m")) }
                syncProximity()
            }
        }
    }

    /** Tells the other phone whether my camera and microphone are on. */
    private fun tellStatus(c: Call) {
        val dc = c.control ?: return
        if (dc.state() != DataChannel.State.OPEN) return
        val s = _state.value ?: return
        val json = JSONObject().put("v", c.cameraTrack != null).put("m", s.muted)
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(json.toString().toByteArray()), false))
    }

    // ---------------------------------------------------------------- camera

    private fun setCamera(on: Boolean) {
        val c = current ?: return
        update { it.copy(camera = on) }
        syncCamera(c)
    }

    /** Runs the camera exactly when it's turned on, the call is live and Nook is on the screen. */
    private fun syncCamera(c: Call) {
        val s = _state.value ?: return
        val want = s.camera && s.live && onScreen
        if (want == (c.cameraTrack != null)) return
        if (want) startCamera(c) else stopCamera(c)
        syncProximity()
        tellStatus(c)
    }

    private fun startCamera(c: Call) {
        try {
            val cameras = Camera2Enumerator(app)
            val front = _state.value?.frontCamera != false
            val names = cameras.deviceNames
            val name = names.firstOrNull { cameras.isFrontFacing(it) == front } ?: names.firstOrNull()
                ?: throw IllegalStateException("no camera")
            val capturer = cameras.createCapturer(name, null)
            val helper = SurfaceTextureHelper.create("NookCallCamera", egl.eglBaseContext)
            val source = factory.createVideoSource(false)
            capturer.initialize(helper, app, source.capturerObserver)
            capturer.startCapture(1280, 720, 30)
            val track = factory.createVideoTrack("v0", source)
            c.camera = capturer
            c.cameraHelper = helper
            c.cameraSource = source
            c.cameraTrack = track
            update { it.copy(frontCamera = cameras.isFrontFacing(name)) }
            c.videoTransceiver?.sender?.setTrack(track, false)
            localVideo.value = track
            applyVideoLimit(c)
        } catch (e: Exception) {
            Log.w(TAG, "Camera failed: ${e.message}")
            stopCamera(c)
            update { it.copy(camera = false) }
        }
    }

    private fun stopCamera(c: Call) {
        localVideo.value = null
        try { c.videoTransceiver?.sender?.setTrack(null, false) } catch (_: IllegalStateException) {}
        try { c.camera?.stopCapture() } catch (_: InterruptedException) {}
        c.camera?.dispose()
        c.cameraTrack?.dispose()
        c.cameraSource?.dispose()
        c.cameraHelper?.dispose()
        c.camera = null
        c.cameraTrack = null
        c.cameraSource = null
        c.cameraHelper = null
    }

    // ---------------------------------------------------------------- sound

    private val audio = app.getSystemService(AudioManager::class.java)
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .build()
    private var audioOn = false

    /** Plugging in or connecting an earphone during a call moves the sound there. */
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            scope.launch {
                if (!audioOn) return@launch
                if (added.any { it.type in HEADSETS }) update { it.copy(speaker = false) }
                applyRoute()
            }
        }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            scope.launch { if (audioOn) applyRoute() }
        }
    }

    private val power = app.getSystemService(PowerManager::class.java)
    private val cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Nook:call").apply { setReferenceCounted(false) }
    /** Turns the screen off at your ear, so your cheek can't press anything. */
    private val nearLock =
        if (power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
            power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "Nook:near").apply { setReferenceCounted(false) }
        } else {
            null
        }

    @SuppressLint("WakelockTimeout") // released when the call ends
    private fun startAudio(c: Call) {
        if (current !== c || audioOn) return
        audioOn = true
        host.stopOtherAudio()
        audio.requestAudioFocus(focus)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))
        cpuLock.acquire()
        applyRoute()
    }

    private fun stopAudio() {
        if (!audioOn) return
        audioOn = false
        audio.unregisterAudioDeviceCallback(deviceCallback)
        if (Build.VERSION.SDK_INT >= 31) {
            audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = false
            @Suppress("DEPRECATION")
            audio.stopBluetoothSco()
        }
        audio.mode = AudioManager.MODE_NORMAL
        audio.abandonAudioFocusRequest(focus)
        if (cpuLock.isHeld) cpuLock.release()
        syncProximity()
    }

    private fun headsetConnected() =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADSETS }

    private fun applyRoute() {
        if (!audioOn) return
        val speaker = _state.value?.speaker == true
        if (Build.VERSION.SDK_INT >= 31) {
            val order = if (speaker) listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
                else HEADSETS + AudioDeviceInfo.TYPE_BUILTIN_EARPIECE + AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            val devices = audio.availableCommunicationDevices
            order.firstNotNullOfOrNull { type -> devices.firstOrNull { it.type == type } }?.let { audio.setCommunicationDevice(it) }
        } else {
            val bluetooth = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            @Suppress("DEPRECATION")
            if (bluetooth && !speaker) audio.startBluetoothSco() else audio.stopBluetoothSco()
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = speaker
        }
        syncProximity()
    }

    @SuppressLint("WakelockTimeout")
    private fun syncProximity() {
        val s = _state.value
        val near = nearLock ?: return
        val atEar = audioOn && s != null && s.live && !s.speaker && !s.camera && !s.theirCamera && !headsetConnected()
        if (atEar && !near.isHeld) near.acquire()
        // Waits until the phone leaves your ear before the screen comes back on.
        if (!atEar && near.isHeld) near.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
    }

    // ---------------------------------------------------------------- ending

    private fun remember(id: String) {
        finished.addLast(id)
        while (finished.size > 30) finished.removeFirst()
    }

    /**
     * Ends the call here, and on the other phone with [tell]. [text] is shown for a moment. A call that
     * connected leaves its length in the chat; otherwise [notice] does, if there is one.
     */
    private fun end(c: Call, text: String, notice: String?, tell: Boolean = false, declined: Boolean = false) {
        if (current !== c) return
        val connectedAt = _state.value?.connectedAt ?: 0L
        val told = tell && (!c.outgoing || c.offerSent)
        release(c)
        update { it.copy(phase = CallState.Phase.ENDED, ended = text, camera = false) }
        scope.launch {
            delay(1_800)
            if (current == null && _state.value?.id == c.id) _state.value = null
        }
        val seconds = (SystemClock.elapsedRealtime() - connectedAt) / 1000
        // In a job of its own: the one that got here may be a timer that release() just cancelled.
        scope.launch {
            if (told) send("h", c.id) { if (declined) put("d", true) }
            val what = if (c.video) "Video call" else "Voice call"
            when {
                connectedAt > 0L -> host.addNotice("$what · ${length(seconds)}")
                notice != null -> host.addNotice("$what · $notice")
            }
        }
    }

    /** Lets go of everything the call used: microphone, camera, keys and connection. */
    private fun release(c: Call) {
        if (current === c) current = null
        remember(c.id)
        answerRequested.value = null
        c.stopTone()
        c.timeout?.cancel()
        c.stats?.cancel()
        c.reconnect?.cancel()
        remoteVideo.value = null
        stopCamera(c)
        stopAudio()
        c.gathered.complete(Unit)
        try { c.control?.unregisterObserver(); c.control?.dispose() } catch (_: IllegalStateException) {}
        val pc = c.pc
        c.pc = null
        c.control = null
        c.videoTransceiver = null
        // Closing stops the microphone; the pieces can only go after it.
        pc?.close()
        pc?.dispose()
        c.audioTrack?.dispose()
        c.audioSource?.dispose()
        c.audioTrack = null
        c.audioSource = null
    }

    // ---------------------------------------------------------------- WebRTC helpers

    private fun Call.stopTone() {
        tone?.release()
        tone = null
    }

    private suspend fun Call.create(offer: Boolean, restart: Boolean): SessionDescription? = withTimeoutOrNull(10_000L) {
        suspendCancellableCoroutine { cont ->
            val obs = object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) { if (cont.isActive) cont.resume(sdp) }
                override fun onCreateFailure(error: String?) { if (cont.isActive) cont.resume(null) }
                override fun onSetSuccess() {}
                override fun onSetFailure(error: String?) {}
            }
            val options = MediaConstraints()
            if (restart) options.mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            val conn = pc
            when {
                conn == null -> cont.resume(null)
                offer -> conn.createOffer(obs, options)
                else -> conn.createAnswer(obs, options)
            }
        }
    }

    private suspend fun Call.set(remote: Boolean, sdp: SessionDescription): Boolean = withTimeoutOrNull(10_000L) {
        suspendCancellableCoroutine { cont ->
            val obs = object : SdpObserver {
                override fun onSetSuccess() { if (cont.isActive) cont.resume(true) }
                override fun onSetFailure(error: String?) {
                    Log.w(TAG, "Description refused: $error")
                    if (cont.isActive) cont.resume(false)
                }
                override fun onCreateSuccess(sdp: SessionDescription?) {}
                override fun onCreateFailure(error: String?) {}
            }
            val conn = pc
            when {
                conn == null -> cont.resume(false)
                remote -> conn.setRemoteDescription(obs, sdp)
                else -> conn.setLocalDescription(obs, sdp)
            }
        }
    } == true

    companion object {
        private const val TAG = "NookCall"

        /** Public port of the call relay on the laptop, at the same name as its ntfy server. */
        const val RELAY_PORT = 8443
        private const val RELAY_USER = "nook"

        private const val NO_REPLY_MS = 15_000L
        private const val RING_MS = 45_000L
        private const val CONNECT_MS = 25_000L
        private const val RECONNECT_MS = 35_000L
        private const val GATHER_MS = 5_000L
        /** Longer than a call rings, with room for phone clocks that are a little apart. */
        private const val OFFER_MAX_AGE_MS = 90_000L

        /** Leaves room in a message (Session.MAX_PLAINTEXT) for the rest of the signal. */
        private const val MAX_PACKED = 2_600

        private const val DIRECT_VIDEO_BPS = 1_700_000
        private const val LAPTOP_VIDEO_BPS = 500_000

        private val ID = Regex("[0-9a-f]{32}")

        private val HEADSETS = listOf(
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )

        /**
         * The call relay's password. Both phones and the laptop already share the ntfy token, so it's
         * derived from that and never has to be sent; it doesn't give the token away.
         */
        fun relayPassword(token: String): String =
            Primitives.hex(Primitives.hmac(token.trim().toByteArray(), "nook-call-relay-v1".toByteArray()))

        /**
         * Shrinks a description for one encrypted message. If a phone has so many addresses that it
         * still doesn't fit, the last of its own go; the laptop's address always stays.
         */
        fun fit(sdp: String): String {
            val lines = sdp.split("\r\n").toMutableList()
            var packed = DirectLink.pack(sdp)
            while (packed.length > MAX_PACKED) {
                val spare = lines.indexOfLast { it.startsWith("a=candidate:") && " typ host" in it }
                if (spare < 0) break
                lines.removeAt(spare)
                packed = DirectLink.pack(lines.joinToString("\r\n"))
            }
            return packed
        }

        /** 3:12, or 1:03:12. */
        fun length(seconds: Long): String {
            val s = seconds.coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }
    }
}
