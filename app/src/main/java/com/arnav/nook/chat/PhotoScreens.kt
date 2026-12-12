package com.arnav.nook.chat

import android.graphics.Bitmap
import android.graphics.drawable.Animatable as PlatformAnimatable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.arnav.nook.appContainer
import com.arnav.nook.data.PhotoStore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.VideoPrep
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import kotlinx.coroutines.launch

/** Where the photo being sent came from. */
sealed class PhotoSource {
    class Gallery(val uri: Uri) : PhotoSource()
    class Camera(val bitmap: Bitmap) : PhotoSource()
    class Video(val uri: Uri) : PhotoSource()
}

/** Preview of a picked or captured photo, with a caption box and the view-once "1" toggle. */
@Composable
fun PhotoComposeScreen(
    source: PhotoSource,
    onCancel: () -> Unit,
    onSend: (ChatRepository.MediaOut, String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    var prepared by remember { mutableStateOf<ChatRepository.MediaOut?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var caption by remember { mutableStateOf("") }
    var viewOnce by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    val isVideo = source is PhotoSource.Video

    LaunchedEffect(source) {
        try {
            when (source) {
                is PhotoSource.Video -> {
                    if (container.videoPrep.durationOf(source.uri) > VideoPrep.MAX_MS) {
                        note = "Videos are limited to 1 minute, so only the first minute will be sent."
                    }
                    val v = container.videoPrep.prepare(source.uri) { progress = it }
                    preview = v.poster
                    prepared = ChatRepository.MediaOut(
                        MessageEntity.KIND_VIDEO, v.bytes, v.width, v.height, v.durationMs,
                        mime = "video/mp4", thumb = v.thumb,
                    )
                }
                else -> {
                    val p = when (source) {
                        is PhotoSource.Gallery -> container.photos.prepare(source.uri)
                        is PhotoSource.Camera -> container.photos.prepare(source.bitmap)
                        else -> error("unreachable")
                    }
                    preview = BitmapFactory.decodeByteArray(p.jpeg, 0, p.jpeg.size)
                    prepared = ChatRepository.MediaOut(
                        MessageEntity.KIND_PHOTO, p.jpeg, p.width, p.height, thumb = p.thumb, mime = "image/jpeg",
                    )
                }
            }
        } catch (e: VideoPrep.TooLargeException) {
            failed = "This video is too large to send, even compressed."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = if (isVideo) "Couldn't process that video." else "Couldn't open that photo."
        }
    }
    BackHandler(onBack = onCancel)
    val tooLong = !container.chat.captionFits(caption)
    val canSend = prepared != null && !tooLong
    val send = { prepared?.let { if (!tooLong) onSend(it, caption, viewOnce) } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val bmp = preview
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Photo to send",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            failed != null -> Text(
                failed.orEmpty(),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )
            isVideo -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(progress = { progress / 100f }, color = Color.White)
                Spacer(Modifier.height(12.dp))
                Text("Preparing video… $progress%", color = Color.White)
            }
            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        if (isVideo && bmp != null) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(36.dp)) }
        }

        IconButton(
            onClick = onCancel,
            modifier = Modifier
                .statusBarsPadding()
                .padding(8.dp)
                .align(Alignment.TopStart),
        ) { Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White) }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .navigationBarsPadding()
                .imePadding()
                .padding(8.dp)
        ) {
            note?.let {
                Text(
                    it,
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                )
            }
            AnimatedVisibility(
                visible = viewOnce,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Text(
                    "View once: they can open it one time. No saving, no screenshots in Nook.",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                )
            }
            if (tooLong) {
                Text(
                    "Caption too long",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp, bottom = 4.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = caption,
                    onValueChange = { new ->
                        // The keyboard's Enter key sends instead of starting a new line.
                        if (isEnter(caption, new)) send() else caption = new
                    },
                    placeholder = { Text("Add a caption") },
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                ViewOnceToggle(on = viewOnce, onToggle = { viewOnce = !viewOnce })
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { send() },
                    enabled = canSend,
                    modifier = Modifier.size(52.dp),
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send photo") }
            }
        }
    }
}

/** A "1" in a circle. Tapping it pops, spins and fills in when view-once is on. */
@Composable
fun ViewOnceToggle(on: Boolean, onToggle: () -> Unit) {
    val scale = remember { Animatable(1f) }
    val spin = remember { Animatable(0f) }
    var firstRun by remember { mutableStateOf(true) }
    LaunchedEffect(on) {
        if (firstRun) {
            firstRun = false
            return@LaunchedEffect
        }
        launch {
            scale.animateTo(1.35f, tween(110))
            scale.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMediumLow))
        }
        if (on) {
            spin.snapTo(-180f)
            spin.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow))
        }
    }
    val fill by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, label = "fill")
    val ring by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.White, label = "ring")
    val digit by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else Color.White, label = "digit")

    Box(
        Modifier
            .size(40.dp)
            .graphicsLayer(scaleX = scale.value, scaleY = scale.value, rotationZ = spin.value)
            .clip(CircleShape)
            .background(fill)
            .border(2.dp, ring, CircleShape)
            .clickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Text("1", color = digit, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    }
}

