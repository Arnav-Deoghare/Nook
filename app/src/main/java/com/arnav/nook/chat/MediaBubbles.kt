package com.arnav.nook.chat

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arnav.nook.appContainer
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.ui.NookIcons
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

/** Poster frame with a play button and the length; opens the full-screen player. */
@Composable
private fun VideoContent(m: MessageEntity, fg: Color, onOpen: () -> Unit, onRetry: () -> Unit) {
    val container = LocalContext.current.appContainer
    val poster = remember(m.id, m.thumb) { container.photos.thumbBitmap(m.thumb) }
    val ratio = if (m.mediaWidth > 0 && m.mediaHeight > 0) (m.mediaWidth.toFloat() / m.mediaHeight).coerceIn(0.6f, 1.8f) else 16f / 9f
    Box(
        Modifier
            .width(260.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .clickable {
                when (m.mediaState) {
                    MessageEntity.MEDIA_READY -> onOpen()
                    MessageEntity.MEDIA_FAILED -> onRetry()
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
            MessageEntity.MEDIA_FAILED -> Pill("Not sent. Tap to retry")
            else -> Pill("Video expired on the relay")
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
    val current = state.id == m.id
    val playing = current && state.playing
    val duration = if (current && state.durationMs > 0) state.durationMs else m.mediaDuration
    val progress = if (current && duration > 0) state.positionMs.toFloat() / duration else 0f
    val ready = m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null

    Row(Modifier.widthIn(min = 220.dp, max = 260.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(if (m.outgoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer)
                .clickable {
                    when {
                        ready -> scope.launch {
                            val bytes = container.photos.plainBytes(m)
                            if (bytes != null) container.voicePlayer.toggle(m.id, bytes)
                            else Toast.makeText(context, "Couldn't play that", Toast.LENGTH_SHORT).show()
                        }
                        m.mediaState == MessageEntity.MEDIA_FAILED -> onRetry()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (m.outgoing) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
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
                played = if (m.outgoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary,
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
                    m.mediaState == MessageEntity.MEDIA_GONE -> "Expired on the relay"
                    m.mediaState == MessageEntity.MEDIA_FAILED -> "Not sent. Tap to retry"
                    current -> clock(state.positionMs) + " / " + clock(duration)
                    else -> clock(duration)
                },
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.65f),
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
                    ready -> scope.launch {
                        val uri = container.photos.openableUri(m)
                        if (uri == null) {
                            Toast.makeText(context, "Couldn't open that file", Toast.LENGTH_SHORT).show()
                            return@launch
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
                    m.mediaState == MessageEntity.MEDIA_FAILED -> onRetry()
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
                    MessageEntity.MEDIA_GONE -> "Expired on the relay"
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

@Composable
private fun Pill(text: String) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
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
