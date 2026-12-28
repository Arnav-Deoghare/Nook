package com.arnav.nook.chat

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.arnav.nook.appContainer
import com.arnav.nook.transport.CallManager
import com.arnav.nook.transport.CallState
import com.arnav.nook.ui.NookIcons
import kotlinx.coroutines.delay
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoTrack

private val Backdrop = Color(0xFF14151A)
private val Green = Color(0xFF2E9E5B)
private val Red = Color(0xFFD93A3A)

private fun Context.has(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Gives a function that starts a call, asking for the microphone (and camera) first if needed. */
@Composable
fun rememberCallStarter(): (video: Boolean) -> Unit {
    val context = LocalContext.current
    val calls = context.appContainer.calls
    var wantVideo by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        when {
            !context.has(Manifest.permission.RECORD_AUDIO) ->
                Toast.makeText(context, "Calls need the microphone. You can allow it in the phone's settings.", Toast.LENGTH_LONG).show()
            else -> calls.call(wantVideo && context.has(Manifest.permission.CAMERA))
        }
    }
    return { video ->
        wantVideo = video
        val needed = listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { video })
            .filterNot { context.has(it) }
        if (needed.isEmpty()) calls.call(video) else ask.launch(needed.toTypedArray())
    }
}

/** The call, over everything else. It can show above the lock screen, so it holds nothing from the chat. */
@Composable
fun CallScreen(call: CallState, peerName: String) {
    val context = LocalContext.current
    val calls = context.appContainer.calls
    val remote by calls.remoteVideo.collectAsState()
    val local by calls.localVideo.collectAsState()
    val answerRequested by calls.answerRequested.collectAsState()

    var answerWithCamera by remember { mutableStateOf(false) }
    val askToAnswer = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (context.has(Manifest.permission.RECORD_AUDIO)) {
            calls.answer(answerWithCamera && context.has(Manifest.permission.CAMERA))
        } else {
            Toast.makeText(context, "Nook needs the microphone to answer", Toast.LENGTH_LONG).show()
        }
    }
    fun answer(withCamera: Boolean) {
        answerWithCamera = withCamera
        val needed = listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { withCamera })
            .filterNot { context.has(it) }
        if (needed.isEmpty()) calls.answer(withCamera) else askToAnswer.launch(needed.toTypedArray())
    }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) calls.toggleCamera()
        else Toast.makeText(context, "Nook isn't allowed to use the camera", Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(answerRequested, call.id) {
        if (answerRequested == call.id) {
            calls.answerRequested.value = null
            // On a video call the notification's button says "Video".
            answer(call.video)
        }
    }

    fun minimize() {
        // Behind this is the chat, which must not show on a locked phone.
        val locked = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (call.live && !locked) calls.minimized.value = true
    }
    BackHandler { minimize() }

    val theirVideo = remote.takeIf { call.theirCamera && call.phase != CallState.Phase.ENDED }
    var controls by remember { mutableStateOf(true) }
    val showControls = controls || theirVideo == null

    Box(
        Modifier
            .fillMaxSize()
            .background(Backdrop)
            .clickable(remember { MutableInteractionSource() }, indication = null) { controls = !controls },
    ) {
        if (theirVideo != null) {
            VideoView(theirVideo, calls.egl, mirror = false, onTop = false, Modifier.fillMaxSize())
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 32.dp).padding(bottom = 80.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PeerAvatar(peerName, 128.dp, clickable = false)
                Spacer(Modifier.height(24.dp))
                Text(peerName, style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(statusText(call), style = MaterialTheme.typography.titleMedium, color = Color.White.copy(alpha = 0.75f), textAlign = TextAlign.Center)
                if (call.theyMuted && call.phase == CallState.Phase.ACTIVE) {
                    Spacer(Modifier.height(8.dp))
                    Text("$peerName is muted", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.6f))
                }
            }
        }

        local?.let {
            VideoView(
                it, calls.egl, mirror = call.frontCamera, onTop = true,
                Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 64.dp, end = 16.dp).size(108.dp, 160.dp),
            )
        }

        if (showControls) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (call.live) {
                    IconButton(onClick = ::minimize) {
                        Icon(Icons.Filled.KeyboardArrowDown, "Back to the chat", tint = Color.White)
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    if (theirVideo != null) Text(statusText(call), color = Color.White, style = MaterialTheme.typography.titleSmall)
                    Text(
                        "End-to-end encrypted" + when (call.viaLaptop) {
                            true -> " · through the laptop"
                            false -> " · direct"
                            null -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
            }
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = if (theirVideo != null) 0.35f else 0f))
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 28.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                when (call.phase) {
                    CallState.Phase.ENDED -> Unit
                    CallState.Phase.INCOMING -> {
                        CallButton(NookIcons.CallEnd, "Decline", fill = Red) { calls.hangUp(call.id) }
                        if (call.video) CallButton(NookIcons.Videocam, "With camera", fill = Green) { answer(true) }
                        CallButton(Icons.Filled.Call, if (call.video) "Voice only" else "Answer", fill = Green) { answer(false) }
                    }
                    else -> {
                        CallButton(if (call.muted) NookIcons.MicOff else NookIcons.Mic, if (call.muted) "Unmute" else "Mute", on = call.muted) {
                            calls.toggleMute()
                        }
                        CallButton(
                            if (call.camera) NookIcons.Videocam else NookIcons.VideocamOff,
                            if (call.camera) "Camera off" else "Camera on",
                            on = call.camera,
                        ) {
                            if (call.camera || context.has(Manifest.permission.CAMERA)) calls.toggleCamera()
                            else askCamera.launch(Manifest.permission.CAMERA)
                        }
                        if (call.camera) CallButton(NookIcons.SwitchCamera, "Flip") { calls.flipCamera() }
                        CallButton(NookIcons.VolumeUp, "Speaker", on = call.speaker) { calls.toggleSpeaker() }
                        CallButton(NookIcons.CallEnd, "End", fill = Red) { calls.hangUp(call.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallButton(icon: ImageVector, label: String, on: Boolean = false, fill: Color? = null, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(fill ?: if (on) Color.White else Color.White.copy(alpha = 0.16f))
                .clickable(onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (on && fill == null) Backdrop else Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f), maxLines = 1)
    }
}

@Composable
private fun statusText(call: CallState): String = when (call.phase) {
    CallState.Phase.CALLING -> "Calling…"
    CallState.Phase.RINGING -> "Ringing…"
    CallState.Phase.INCOMING -> if (call.video) "Video call" else "Voice call"
    CallState.Phase.CONNECTING -> "Connecting…"
    CallState.Phase.RECONNECTING -> "Reconnecting…"
    CallState.Phase.ENDED -> call.ended
    CallState.Phase.ACTIVE -> callLength(call)
}

@Composable
private fun callLength(call: CallState): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(call.connectedAt) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    return CallManager.length((now - call.connectedAt) / 1000)
}

/** Thin green bar at the top of the chat while a call goes on behind it. */
@Composable
fun OngoingCallStrip(call: CallState, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Green).clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            "On a call · ${statusText(call)} · tap to return",
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}

@Composable
private fun VideoView(track: VideoTrack, egl: EglBase, mirror: Boolean, onTop: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    key(track) {
        val view = remember {
            SurfaceViewRenderer(context).apply {
                init(egl.eglBaseContext, null)
                setZOrderMediaOverlay(onTop)
                setEnableHardwareScaler(true)
                // Their picture keeps its shape, mine only has to fill its corner.
                setScalingType(if (onTop) RendererCommon.ScalingType.SCALE_ASPECT_FILL else RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            }
        }
        DisposableEffect(view) {
            // The track goes when its call or camera does, which can be just before this screen notices.
            try { track.addSink(view) } catch (_: IllegalStateException) {}
            onDispose {
                try { track.removeSink(view) } catch (_: IllegalStateException) {}
                view.release()
            }
        }
        AndroidView(factory = { view }, modifier = modifier, update = { it.setMirror(mirror) })
    }
}
