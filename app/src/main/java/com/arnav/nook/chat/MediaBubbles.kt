package com.arnav.nook.chat

import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.arnav.nook.appContainer
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.ui.NookIcons
import com.arnav.nook.ui.theme.LocalBubbleColors
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch

/** The media part of a bubble, whatever the kind. */
@Composable
fun MediaContent(m: MessageEntity, fg: Color, onOpen: () -> Unit, onRetry: () -> Unit) {
    when (m.kind) {
        MessageEntity.KIND_PHOTO -> PhotoContent(m, fg, onOpen, onRetry)
        MessageEntity.KIND_VIDEO -> if (m.viewOnce) ViewOnceRow(m, fg, onOpen, onRetry) else VideoContent(m, fg, onOpen, onRetry)
        MessageEntity.KIND_VOICE -> VoiceContent(m, fg, onRetry)
        MessageEntity.KIND_FILE -> FileContent(m, fg, onRetry)
    }
}

/** Size of one print in a stack, without its white border. */
private fun printSize(m: MessageEntity): DpSize {
    val ratio = if (m.mediaWidth > 0 && m.mediaHeight > 0) (m.mediaWidth.toFloat() / m.mediaHeight).coerceIn(0.7f, 1.5f) else 1f
    return if (ratio >= 1f) DpSize(196.dp, 196.dp / ratio) else DpSize(210.dp * ratio, 210.dp)
}

