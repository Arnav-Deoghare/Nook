package com.arnav.nook.chat

import android.Manifest
import android.annotation.SuppressLint
import android.net.Uri
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arnav.nook.ui.NookIcons
import androidx.compose.runtime.saveable.rememberSaveable
import com.arnav.nook.appContainer
import com.arnav.nook.data.VideoPrep
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Nook's own camera. A photo goes straight into memory: no other app sees it and it is never
 * written to a file or the gallery. Gallery button bottom-left, shutter in the middle, flip on the right.
 * Tap the shutter for a photo; hold it to record a video, which stops when you let go (or at the
 * video limit). The video goes to Nook's private scratch folder, never the gallery.
 */
@Composable
fun CameraScreen(
    onClose: () -> Unit,
    onCaptured: (Bitmap) -> Unit,
    onVideo: (Uri) -> Unit,
    onPickGallery: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    // Sound for videos. Without it, videos still record, just silent.
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }

    var front by remember { mutableStateOf(false) }
    // Flash: off, auto or on. Photos use it as a flash; videos keep the light on while recording ("on" only).
    var flashMode by rememberSaveable { mutableStateOf(ImageCapture.FLASH_MODE_OFF) }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
    var busy by remember { mutableStateOf(false) }
    val flash = remember { Animatable(0f) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val capture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(2048, 1536), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    )
                    .build()
            )
            .build()
    }
    val videoCapture = remember {
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        VideoCapture.Builder(recorder).setMirrorMode(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY).build()
    }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var recordStart by remember { mutableStateOf(0L) }
    var recordSeconds by remember { mutableStateOf(0) }
    // Set when the camera closes mid-recording, so that video is thrown away instead of opened.
    var discardRecording by remember { mutableStateOf(false) }
    var videoReady by remember { mutableStateOf(false) }
    var askedMic by remember { mutableStateOf(false) }

    if (granted) {
        DisposableEffect(lifecycleOwner, front) {
            val future = ProcessCameraProvider.getInstance(context)
            var provider: ProcessCameraProvider? = null
            future.addListener({
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                try {
                    p.unbindAll()
                    videoReady = try {
                        camera = p.bindToLifecycle(lifecycleOwner, selector, preview, capture, videoCapture)
                        true
                    } catch (e: Exception) {
                        // A few older phones can't do photo and video at once: photos only, then.
                        p.unbindAll()
                        camera = p.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                        false
                    }
                } catch (e: Exception) {
                    Toast.makeText(context, "That camera isn't available", Toast.LENGTH_SHORT).show()
                }
            }, ContextCompat.getMainExecutor(context))
            onDispose { provider?.unbindAll() }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            discardRecording = true
            recording?.stop()
        }
    }

    LaunchedEffect(flashMode) { capture.flashMode = flashMode }
    // For video the flash is a steady light, on only while recording.
    LaunchedEffect(recording != null, camera) {
        if (hasFlash) camera?.cameraControl?.enableTorch(recording != null && flashMode == ImageCapture.FLASH_MODE_ON)
    }

    // The timer while recording, and the automatic stop at the video limit.
    LaunchedEffect(recording) {
        while (recording != null) {
            recordSeconds = ((System.currentTimeMillis() - recordStart) / 1000).toInt()
            if (System.currentTimeMillis() - recordStart >= VideoPrep.MAX_MS) {
                recording?.stop()
                break
            }
            delay(200L)
        }
    }

    BackHandler(onBack = onClose)

    fun shoot() {
        if (busy) return
        busy = true
        scope.launch {
            flash.snapTo(0.8f)
            flash.animateTo(0f, tween(250))
        }
        capture.takePicture(
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bitmap = try {
                        upright(image.toBitmap(), image.imageInfo.rotationDegrees, mirror = front)
                    } catch (e: Exception) {
                        null
                    } finally {
                        image.close()
                    }
                    busy = false
                    if (bitmap != null) onCaptured(bitmap)
                    else Toast.makeText(context, "Couldn't take the photo", Toast.LENGTH_SHORT).show()
                }

                override fun onError(exception: ImageCaptureException) {
                    busy = false
                    Toast.makeText(context, "Couldn't take the photo", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    @SuppressLint("MissingPermission") // audio only when RECORD_AUDIO is granted, checked just below
    fun startRecording() {
        if (busy || recording != null) return
        if (!videoReady) {
            Toast.makeText(context, "This phone can't record video here", Toast.LENGTH_SHORT).show()
            return
        }
        if (!micGranted && !askedMic) {
            // First time only: ask for the microphone, then hold again. Say no and videos are silent.
            askedMic = true
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        val file = container.photos.workFile("camera-${System.currentTimeMillis()}.mp4")
        var pending = videoCapture.output.prepareRecording(context, FileOutputOptions.Builder(file).build())
        if (micGranted) pending = pending.withAudioEnabled()
        recordStart = System.currentTimeMillis()
        recordSeconds = 0
        recording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            if (event is VideoRecordEvent.Finalize) {
                recording = null
                val ok = !event.hasError() ||
                    (event.error != VideoRecordEvent.Finalize.ERROR_NO_VALID_DATA && file.length() > 0)
                when {
                    discardRecording -> file.delete()
                    ok -> onVideo(Uri.fromFile(file))
                    else -> {
                        file.delete()
                        Toast.makeText(context, "Hold the button to record a video", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .blockTouchesBelow()
    ) {
        if (granted) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        } else {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Nook needs camera access to take photos.", color = Color.White, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                OutlinedButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }

        // Shutter flash.
        Box(
            Modifier
                .fillMaxSize()
                .alpha(flash.value)
                .background(Color.White)
        )

        IconButton(
            onClick = onClose,
            modifier = Modifier
                .statusBarsPadding()
                .padding(8.dp)
                .align(Alignment.TopStart),
        ) { Icon(Icons.Filled.Close, contentDescription = "Close camera", tint = Color.White) }

        if (granted && hasFlash) {
            IconButton(
                onClick = {
                    flashMode = when (flashMode) {
                        ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                        else -> ImageCapture.FLASH_MODE_OFF
                    }
                },
                enabled = recording == null,
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(8.dp)
                    .align(Alignment.TopEnd)
                    .background(Color.White.copy(alpha = 0.15f), CircleShape),
            ) {
                when (flashMode) {
                    ImageCapture.FLASH_MODE_AUTO -> Icon(NookIcons.FlashAuto, contentDescription = "Flash: auto", tint = Color.White)
                    ImageCapture.FLASH_MODE_ON -> Icon(NookIcons.FlashOn, contentDescription = "Flash: on", tint = Color(0xFFFFD60A))
                    else -> Icon(NookIcons.FlashOff, contentDescription = "Flash: off", tint = Color.White)
                }
            }
        }

        if (granted) {
            val isRecording = recording != null
            Text(
                if (isRecording) "%d:%02d".format(recordSeconds / 60, recordSeconds % 60) else "Tap for photo, hold for video",
                color = if (isRecording) Color(0xFFFF3B30) else Color.White.copy(alpha = 0.8f),
                fontSize = if (isRecording) 16.sp else 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 132.dp),
            )
        }

        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Gallery, bottom-left.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Box(
                    Modifier
                        .size(52.dp)
                        .background(Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(14.dp))
                        .clickable(onClick = onPickGallery),
                    contentAlignment = Alignment.Center,
                ) { Icon(NookIcons.Gallery, contentDescription = "Pick from gallery", tint = Color.White) }
            }
            // Shutter: tap for a photo, hold for a video (turns red and shows the time while recording).
            val isRecording = recording != null
            Box(
                Modifier
                    .size(92.dp)
                    .pointerInput(granted) {
                        if (!granted) return@pointerInput
                        awaitEachGesture {
                            awaitFirstDown()
                            var lifted = false
                            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                waitForUpOrCancellation().also { lifted = true }
                            }
                            if (lifted) {
                                if (up != null) shoot()
                            } else {
                                startRecording()
                                waitForUpOrCancellation()
                                recording?.stop()
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (isRecording) 92.dp else 78.dp)
                        .border(4.dp, if (isRecording) Color(0xFFFF3B30) else Color.White, CircleShape)
                        .padding(if (isRecording) 22.dp else 7.dp)
                        .background(
                            when {
                                isRecording -> Color(0xFFFF3B30)
                                busy -> Color.White.copy(alpha = 0.5f)
                                else -> Color.White
                            },
                            if (isRecording) RoundedCornerShape(10.dp) else CircleShape,
                        ),
                )
            }
            // Flip camera.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                IconButton(
                    onClick = { front = !front },
                    enabled = granted && recording == null,
                    modifier = Modifier
                        .size(52.dp)
                        .background(Color.White.copy(alpha = 0.15f), CircleShape),
                ) { Icon(Icons.Filled.Refresh, contentDescription = "Switch camera", tint = Color.White) }
            }
        }
    }
}

/** Turns the sensor image the right way up, and un-mirrors the front camera. */
private fun upright(bitmap: Bitmap, rotation: Int, mirror: Boolean): Bitmap {
    if (rotation == 0 && !mirror) return bitmap
    val m = Matrix()
    m.postRotate(rotation.toFloat())
    if (mirror) m.postScale(-1f, 1f)
    val out = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    if (out !== bitmap) bitmap.recycle()
    return out
}