/** True when the only change is one new line break, i.e. the user pressed Enter. */
fun isEnter(old: String, new: String): Boolean =
    new.length == old.length + 1 && new.count { it == '\n' } == old.count { it == '\n' } + 1

/**
 * Full-screen photo with pinch-to-zoom. A view-once photo is destroyed when this closes, and
 * screenshots are blocked while it's open.
 */
@Composable
fun PhotoViewer(m: MessageEntity, peerName: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    val isVideo = m.kind == MessageEntity.KIND_VIDEO
    val bitmap by produceState<Bitmap?>(null, m.id) { if (!isVideo) value = container.photos.bitmap(m, full = true) }
    val videoBytes by produceState<ByteArray?>(null, m.id) { if (isVideo) value = container.photos.plainBytes(m) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    if (m.viewOnce && !m.outgoing) {
        DisposableEffect(m.id) {
            container.forceSecure.value = true
            onDispose {
                container.forceSecure.value = false
                container.appScope.launch {
                    container.chat.finishViewOnce(m.id)
                    container.kickOutbox()
                }
            }
        }
    }
    BackHandler(onBack = onClose)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val bmp = bitmap
        val vid = videoBytes
        if (isVideo && vid != null) {
            VideoPlayer(m.id, vid, Modifier.fillMaxSize())
        } else if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(m.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 6f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan
                        }
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            )
        } else {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.4f))
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close", tint = Color.White) }
            Column(Modifier.weight(1f)) {
                Text(if (m.outgoing) "You" else peerName, color = Color.White, style = MaterialTheme.typography.titleMedium)
                if (m.viewOnce) {
                    Text("View once: gone when you close it", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!m.viewOnce) {
                TextButton(onClick = {
                    scope.launch {
                        val ok = container.photos.saveToPhone(m)
                        Toast.makeText(
                            context,
                            if (ok) savedMessage(m) else "Couldn't save",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) { Text("Save", color = Color.White) }
            }
        }

        if (m.body.isNotBlank()) {
            Text(
                m.body,
                color = Color.White,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.5f))
                    .navigationBarsPadding()
                    .padding(16.dp),
            )
        }
    }
}

/** A sticker, GIF or image that came from the keyboard (kept in its own format, maybe animated). */
val MessageEntity.isKeyboardImage: Boolean
    get() = kind == MessageEntity.KIND_PHOTO && !viewOnce && mediaMime in PhotoStore.KEEP_AS_IS

