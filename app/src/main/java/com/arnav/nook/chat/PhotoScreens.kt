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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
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
import com.arnav.nook.ui.NookIcons
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the photo being sent came from. */
sealed class PhotoSource {
    class Gallery(val uri: Uri) : PhotoSource()
    class Camera(val bitmap: Bitmap) : PhotoSource()
    /** [captured]: just recorded with Nook's camera, so there's no copy of it in the gallery yet. */
    class Video(val uri: Uri, val captured: Boolean = false) : PhotoSource()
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
    // Videos can go without their sound. Changing it prepares the video again.
    var muted by remember { mutableStateOf(false) }
    // The photo after cropping or drawing; null while it's untouched.
    var edited by remember { mutableStateOf<Bitmap?>(null) }
    var editor by remember { mutableStateOf<String?>(null) } // "crop" or "draw"
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Only what Nook's own camera took can be saved here; anything picked is already on the phone.
    val captured = source is PhotoSource.Camera || (source is PhotoSource.Video && source.captured)
    var saving by remember { mutableStateOf(false) }
    // Cropping or drawing makes a new picture, which can be saved again.
    var saved by remember(source, edited) { mutableStateOf(false) }
    val save = {
        if (!saving && !saved) {
            saving = true
            val changed = edited
            // Not tied to this screen, so sending straight after tapping save can't cut it short.
            container.appScope.launch {
                val ok = when {
                    changed != null -> container.photos.saveCaptured(changed)
                    source is PhotoSource.Camera -> container.photos.saveCaptured(source.bitmap)
                    source is PhotoSource.Video -> container.photos.saveCaptured(source.uri)
                    else -> false
                }
                withContext(Dispatchers.Main) {
                    saving = false
                    if (ok && edited === changed) saved = true
                    Toast.makeText(
                        context,
                        if (ok) savedMessage(if (isVideo) MessageEntity.KIND_VIDEO else MessageEntity.KIND_PHOTO) else "Couldn't save",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    LaunchedEffect(source, muted) {
        failed = null
        try {
            when (source) {
                is PhotoSource.Video -> {
                    if (container.videoPrep.durationOf(source.uri) > VideoPrep.MAX_MS) {
                        note = "Videos are limited to 1 minute, so only the first minute will be sent."
                    }
                    prepared = null
                    progress = 0
                    val v = container.videoPrep.prepare(source.uri, muted) { progress = it }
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
            failed = "This video is too long for the ${ChatRepository.maxMediaLabel()} limit right now. " +
                "About 30 seconds fits. Longer ones can go when Nook is open on both phones and they connect directly."
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = if (isVideo) "Couldn't process that video." else "Couldn't open that photo."
        }
    }
    BackHandler(onBack = onCancel)
    val tooLong = !container.chat.captionFits(caption)
    val canSend = prepared != null && !tooLong && !sending
    val send = {
        val ready = prepared
        val changed = edited
        if (ready != null && !tooLong && !sending) {
            if (changed == null) {
                onSend(ready, caption, viewOnce)
            } else {
                sending = true
                scope.launch {
                    try {
                        val p = container.photos.prepare(changed)
                        onSend(
                            ChatRepository.MediaOut(MessageEntity.KIND_PHOTO, p.jpeg, p.width, p.height, thumb = p.thumb, mime = "image/jpeg"),
                            caption, viewOnce,
                        )
                    } catch (e: Exception) {
                        sending = false
                        Toast.makeText(context, "Couldn't prepare the edited photo", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val original = preview
    when {
        editor == "crop" && original != null -> {
            CropEditor(edited ?: original, onDone = { edited = it; editor = null }, onCancel = { editor = null })
            return
        }
        editor == "draw" && original != null -> {
            DrawEditor(edited ?: original, onDone = { edited = it; editor = null }, onCancel = { editor = null })
            return
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .blockTouchesBelow()
    ) {
        val bmp = edited ?: preview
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

        Row(
            Modifier
                .statusBarsPadding()
                .padding(8.dp)
                .align(Alignment.TopEnd),
        ) {
            val round = Modifier.padding(start = 6.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape)
            // Works while a video is still being prepared, and when it turns out too long to send.
            if (captured) {
                IconButton(onClick = { save() }, enabled = !saving && !saved, modifier = round) {
                    Icon(
                        if (saved) Icons.Filled.Check else NookIcons.Download,
                        contentDescription = if (saved) "Saved to phone" else "Save to phone",
                        tint = Color.White.copy(alpha = if (saving) 0.4f else 1f),
                    )
                }
            }
            if (isVideo) {
                IconButton(onClick = { muted = !muted }, modifier = round) {
                    Icon(
                        if (muted) NookIcons.VolumeOff else NookIcons.VolumeUp,
                        contentDescription = if (muted) "Sound off: tap to send with sound" else "Sound on: tap to send without sound",
                        tint = Color.White,
                    )
                }
            } else if (bmp != null) {
                IconButton(onClick = { editor = "crop" }, modifier = round) {
                    Icon(NookIcons.Crop, contentDescription = "Crop", tint = Color.White)
                }
                IconButton(onClick = { editor = "draw" }, modifier = round) {
                    Icon(Icons.Filled.Edit, contentDescription = "Draw", tint = Color.White)
                }
            }
        }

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
                SendField(
                    value = caption,
                    onChange = { caption = it },
                    onSend = { send() },
                    placeholder = "Add a caption",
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

/** A photo picked for a stack; [media] is filled in once it's ready to send. */
private class StackPick(val uri: Uri, val key: Int) {
    var media by mutableStateOf<ChatRepository.MediaOut?>(null)
}

/** Several picked photos before they go out as one stack: swipe through, remove any, add a caption. */
@Composable
fun StackComposeScreen(
    uris: List<Uri>,
    onCancel: () -> Unit,
    onSend: (List<ChatRepository.MediaOut>, String) -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val picks = remember(uris) { uris.mapIndexed { i, uri -> StackPick(uri, i) }.toMutableStateList() }
    var caption by remember { mutableStateOf("") }
    val pager = rememberPagerState { picks.size }

    LaunchedEffect(uris) {
        var failed = 0
        for (pick in picks.toList()) {
            if (pick !in picks) continue // removed while the others were being prepared
            try {
                val p = container.photos.prepare(pick.uri)
                pick.media = ChatRepository.MediaOut(
                    MessageEntity.KIND_PHOTO, p.jpeg, p.width, p.height, thumb = p.thumb, mime = "image/jpeg",
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                picks.remove(pick)
            }
        }
        if (failed > 0) {
            Toast.makeText(context, if (failed == 1) "Couldn't open 1 photo" else "Couldn't open $failed photos", Toast.LENGTH_SHORT).show()
        }
        if (picks.isEmpty()) onCancel()
    }
    BackHandler(onBack = onCancel)
    val ready = picks.count { it.media != null }
    val tooLong = !container.chat.captionFits(caption)
    val canSend = picks.isNotEmpty() && ready == picks.size && !tooLong
    val send = { if (canSend) onSend(picks.mapNotNull { it.media }, caption) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .blockTouchesBelow()
    ) {
        HorizontalPager(
            state = pager,
            key = { picks.getOrNull(it)?.key ?: -1 - it },
            modifier = Modifier.fillMaxSize(),
        ) { i ->
            val media = picks.getOrNull(i)?.media
            val bitmap by produceState<Bitmap?>(null, media) {
                value = media?.let {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        BitmapFactory.decodeByteArray(it.plain, 0, it.plain.size)
                    }
                }
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val bmp = bitmap
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), "Photo to send", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    CircularProgressIndicator()
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.4f))
                .statusBarsPadding()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White) }
            Text(
                "${(pager.currentPage + 1).coerceAtMost(picks.size)} of ${picks.size}",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                if (picks.size > 1) picks.removeAt(pager.currentPage.coerceIn(picks.indices)) else onCancel()
            }) { Text("Remove", color = Color.White) }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .navigationBarsPadding()
                .imePadding()
                .padding(8.dp)
        ) {
            if (tooLong || ready < picks.size) {
                Text(
                    if (tooLong) "Caption too long" else "Preparing photos… $ready of ${picks.size}",
                    color = if (tooLong) MaterialTheme.colorScheme.error else Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SendField(
                    value = caption,
                    onChange = { caption = it },
                    onSend = { send() },
                    placeholder = "Add a caption",
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(
                    onClick = { send() },
                    enabled = canSend,
                    modifier = Modifier.size(52.dp),
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send photos") }
            }
        }
    }
}

/**
 * For full-screen layers drawn over the chat: being a touch target is enough to stop a tap on an
 * empty or disabled spot falling through to the chat's header (its ⋮ menu) underneath. It must not
 * consume anything, or buttons and drags inside the layer see their touch as taken and cancel.
 */
internal fun Modifier.blockTouchesBelow(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}

/** Where a picture of [w] x [h] lands when fitted (letterboxed) into [box]. */
private fun fitRect(box: IntSize, w: Int, h: Int): Rect {
    if (box.width == 0 || box.height == 0 || w == 0 || h == 0) return Rect.Zero
    val s = minOf(box.width.toFloat() / w, box.height.toFloat() / h)
    val left = (box.width - w * s) / 2
    val top = (box.height - h * s) / 2
    return Rect(left, top, left + w * s, top + h * s)
}

/** Cancel and Done along the top of the crop and draw screens. */
@Composable
private fun EditorBar(title: String, onCancel: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel", tint = Color.White) }
        Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onDone) { Text("Done", color = Color.White, fontWeight = FontWeight.Bold) }
    }
}

/** The full-screen black layer the crop and draw editors share, with the photo fitted inside it. */
@Composable
private fun EditorBox(
    bitmap: Bitmap,
    description: String,
    onSize: (IntSize) -> Unit,
    onCancel: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    BackHandler(onBack = onCancel)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .blockTouchesBelow()
            .onSizeChanged(onSize)
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        content()
    }
}

/** The caption and reply box. The keyboard's Enter key sends instead of starting a new line. */
@Composable
private fun SendField(
    value: String,
    onChange: (String) -> Unit,
    onSend: () -> Unit,
    placeholder: String,
    colors: TextFieldColors,
    modifier: Modifier,
) {
    TextField(
        value = value,
        onValueChange = { new -> if (isEnter(value, new)) onSend() else onChange(new) },
        placeholder = { Text(placeholder) },
        maxLines = 4,
        shape = RoundedCornerShape(24.dp),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Send,
        ),
        keyboardActions = KeyboardActions(onSend = { onSend() }),
        colors = colors,
        modifier = modifier,
    )
}

/** Drag the corners (or the middle, to move it) to choose what part of the photo to keep. */
@Composable
private fun CropEditor(bitmap: Bitmap, onDone: (Bitmap) -> Unit, onCancel: () -> Unit) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    // The part kept, as fractions of the photo's width and height.
    var crop by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) }
    val reach = with(LocalDensity.current) { 40.dp.toPx() }
    EditorBox(bitmap, "Photo to crop", onSize = { box = it }, onCancel = onCancel) {
        val fit = fitRect(box, bitmap.width, bitmap.height)
        fun onScreen(c: Rect) = Rect(
            fit.left + c.left * fit.width, fit.top + c.top * fit.height,
            fit.left + c.right * fit.width, fit.top + c.bottom * fit.height,
        )
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(fit) {
                    if (fit.isEmpty) return@pointerInput
                    var grab = 0 // 1-4: a corner, 5: the whole box
                    detectDragGestures(
                        onDragStart = { p ->
                            val r = onScreen(crop)
                            grab = when {
                                (p - r.topLeft).getDistance() < reach -> 1
                                (p - r.topRight).getDistance() < reach -> 2
                                (p - r.bottomLeft).getDistance() < reach -> 3
                                (p - r.bottomRight).getDistance() < reach -> 4
                                r.contains(p) -> 5
                                else -> 0
                            }
                        },
                    ) { change, drag ->
                        change.consume()
                        val dx = drag.x / fit.width
                        val dy = drag.y / fit.height
                        val min = 0.1f
                        val c = crop
                        crop = when (grab) {
                            1 -> c.copy(left = (c.left + dx).coerceIn(0f, c.right - min), top = (c.top + dy).coerceIn(0f, c.bottom - min))
                            2 -> c.copy(right = (c.right + dx).coerceIn(c.left + min, 1f), top = (c.top + dy).coerceIn(0f, c.bottom - min))
                            3 -> c.copy(left = (c.left + dx).coerceIn(0f, c.right - min), bottom = (c.bottom + dy).coerceIn(c.top + min, 1f))
                            4 -> c.copy(right = (c.right + dx).coerceIn(c.left + min, 1f), bottom = (c.bottom + dy).coerceIn(c.top + min, 1f))
                            5 -> c.translate(dx.coerceIn(-c.left, 1f - c.right), dy.coerceIn(-c.top, 1f - c.bottom))
                            else -> c
                        }
                    }
                }
        ) {
            if (fit.isEmpty) return@Canvas
            val r = onScreen(crop)
            val dim = Color.Black.copy(alpha = 0.6f)
            drawRect(dim, Offset.Zero, Size(size.width, r.top))
            drawRect(dim, Offset(0f, r.bottom), Size(size.width, size.height - r.bottom))
            drawRect(dim, Offset(0f, r.top), Size(r.left, r.height))
            drawRect(dim, Offset(r.right, r.top), Size(size.width - r.right, r.height))
            drawRect(Color.White, r.topLeft, r.size, style = Stroke(2.dp.toPx()))
            for (corner in listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)) {
                drawCircle(Color.White, 9.dp.toPx(), corner)
            }
        }
        EditorBar("Crop", onCancel, onDone = {
            val x = (crop.left * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
            val y = (crop.top * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
            val w = (crop.width * bitmap.width).toInt().coerceIn(1, bitmap.width - x)
            val h = (crop.height * bitmap.height).toInt().coerceIn(1, bitmap.height - y)
            onDone(Bitmap.createBitmap(bitmap, x, y, w, h))
        }, modifier = Modifier.background(Color.Black.copy(alpha = 0.4f)))
    }
}

/** One marker line, in the photo's own pixels. */
private class MarkerLine(val color: Color, val width: Float, val points: List<Offset>)

private val MARKER_COLORS = listOf(
    Color.White, Color.Black, Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFFCC00),
    Color(0xFF34C759), Color(0xFF0A84FF), Color(0xFFAF52DE), Color(0xFFFF2D55),
)

/** Draw on the photo with a coloured marker. */
@Composable
private fun DrawEditor(bitmap: Bitmap, onDone: (Bitmap) -> Unit, onCancel: () -> Unit) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    val lines = remember { mutableStateListOf<MarkerLine>() }
    val current = remember { mutableStateListOf<Offset>() }
    var color by remember { mutableStateOf(Color(0xFFFF3B30)) }
    val markerPx = with(LocalDensity.current) { 6.dp.toPx() }
    EditorBox(bitmap, "Photo to draw on", onSize = { box = it }, onCancel = onCancel) {
        val fit = fitRect(box, bitmap.width, bitmap.height)
        val scale = if (fit.isEmpty) 1f else fit.width / bitmap.width
        fun toPhoto(p: Offset) = Offset((p.x - fit.left) / scale, (p.y - fit.top) / scale)
        fun finish() {
            if (current.size > 1) lines.add(MarkerLine(color, markerPx / scale, current.toList()))
            current.clear()
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(fit) {
                    if (fit.isEmpty) return@pointerInput
                    detectDragGestures(
                        onDragStart = { p -> current.clear(); current.add(toPhoto(p)) },
                        onDragEnd = { finish() },
                        onDragCancel = { finish() },
                    ) { change, _ ->
                        change.consume()
                        current.add(toPhoto(change.position))
                    }
                }
        ) {
            fun draw(c: Color, w: Float, pts: List<Offset>) {
                if (pts.size < 2) return
                val path = Path().apply {
                    moveTo(fit.left + pts[0].x * scale, fit.top + pts[0].y * scale)
                    for (pt in pts.drop(1)) lineTo(fit.left + pt.x * scale, fit.top + pt.y * scale)
                }
                drawPath(path, c, style = Stroke(w * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            lines.forEach { draw(it.color, it.width, it.points) }
            draw(color, markerPx / scale, current.toList())
        }
        EditorBar("Draw", onCancel, onDone = { onDone(if (lines.isEmpty()) bitmap else bake(bitmap, lines)) })
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { if (lines.isNotEmpty()) lines.removeAt(lines.lastIndex) }, enabled = lines.isNotEmpty()) {
                Icon(NookIcons.Undo, contentDescription = "Undo", tint = if (lines.isEmpty()) Color.White.copy(alpha = 0.4f) else Color.White)
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (c in MARKER_COLORS) {
                    val picked = c == color
                    Box(
                        Modifier
                            .size(if (picked) 30.dp else 24.dp)
                            .clip(CircleShape)
                            .background(c)
                            .border(2.dp, if (picked) Color.White else Color.White.copy(alpha = 0.5f), CircleShape)
                            .clickable(onClickLabel = "Marker colour") { color = c },
                    )
                }
            }
        }
    }
}

/** The photo with the marker lines painted in. */
private fun bake(bitmap: Bitmap, lines: List<MarkerLine>): Bitmap {
    val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(out)
    for (l in lines) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = l.color.toArgb()
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = l.width
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val path = android.graphics.Path()
        path.moveTo(l.points[0].x, l.points[0].y)
        for (pt in l.points.drop(1)) path.lineTo(pt.x, pt.y)
        canvas.drawPath(path, paint)
    }
    return out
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
 * Full-screen photos and videos with pinch-to-zoom; swipe sideways through the rest of [album]
 * (the chat's photos and videos, oldest first). A view-once photo is shown on its own, is destroyed
 * when this closes, and screenshots are blocked while it's open. With [onReply], a message bar along
 * the bottom answers the photo or video on screen, quoting it like a swipe-to-reply.
 */
@Composable
fun PhotoViewer(
    m: MessageEntity,
    peerName: String,
    onClose: () -> Unit,
    album: List<MessageEntity> = emptyList(),
    onReply: (suspend (MessageEntity, String) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    // The album is fixed when the viewer opens (by id), so the chat refreshing underneath never
    // rebuilds the pages mid-swipe; only a deleted or expired item drops out.
    val albumIds = remember(m.id) { if (!m.viewOnce && album.any { it.id == m.id }) album.map { it.id } else listOf(m.id) }
    val pages = remember(albumIds, album, m) {
        val byId = album.associateBy { it.id }
        albumIds.mapNotNull { if (it == m.id) m else byId[it] }
    }
    val pager = rememberPagerState(initialPage = pages.indexOfFirst { it.id == m.id }.coerceAtLeast(0)) { pages.size }
    var zoomed by remember { mutableStateOf(false) }
    val shown = pages.getOrNull(pager.currentPage) ?: m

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
            .blockTouchesBelow()
    ) {
        HorizontalPager(
            state = pager,
            userScrollEnabled = !zoomed,
            key = { pages[it].id },
            modifier = Modifier.fillMaxSize(),
        ) { i ->
            val here = i == pager.currentPage
            MediaPage(pages[i], playing = here, onZoomed = { if (here) zoomed = it })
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
                Text(if (shown.outgoing) "You" else peerName, color = Color.White, style = MaterialTheme.typography.titleMedium)
                if (shown.viewOnce) {
                    Text("View once: gone when you close it", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                } else if (pages.size > 1) {
                    Text("${pager.currentPage + 1} of ${pages.size}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (!shown.viewOnce) {
                TextButton(onClick = {
                    scope.launch {
                        val ok = container.photos.saveToPhone(shown)
                        Toast.makeText(
                            context,
                            if (ok) savedMessage(shown) else "Couldn't save",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) { Text("Save", color = Color.White) }
            }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.5f))
                .navigationBarsPadding()
                .imePadding(),
        ) {
            if (shown.body.isNotBlank()) {
                Text(
                    shown.body,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (onReply != null && !shown.viewOnce) {
                ViewerReplyBar(peerName = peerName, onSend = { text -> onReply(shown, text) })
            }
        }
    }
}

/** "Reply to …" along the bottom of the viewer. Clears itself once the reply is on its way. */
@Composable
private fun ViewerReplyBar(peerName: String, onSend: suspend (String) -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val canSend = text.isNotBlank() && !sending
    val send = send@{
        if (!canSend) return@send
        val reply = text.trim()
        sending = true
        scope.launch {
            if (onSend(reply)) {
                text = ""
                Toast.makeText(context, "Reply sent", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Couldn't send that", Toast.LENGTH_SHORT).show()
            }
            sending = false
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SendField(
            value = text,
            onChange = { text = it },
            onSend = { send() },
            placeholder = "Reply to ${peerName.ifBlank { "them" }}…",
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.White.copy(alpha = 0.14f),
                unfocusedContainerColor = Color.White.copy(alpha = 0.14f),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedPlaceholderColor = Color.White.copy(alpha = 0.6f),
                unfocusedPlaceholderColor = Color.White.copy(alpha = 0.6f),
                cursorColor = Color.White,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
        if (text.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { send() }, enabled = canSend) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send reply")
            }
        }
    }
}

/**
 * One photo or video in the viewer. Pinch to zoom; while it's zoomed in, one finger moves it around
 * instead of swiping to the next one.
 */
@Composable
private fun MediaPage(m: MessageEntity, playing: Boolean, onZoomed: (Boolean) -> Unit) {
    val container = LocalContext.current.appContainer
    val isVideo = m.kind == MessageEntity.KIND_VIDEO
    val bitmap by produceState<Bitmap?>(null, m.id) { if (!isVideo) value = container.photos.bitmap(m, full = true) }
    val videoBytes by produceState<ByteArray?>(null, m.id) { if (isVideo) value = container.photos.plainBytes(m) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(playing) {
        // Swiping away resets the zoom.
        if (!playing) { scale = 1f; offset = Offset.Zero }
    }
    Box(Modifier.fillMaxSize()) {
        val bmp = bitmap
        val vid = videoBytes
        if (isVideo && vid != null) {
            VideoPlayer(m.id, vid, Modifier.fillMaxSize(), play = playing)
        } else if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(m.id) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                // One finger at normal size is left alone, so the pager can swipe.
                                if (event.changes.size > 1 || scale > 1f) {
                                    scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                                    offset = if (scale == 1f) Offset.Zero else offset + event.calculatePan()
                                    event.changes.forEach { it.consume() }
                                    onZoomed(scale > 1f)
                                }
                            } while (event.changes.any { it.pressed })
                            onZoomed(scale > 1f)
                        }
                    }
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            )
        } else {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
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
                    MessageEntity.MEDIA_FAILED, MessageEntity.MEDIA_GONE -> onRetry()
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
            MessageEntity.MEDIA_GONE -> Overlay(goneText(m))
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
            .clickable(enabled = m.mediaState == MessageEntity.MEDIA_FAILED || m.mediaState == MessageEntity.MEDIA_GONE) { onRetry() },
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
            MessageEntity.MEDIA_GONE -> Overlay(goneText(m))
        }
    }
}

/** What stands in for media the relay no longer has. Tapping it asks the other phone to send it again. */
fun goneText(m: MessageEntity): String = when {
    m.outgoing -> "Expired on the relay"
    m.mediaError == MessageEntity.GONE_ASKED -> "Expired. Asked to resend"
    m.mediaError == MessageEntity.GONE_LOST -> "Gone from their phone too"
    else -> "Expired. Tap to ask again"
}

@Composable
fun Overlay(text: String) {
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

/**
 * Plays a decrypted video from memory. Tap to pause or play; drag the bar under the top bar to seek.
 * The controls are drawn in Compose rather than by the player view, so a sideways swipe over a
 * video still moves the viewer to the next photo or video.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(id: String, bytes: ByteArray, modifier: Modifier, play: Boolean = true) {
    val context = LocalContext.current
    val player = remember(id) {
        ExoPlayer.Builder(context).build().apply {
            val factory = DataSource.Factory { ByteArrayDataSource(bytes) }
            setMediaSource(
                ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(Uri.parse("nook://video/$id")))
            )
            prepare()
            playWhenReady = play
        }
    }
    var playing by remember(id) { mutableStateOf(play) }
    var position by remember(id) { mutableFloatStateOf(0f) }
    var seeking by remember(id) { mutableStateOf(false) }
    LaunchedEffect(play) { if (!play) player.pause() }
    DisposableEffect(id) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying || player.playWhenReady }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(id) {
        while (true) {
            val d = player.duration
            if (!seeking && d > 0) position = (player.currentPosition.toFloat() / d).coerceIn(0f, 1f)
            delay(200)
        }
    }
    Box(modifier) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(id) {
                    detectTapGestures {
                        if (player.isPlaying || player.playWhenReady) {
                            player.pause()
                        } else {
                            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                            player.play()
                        }
                    }
                },
        )
        if (!playing) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = "Play",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .padding(10.dp),
            )
        }
        Slider(
            value = position,
            onValueChange = { seeking = true; position = it },
            onValueChangeFinished = {
                val d = player.duration
                if (d > 0) player.seekTo((position * d).toLong())
                seeking = false
            },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.3f),
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
        )
    }
}

fun savedMessage(m: MessageEntity): String = savedMessage(m.kind)

fun savedMessage(kind: Int): String = when (kind) {
    MessageEntity.KIND_PHOTO -> "Saved to Pictures/Nook (not encrypted there)"
    MessageEntity.KIND_VIDEO -> "Saved to Movies/Nook (not encrypted there)"
    else -> "Saved to Download/Nook (not encrypted there)"
}
