package com.arnav.nook.chat

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.preview
import com.arnav.nook.ui.NookIcons
import java.util.Calendar
import kotlin.math.roundToInt

/** State and actions for recording a voice note from the mic button. */
class VoiceUi(
    val recording: Boolean,
    val locked: Boolean,
    val elapsedMs: Long,
    val level: Float,
    /** Called when the mic is pressed. Return false to not start (e.g. no permission yet). */
    val onStart: () -> Boolean,
    /** Finger lifted normally: send. */
    val onRelease: () -> Unit,
    /** Slid left past the line, or tapped delete while locked. */
    val onCancel: () -> Unit,
    /** Slid up: keep recording hands-free. */
    val onLock: () -> Unit,
    /** Send button pressed while locked. */
    val onSendLocked: () -> Unit,
)

/** A sticker, GIF or image the keyboard handed over (Gboard stickers, GIF search, etc.). */
class KeyboardImage(val uri: Uri, val mime: String)

/**
 * The message box. When it's empty, the button is a mic (hold to record a voice note); once you
 * type, it turns into Send. Camera and attach sit inside the box on the right.
 */
@Composable
fun Composer(
    draft: String,
    onDraft: (String) -> Unit,
    replyingTo: MessageEntity?,
    editing: MessageEntity?,
    peerName: String,
    onCancel: () -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
    onSchedule: (Long) -> Unit,
    onCamera: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    /** Images from the keyboard. Keep [keepAlive] referenced until they're read: it holds the read permission. */
    onKeyboardImages: (images: List<KeyboardImage>, keepAlive: Any) -> Unit,
    voice: VoiceUi,
) {
    val context = LocalContext.current
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val showSend = draft.isNotBlank() || editing != null || (voice.recording && voice.locked)

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
    ) {
        AnimatedVisibility(
            visible = replyingTo != null || editing != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            // "Replying to Sam" in small bold text, the message in one grey line, and an X.
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val title = when {
                            editing != null -> "Editing message"
                            replyingTo?.outgoing == true -> "Replying to yourself"
                            else -> "Replying to $peerName"
                        }
                        Text(
                            title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            (editing ?: replyingTo)?.preview().orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Cancel") }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f)) {
                if (voice.recording) {
                    RecordingBar(voice, dragX)
                } else {
                    MessageField(
                        draft = draft,
                        onDraft = onDraft,
                        canSend = canSend,
                        onSend = onSend,
                        onKeyboardImages = onKeyboardImages,
                        trailingIcon = if (editing == null) {
                            { TrailingIcons(draft, canSend, context, onSchedule, onCamera, onPickMedia, onPickFile) }
                        } else null,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))

            Box(contentAlignment = Alignment.BottomCenter) {
                // "Slide up to lock" hint while holding the mic.
                if (voice.recording && !voice.locked) {
                    Column(
                        Modifier
                            .offset { IntOffset(0, (-76).dp.roundToPx() + (dragY / 2).roundToInt()) }
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp))
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Filled.Lock, null, modifier = Modifier.size(18.dp))
                        Icon(Icons.Filled.KeyboardArrowUp, null, modifier = Modifier.size(18.dp))
                    }
                }
                AnimatedContent(
                    targetState = showSend,
                    transitionSpec = {
                        (scaleIn(spring(dampingRatio = 0.55f)) + fadeIn(tween(120))) togetherWith
                            (scaleOut(tween(100)) + fadeOut(tween(100)))
                    },
                    label = "send-mic",
                ) { send ->
                    if (send) {
                        SendButton(
                            enabled = canSend || (voice.recording && voice.locked),
                            editing = editing != null,
                            onClick = { if (voice.recording) voice.onSendLocked() else onSend() },
                        )
                    } else {
                        MicButton(voice, onDrag = { x, y -> dragX = x; dragY = y })
                    }
                }
            }
        }
    }
}