/** The picture part of a photo bubble. */
@Composable
fun PhotoContent(m: MessageEntity, fg: Color, onOpen: () -> Unit, onRetry: () -> Unit) {
    if (m.viewOnce) {
        ViewOnceRow(m, fg, onOpen, onRetry)
        return
    }
    if (m.isKeyboardImage) {
        StickerContent(m, fg, onRetry)
        return
    }
    val container = LocalContext.current.appContainer
    val bitmap by produceState<Bitmap?>(null, m.id, m.mediaState, m.mediaFile) {
        value = if (m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null) {
            container.photos.bitmap(m, full = false)
        } else {
            null
        }
    }
    val thumb = remember(m.id, m.thumb) { container.photos.thumbBitmap(m.thumb) }
    val ratio = if (m.mediaWidth > 0 && m.mediaHeight > 0) {
        (m.mediaWidth.toFloat() / m.mediaHeight).coerceIn(0.6f, 1.8f)
    } else {
        1f
    }

    Box(
        Modifier
            .widthIn(max = 260.dp)
            .width(260.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(18.dp))
            .background(fg.copy(alpha = 0.1f))
            .clickable {
                when (m.mediaState) {
                    MessageEntity.MEDIA_READY -> if (bitmap != null) onOpen()
                    MessageEntity.MEDIA_FAILED -> onRetry()
                    else -> Unit
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val shown = bitmap ?: thumb
        if (shown != null) {
            Image(
                bitmap = shown.asImageBitmap(),
                contentDescription = "Photo",
                contentScale = ContentScale.Crop,
                filterQuality = if (bitmap != null) FilterQuality.Medium else FilterQuality.Low,
                modifier = Modifier.fillMaxSize(),
            )
        }
        when (m.mediaState) {
            MessageEntity.MEDIA_UPLOADING, MessageEntity.MEDIA_DOWNLOADING ->
                Box(
                    Modifier
                        .size(44.dp)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(50)),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.dp) }
            MessageEntity.MEDIA_FAILED -> Overlay("Not sent. Tap to retry")
            MessageEntity.MEDIA_GONE -> Overlay("Photo expired on the relay")
        }
    }
    if (m.mediaState == MessageEntity.MEDIA_UPLOADING && m.mediaError != null) {
        Text(
            m.mediaError,
            style = MaterialTheme.typography.labelSmall,
            color = fg.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/**
 * A keyboard sticker or GIF, drawn without a frame so transparent stickers float on the chat.
 * GIFs and animated WebP play on a loop while they're on screen.
 */
@Composable
private fun StickerContent(m: MessageEntity, fg: Color, onRetry: () -> Unit) {
    val container = LocalContext.current.appContainer
    val drawable by produceState<Drawable?>(null, m.id, m.mediaState, m.mediaFile) {
        value = if (m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null) container.photos.drawable(m) else null
    }
    val ratio = if (m.mediaWidth > 0 && m.mediaHeight > 0) {
        (m.mediaWidth.toFloat() / m.mediaHeight).coerceIn(0.5f, 2f)
    } else {
        1f
    }
    // Each new animation frame bumps this, which redraws only the canvas below.
    var frame by remember { mutableIntStateOf(0) }
    val d = drawable
    if (d != null) {
        DisposableEffect(d) {
            val handler = Handler(Looper.getMainLooper())
            d.callback = object : Drawable.Callback {
                override fun invalidateDrawable(who: Drawable) { frame++ }
                override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                    handler.postAtTime(what, who, `when`.coerceAtLeast(SystemClock.uptimeMillis()))
                }
                override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                    handler.removeCallbacks(what, who)
                }
            }
            (d as? PlatformAnimatable)?.start()
            onDispose {
                (d as? PlatformAnimatable)?.stop()
                d.callback = null
                handler.removeCallbacksAndMessages(null)
            }
        }
    }
    Box(
        Modifier
            .width(170.dp)
            .aspectRatio(ratio)
            .semantics { contentDescription = if (m.mediaMime == "image/gif") "GIF" else "Sticker" }
            .clickable(enabled = m.mediaState == MessageEntity.MEDIA_FAILED) { onRetry() },
        contentAlignment = Alignment.Center,
    ) {
        if (d != null) {
            Canvas(Modifier.fillMaxSize()) {
                if (frame < 0) return@Canvas // reading it ties the redraw to the next frame
                d.setBounds(0, 0, size.width.toInt(), size.height.toInt())
                drawIntoCanvas { d.draw(it.nativeCanvas) }
            }
        } else {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)).background(fg.copy(alpha = 0.08f)))
        }
        when (m.mediaState) {
            MessageEntity.MEDIA_UPLOADING, MessageEntity.MEDIA_DOWNLOADING ->
                CircularProgressIndicator(Modifier.size(26.dp), color = fg, strokeWidth = 2.dp)
            MessageEntity.MEDIA_FAILED -> Overlay("Not sent. Tap to retry")
            MessageEntity.MEDIA_GONE -> Overlay("Expired on the relay")
        }
    }
}

@Composable
private fun Overlay(text: String) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
fun ViewOnceRow(m: MessageEntity, fg: Color, onOpen: () -> Unit, onRetry: () -> Unit) {
    val what = if (m.kind == MessageEntity.KIND_VIDEO) "video" else "photo"
    val (label, action) = when {
        m.outgoing && m.mediaState == MessageEntity.MEDIA_UPLOADING -> "Sending view-once $what…" to null
        m.outgoing && m.mediaState == MessageEntity.MEDIA_FAILED -> "Not sent. Tap to retry" to onRetry
        m.outgoing && m.opened -> "View-once $what · Opened" to null
        m.outgoing -> "View-once $what" to null
        m.opened -> "View-once $what · Opened" to null
        m.mediaState == MessageEntity.MEDIA_DOWNLOADING -> "View-once $what · Downloading…" to null
        m.mediaState == MessageEntity.MEDIA_READY -> "Tap to view once" to onOpen
        else -> "View-once $what · Expired" to null
    }
    val live = action === onOpen && !m.outgoing
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(fg.copy(alpha = 0.08f))
            .clickable(enabled = action != null) { action?.invoke() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .border(2.dp, if (live) MaterialTheme.colorScheme.primary else fg.copy(alpha = 0.5f), CircleShape)
                .background(if (live) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "1",
                color = if (live) MaterialTheme.colorScheme.onPrimary else fg.copy(alpha = 0.7f),
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(label, color = fg, style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(2.dp))
}

/** Plays a decrypted video from memory with the standard controls. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(id: String, bytes: ByteArray, modifier: Modifier) {
    val context = LocalContext.current
    val player = remember(id) {
        ExoPlayer.Builder(context).build().apply {
            val factory = DataSource.Factory { ByteArrayDataSource(bytes) }
            setMediaSource(
                ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(Uri.parse("nook://video/$id")))
            )
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(id) { onDispose { player.release() } }
    AndroidView(
        factory = { ctx -> PlayerView(ctx).apply { this.player = player } },
        modifier = modifier,
    )
}

fun savedMessage(m: MessageEntity): String = when (m.kind) {
    MessageEntity.KIND_PHOTO -> "Saved to Pictures/Nook (not encrypted there)"
    MessageEntity.KIND_VIDEO -> "Saved to Movies/Nook (not encrypted there)"
    else -> "Saved to Download/Nook (not encrypted there)"
}