/**
 * Photos sent together, drawn like a small pile of printed photos: the first on top, up to two more
 * peeking out behind it, and a count. A tap opens the first photo that's on this phone, or retries
 * the ones that didn't send.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StackContent(
    photos: List<MessageEntity>,
    fg: Color,
    onOpen: (MessageEntity) -> Unit,
    onRetry: (List<MessageEntity>) -> Unit,
    onLongPress: () -> Unit,
) {
    val prints = photos.take(3)
    val failed = photos.filter { it.mediaState == MessageEntity.MEDIA_FAILED }
    val ready = photos.filter { it.mediaState == MessageEntity.MEDIA_READY && it.mediaFile != null }
    val sending = photos.count { it.mediaState == MessageEntity.MEDIA_UPLOADING }
    val gone = photos.filter { it.mediaState == MessageEntity.MEDIA_GONE && !it.outgoing }
    val arriving = photos.any { it.mediaState == MessageEntity.MEDIA_DOWNLOADING }
    // Some piles lean left and others right, but each one always looks the same.
    val lean = if ((photos.first().stackId.hashCode() and 1) == 0) 1f else -1f
    val height = prints.fold(0.dp) { h, m -> max(h, printSize(m).height) } + 52.dp
    Box(
        Modifier
            .width(260.dp)
            .height(height)
            .semantics { contentDescription = "Stack of ${photos.size} photos" }
            .combinedClickable(
                onLongClick = onLongPress,
                onClick = {
                    when {
                        failed.isNotEmpty() -> onRetry(failed)
                        ready.isNotEmpty() -> onOpen(ready.first())
                        gone.isNotEmpty() -> onRetry(gone)
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        for (i in prints.indices.reversed()) {
            val (angle, shift) = when (i) {
                0 -> -2f to 0.dp
                1 -> 5f to 9.dp
                else -> -8f to (-9).dp
            }
            Print(
                prints[i],
                Modifier
                    .offset(x = shift * lean)
                    .rotate(angle * lean),
            )
        }
        when {
            failed.isNotEmpty() -> Overlay("${failed.size} not sent. Tap to retry")
            sending > 0 -> Overlay("Sending ${photos.size - sending + 1} of ${photos.size}")
            arriving && ready.isEmpty() -> CircularProgressIndicator(
                Modifier
                    .size(44.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .padding(9.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
            ready.isEmpty() -> Overlay(goneText(gone.firstOrNull() ?: photos.first()))
        }
        Text(
            "${photos.size}",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
    // Some made it and some didn't: the pile opens the ones that are here, this line asks for the rest.
    val missing = gone.filter { it.mediaError == null }
    if (ready.isNotEmpty() && missing.isNotEmpty()) {
        Text(
            "${missing.size} expired. Tap to ask again",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .clickable { onRetry(missing) }
                .padding(vertical = 6.dp),
        )
    }
    photos.firstOrNull { it.mediaState == MessageEntity.MEDIA_UPLOADING && it.mediaError != null }?.let { MediaProblem(it, fg) }
}

/** One photo of a stack with a white border, like a print. Blurred until it's on this phone. */
@Composable
private fun Print(m: MessageEntity, modifier: Modifier) {
    val container = LocalContext.current.appContainer
    val bitmap by produceState<Bitmap?>(null, m.id, m.mediaState, m.mediaFile) {
        value = if (m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null) container.photos.bitmap(m, full = false) else null
    }
    val thumb = remember(m.id, m.thumb) { container.photos.thumbBitmap(m.thumb) }
    Box(
        modifier
            .shadow(4.dp, RoundedCornerShape(3.dp))
            .background(Color.White)
            .padding(7.dp)
            .size(printSize(m))
            .background(Color(0xFFE4E4E4)),
    ) {
        (bitmap ?: thumb)?.let {
            Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Poster frame with a play button and the length; opens the full-screen player. */
@Composable
private fun VideoContent(m: MessageEntity, fg: Color, onOpen: () -> Unit, onRetry: () -> Unit) {
    val container = LocalContext.current.appContainer
    // The tiny blurred preview shows only until the video's first frame is read.
    val thumb = remember(m.id, m.thumb) { container.photos.thumbBitmap(m.thumb) }
    val frame by produceState<Bitmap?>(null, m.id, m.mediaFile) {
        value = if (m.mediaFile != null) container.photos.gridBitmap(m) else null
    }
    val poster = frame ?: thumb
    val ratio = if (m.mediaWidth > 0 && m.mediaHeight > 0) (m.mediaWidth.toFloat() / m.mediaHeight).coerceIn(0.6f, 1.8f) else 16f / 9f
    Box(
        Modifier
            .width(260.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black)
            .clickable {
                when (m.mediaState) {
                    MessageEntity.MEDIA_READY -> onOpen()
                    MessageEntity.MEDIA_FAILED, MessageEntity.MEDIA_GONE -> onRetry()
                    else -> Unit
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (poster != null) {
            Image(poster.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        when (m.mediaState) {
            MessageEntity.MEDIA_UPLOADING, MessageEntity.MEDIA_DOWNLOADING -> CircularProgressIndicator(
                Modifier
                    .size(44.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape)
                    .padding(9.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
            MessageEntity.MEDIA_READY -> Box(
                Modifier
                    .size(52.dp)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(32.dp)) }
            MessageEntity.MEDIA_FAILED -> Overlay("Not sent. Tap to retry")
            else -> Overlay(goneText(m))
        }
        if (m.mediaDuration > 0) {
            Text(
                clock(m.mediaDuration),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    MediaProblem(m, fg)
}

/** Play/pause, a waveform you can tap to seek, and the time. */
@Composable
private fun VoiceContent(m: MessageEntity, fg: Color, onRetry: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    val state by container.voicePlayer.state.collectAsState()
    val speed by container.voicePlayer.speed.collectAsState()
    val current = state.id == m.id
    val playing = current && state.playing
    val duration = if (current && state.durationMs > 0) state.durationMs else m.mediaDuration
    val progress = if (current && duration > 0) state.positionMs.toFloat() / duration else 0f
    val ready = m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null

    // My own bubble is the accent colour itself, so there the controls take the text colour instead.
    val accent = if (m.outgoing) fg else MaterialTheme.colorScheme.primary
    Row(Modifier.widthIn(min = 220.dp, max = 260.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (m.outgoing) fg else MaterialTheme.colorScheme.primaryContainer)
                .clickable {
                    when {
                        ready -> scope.launch {
                            val bytes = container.photos.plainBytes(m)
                            if (bytes != null) container.voicePlayer.toggle(m.id, bytes)
                            else Toast.makeText(context, "Couldn't play that", Toast.LENGTH_SHORT).show()
                        }
                        m.mediaState == MessageEntity.MEDIA_FAILED || m.mediaState == MessageEntity.MEDIA_GONE -> onRetry()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (m.outgoing) LocalBubbleColors.current.mine.first() else MaterialTheme.colorScheme.onPrimaryContainer
            when {
                m.mediaState == MessageEntity.MEDIA_UPLOADING || m.mediaState == MessageEntity.MEDIA_DOWNLOADING ->
                    CircularProgressIndicator(Modifier.size(22.dp), color = tint, strokeWidth = 2.dp)
                playing -> Icon(NookIcons.Pause, "Pause", tint = tint)
                else -> Icon(Icons.Filled.PlayArrow, "Play", tint = tint)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Waveform(
                bars = m.waveform,
                progress = progress,
                played = accent,
                unplayed = fg.copy(alpha = 0.3f),
                modifier = Modifier
                    .height(30.dp)
                    .pointerInput(m.id, ready) {
                        detectTapGestures { pos ->
                            if (ready) container.voicePlayer.seek(m.id, pos.x / size.width)
                        }
                    },
            )
            Text(
                when {
                    m.mediaState == MessageEntity.MEDIA_GONE -> goneText(m)
                    m.mediaState == MessageEntity.MEDIA_FAILED -> "Not sent. Tap to retry"
                    current -> clock(state.positionMs) + " / " + clock(duration)
                    else -> clock(duration)
                },
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.65f),
            )
        }
        if (current) {
            Spacer(Modifier.width(6.dp))
            Text(
                if (speed == 1.5f) "1.5×" else "${speed.toInt()}×",
                color = fg,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(fg.copy(alpha = 0.15f))
                    .clickable(onClickLabel = "Change playback speed") { container.voicePlayer.nextSpeed() }
                    .widthIn(min = 44.dp)
                    .padding(vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Waveform(bars: ByteArray?, progress: Float, played: Color, unplayed: Color, modifier: Modifier) {
    val values = bars?.takeIf { it.isNotEmpty() } ?: ByteArray(40) { 60 }
    Canvas(modifier.fillMaxWidthSafe()) {
        val n = values.size
        val gap = 2.dp.toPx()
        val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
        for (i in 0 until n) {
            val v = (values[i].toInt() and 0xff) / 255f
            val h = (size.height * v).coerceAtLeast(3.dp.toPx())
            val x = i * (w + gap)
            drawRoundRect(
                color = if ((i + 0.5f) / n <= progress) played else unplayed,
                topLeft = Offset(x, (size.height - h) / 2),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2, w / 2),
            )
        }
    }
}

private fun Modifier.fillMaxWidthSafe(): Modifier = this.then(Modifier.widthIn(min = 120.dp).fillMaxSize())

/** File icon, name and size. Tap to open it in another app; long-press offers Save. */
@Composable
private fun FileContent(m: MessageEntity, fg: Color, onRetry: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    val ready = m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null
    Row(
        Modifier
            .widthIn(min = 200.dp, max = 260.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(fg.copy(alpha = 0.08f))
            .clickable {
                when {
                    ready -> scope.launch { openFile(context, m) }
                    m.mediaState == MessageEntity.MEDIA_FAILED || m.mediaState == MessageEntity.MEDIA_GONE -> onRetry()
                }
            }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (m.mediaState == MessageEntity.MEDIA_UPLOADING || m.mediaState == MessageEntity.MEDIA_DOWNLOADING) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(NookIcons.File, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                m.mediaName ?: "File",
                color = fg,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when (m.mediaState) {
                    MessageEntity.MEDIA_GONE -> goneText(m)
                    MessageEntity.MEDIA_FAILED -> "Not sent. Tap to retry"
                    MessageEntity.MEDIA_UPLOADING -> "Sending · " + humanSize(m.mediaSize)
                    MessageEntity.MEDIA_DOWNLOADING -> "Downloading · " + humanSize(m.mediaSize)
                    else -> humanSize(m.mediaSize) + " · Tap to open"
                },
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.65f),
            )
        }
    }
    MediaProblem(m, fg)
}

@Composable
private fun MediaProblem(m: MessageEntity, fg: Color) {
    val err = m.mediaError
    if (m.mediaState == MessageEntity.MEDIA_UPLOADING && err != null) {
        Text(err, style = MaterialTheme.typography.labelSmall, color = fg.copy(alpha = 0.7f), modifier = Modifier.padding(top = 4.dp))
    }
}

/** Opens a received or sent file in another app ("Open with"). */
suspend fun openFile(context: android.content.Context, m: MessageEntity) {
    val container = context.appContainer
    val uri = container.photos.openableUri(m)
    if (uri == null) {
        Toast.makeText(context, "Couldn't open that file", Toast.LENGTH_SHORT).show()
        return
    }
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, container.photos.mimeOf(m))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(view, "Open with"))
    } catch (e: Exception) {
        Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show()
    }
}

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

fun humanSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