/**
 * The text box. It's built on the state-based text field because only that one can take
 * stickers and GIFs from the keyboard; the decoration keeps the usual Material look.
 * The keyboard's Enter key sends instead of starting a new line.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun MessageField(
    draft: String,
    onDraft: (String) -> Unit,
    canSend: Boolean,
    onSend: () -> Unit,
    onKeyboardImages: (List<KeyboardImage>, Any) -> Unit,
    trailingIcon: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    val state = rememberTextFieldState(draft)
    val interaction = remember { MutableInteractionSource() }
    val latestDraft by rememberUpdatedState(draft)
    val latestOnDraft by rememberUpdatedState(onDraft)
    val latestCanSend by rememberUpdatedState(canSend)
    val latestOnSend by rememberUpdatedState(onSend)
    val latestOnImages by rememberUpdatedState(onKeyboardImages)

    // The chat screen changes the draft too (cleared after sending, filled when editing).
    LaunchedEffect(draft) {
        if (state.text.toString() != draft) state.setTextAndPlaceCursorAtEnd(draft)
    }
    // Typing flows back up; a single new line break means Enter was pressed, so send instead.
    LaunchedEffect(state) {
        var last = state.text.toString()
        snapshotFlow { state.text.toString() }.collect { now ->
            if (now == last) return@collect
            if (isEnter(last, now)) {
                state.setTextAndPlaceCursorAtEnd(last)
                if (latestCanSend) latestOnSend()
                return@collect
            }
            last = now
            if (now != latestDraft) latestOnDraft(now)
        }
    }

    val receiver = remember {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                if (!transferableContent.hasMediaType(MediaType.Image)) return transferableContent
                val picked = ArrayList<KeyboardImage>()
                val rest = transferableContent.consume { item ->
                    val uri = item.uri ?: return@consume false
                    val mime = try { context.contentResolver.getType(uri) } catch (e: Exception) { null } ?: "image/png"
                    if (mime.startsWith("image/")) {
                        picked.add(KeyboardImage(uri, mime))
                        true
                    } else {
                        false
                    }
                }
                if (picked.isNotEmpty()) latestOnImages(picked, transferableContent)
                return rest
            }
        }
    }

    val colors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
    BasicTextField(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .contentReceiver(receiver),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Send,
        ),
        onKeyboardAction = KeyboardActionHandler { if (latestCanSend) latestOnSend() },
        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 6),
        interactionSource = interaction,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorator = { innerTextField ->
            TextFieldDefaults.DecorationBox(
                value = state.text.toString(),
                innerTextField = innerTextField,
                enabled = true,
                singleLine = false,
                visualTransformation = VisualTransformation.None,
                interactionSource = interaction,
                placeholder = { Text("Message") },
                trailingIcon = trailingIcon,
                shape = RoundedCornerShape(26.dp),
                colors = colors,
            )
        },
    )
}

@Composable
private fun TrailingIcons(
    draft: String,
    canSend: Boolean,
    context: Context,
    onSchedule: (Long) -> Unit,
    onCamera: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
) {
    var attach by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (draft.isNotBlank() && canSend) {
            IconButton(onClick = { pickDateTime(context, onSchedule) }) {
                Icon(NookIcons.Clock, contentDescription = "Schedule")
            }
        }
        Box {
            IconButton(onClick = { attach = true }) { Icon(NookIcons.Attach, contentDescription = "Attach") }
            DropdownMenu(expanded = attach, onDismissRequest = { attach = false }) {
                DropdownMenuItem(
                    text = { Text("Photo or video") },
                    leadingIcon = { Icon(NookIcons.Gallery, null) },
                    onClick = { attach = false; onPickMedia() },
                )
                DropdownMenuItem(
                    text = { Text("File") },
                    leadingIcon = { Icon(NookIcons.File, null) },
                    onClick = { attach = false; onPickFile() },
                )
            }
        }
        if (draft.isBlank()) {
            IconButton(onClick = onCamera) { Icon(NookIcons.Camera, contentDescription = "Camera") }
        }
    }
}

@Composable
private fun SendButton(enabled: Boolean, editing: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(if (enabled) 1f else 0.9f, label = "send-scale")
    val currentClick by rememberUpdatedState(onClick)
    val currentEnabled by rememberUpdatedState(enabled)
    Box(
        Modifier
            .size(52.dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .background(
                if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                CircleShape,
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    val up = waitForUpOrCancellation()
                    if (up != null && currentEnabled) currentClick()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (editing) Icons.Filled.Check else Icons.AutoMirrored.Filled.Send,
            contentDescription = if (editing) "Save edit" else "Send",
            tint = if (enabled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Hold to record. Slide left to cancel, slide up to lock. */
@Composable
private fun MicButton(voice: VoiceUi, onDrag: (Float, Float) -> Unit) {
    val current by rememberUpdatedState(voice)
    val drag by rememberUpdatedState(onDrag)
    val grow by animateFloatAsState(
        if (voice.recording) 1.35f + voice.level * 0.25f else 1f,
        spring(dampingRatio = 0.5f),
        label = "mic-scale",
    )
    Box(
        Modifier
            .size(52.dp)
            .graphicsLayer(scaleX = grow, scaleY = grow)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .pointerInput(Unit) {
                val cancelPx = 110.dp.toPx()
                val lockPx = 90.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (!current.onStart()) return@awaitEachGesture
                    var outcome = 0 // 0 = send, 1 = cancel, 2 = lock
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val d = change.position - down.position
                        val x = d.x.coerceAtMost(0f)
                        val y = d.y.coerceAtMost(0f)
                        drag(x, y)
                        change.consume()
                        if (x < -cancelPx) {
                            outcome = 1
                            break
                        }
                        if (y < -lockPx) {
                            outcome = 2
                            break
                        }
                    }
                    drag(0f, 0f)
                    when (outcome) {
                        0 -> current.onRelease()
                        1 -> current.onCancel()
                        else -> current.onLock()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(NookIcons.Mic, contentDescription = "Hold to record a voice note", tint = MaterialTheme.colorScheme.onPrimary)
    }
}

@Composable
private fun RecordingBar(voice: VoiceUi, dragX: Float) {
    val pulse = rememberInfiniteTransition(label = "rec")
    val dot by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
        label = "rec-dot",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(26.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (voice.locked) {
            IconButton(onClick = voice.onCancel) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete recording", tint = MaterialTheme.colorScheme.error)
            }
        }
        Box(
            Modifier
                .size(10.dp)
                .alpha(dot)
                .background(Color(0xFFE5484D), CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Text(clock(voice.elapsedMs), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.weight(1f))
        if (!voice.locked) {
            Text(
                "‹  Slide to cancel",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .offset { IntOffset((dragX / 2).roundToInt(), 0) }
                    .alpha((1f + dragX / 300f).coerceIn(0.2f, 1f)),
            )
        } else {
            Text("Recording", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Date picker, then time picker. Only times at least a minute ahead are accepted. */
private fun pickDateTime(context: Context, onPicked: (Long) -> Unit) {
    val now = Calendar.getInstance()
    DatePickerDialog(
        context,
        { _, year, month, day ->
            val soon = Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
            TimePickerDialog(
                context,
                { _, hour, minute ->
                    val at = Calendar.getInstance().apply {
                        set(year, month, day, hour, minute, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                    if (at < System.currentTimeMillis() + 60_000L) {
                        Toast.makeText(context, "Pick a time in the future", Toast.LENGTH_SHORT).show()
                    } else {
                        onPicked(at)
                    }
                },
                soon.get(Calendar.HOUR_OF_DAY),
                soon.get(Calendar.MINUTE),
                DateFormat.is24HourFormat(context),
            ).show()
        },
        now.get(Calendar.YEAR),
        now.get(Calendar.MONTH),
        now.get(Calendar.DAY_OF_MONTH),
    ).apply { datePicker.minDate = now.timeInMillis - 1000 }.show()
}
