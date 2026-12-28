package com.arnav.nook.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ColumnScope
import com.arnav.nook.ui.theme.LocalBubbleColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.kind
import com.arnav.nook.data.db.preview
import com.arnav.nook.ui.NookIcons
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import com.arnav.nook.util.Format

// ---------------------------------------------------------------- top bars

@Composable
fun ChatTopBar(
    name: String,
    status: String,
    typing: Boolean,
    disappearing: Long,
    onSearch: () -> Unit,
    onStarred: () -> Unit,
    onSettings: () -> Unit,
    /** Tapping their name opens the chat's photos, files and links. */
    onOpenShared: () -> Unit = {},
    /** Notifications hidden right now; the bell button hides them for an hour or brings them back. */
    muted: Boolean = false,
    onToggleMute: () -> Unit = {},
    /** Starts a call, with video or without. Null hides the button, when no laptop relay is set up. */
    onCall: ((video: Boolean) -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    // Flat header on the page colour with a thin line under it.
    Surface(color = MaterialTheme.colorScheme.background) {
      Column {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PeerAvatar(name, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(
                Modifier
                    .weight(1f)
                    .clickable(onClickLabel = "Show photos, files and links", onClick = onOpenShared),
            ) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                AnimatedContent(
                    targetState = if (typing) "\u0000typing" else status,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically { it / 2 }) togetherWith
                            (fadeOut(tween(120)) + slideOutVertically { -it / 2 })
                    },
                    label = "status",
                ) { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s == "\u0000typing") {
                            Text("typing", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            TypingDots()
                        } else {
                            Icon(
                                Icons.Filled.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.width(4.dp))
                            val extra = if (disappearing > 0) "  ·  ${ChatRepository.disappearLabel(disappearing)}" else ""
                            Text(
                                s + extra,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (onCall != null) {
                var pick by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { pick = true }) { Icon(Icons.Filled.Call, contentDescription = "Call $name") }
                    NookMenu(expanded = pick, onDismissRequest = { pick = false }) {
                        DropdownMenuItem(
                            text = { Text("Voice call") },
                            leadingIcon = { Icon(Icons.Filled.Call, null) },
                            onClick = { pick = false; onCall(false) },
                        )
                        DropdownMenuItem(
                            text = { Text("Video call") },
                            leadingIcon = { Icon(NookIcons.Videocam, null) },
                            onClick = { pick = false; onCall(true) },
                        )
                    }
                }
            }
            IconButton(onClick = onToggleMute) {
                Icon(
                    if (muted) NookIcons.BellOff else Icons.Filled.Notifications,
                    contentDescription = if (muted) "Notifications hidden. Tap to turn them back on" else "Hide notifications for 1 hour",
                    tint = if (muted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                )
            }
            // With the call button there, their name needs the room: search moves into the menu.
            if (onCall == null) IconButton(onClick = onSearch) { Icon(Icons.Filled.Search, contentDescription = "Search") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                NookMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (onCall != null) DropdownMenuItem(
                        text = { Text("Search") },
                        leadingIcon = { Icon(Icons.Filled.Search, null) },
                        onClick = { menu = false; onSearch() },
                    )
                    DropdownMenuItem(
                        text = { Text("Starred messages") },
                        leadingIcon = { Icon(Icons.Filled.Star, null) },
                        onClick = { menu = false; onStarred() },
                    )
                    DropdownMenuItem(
                        text = { Text("Settings") },
                        leadingIcon = { Icon(Icons.Filled.Info, null) },
                        onClick = { menu = false; onSettings() },
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
      }
    }
}

/**
 * A drop-down menu in the chat's look: rounded like the bubbles, on the other person's bubble
 * colour, with icons in the chat's accent.
 */
@Composable
fun NookMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalBubbleColors.current
    val scheme = MaterialTheme.colorScheme
    MaterialTheme(colorScheme = scheme.copy(onSurface = colors.onTheirs, onSurfaceVariant = scheme.primary)) {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            shape = RoundedCornerShape(18.dp),
            containerColor = colors.theirs,
            shadowElevation = 6.dp,
            content = content,
        )
    }
}

@Composable
private fun TypingDots() {
    val t = rememberInfiniteTransition(label = "dots")
    Row(Modifier.padding(start = 3.dp, top = 2.dp)) {
        for (i in 0 until 3) {
            val a by t.animateFloat(
                initialValue = 0.2f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(450, delayMillis = i * 150), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(
                Modifier
                    .padding(horizontal = 1.5.dp)
                    .size(4.dp)
                    .alpha(a)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
        }
    }
}

/** What you can do with the selected messages. Replaces the top bar while something is selected. */
class SelectionActions(
    val count: Int,
    val canReply: Boolean,
    val allStarred: Boolean,
    val canCopy: Boolean,
    val canEdit: Boolean,
    val canInfo: Boolean,
    val canShare: Boolean,
    val canSave: Boolean,
    val onClose: () -> Unit,
    val onReply: () -> Unit,
    val onStar: () -> Unit,
    val onCopy: () -> Unit,
    val onDelete: () -> Unit,
    val onEdit: () -> Unit,
    val onInfo: () -> Unit,
    val onShare: () -> Unit,
    val onSave: () -> Unit,
)

@Composable
fun SelectionBar(a: SelectionActions) {
    var more by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = a.onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Done") }
            AnimatedContent(targetState = a.count, label = "count") { n ->
                Text(n.toString(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            if (a.canReply) IconButton(onClick = a.onReply) { Icon(NookIcons.Reply, contentDescription = "Reply") }
            IconButton(onClick = a.onStar) {
                Icon(Icons.Filled.Star, contentDescription = if (a.allStarred) "Unstar" else "Star", modifier = Modifier.alpha(if (a.allStarred) 0.5f else 1f))
            }
            if (a.canCopy) IconButton(onClick = a.onCopy) { Icon(NookIcons.Copy, contentDescription = "Copy") }
            IconButton(onClick = a.onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
            Box {
                IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                NookMenu(expanded = more, onDismissRequest = { more = false }) {
                    if (a.canEdit) {
                        DropdownMenuItem(text = { Text("Edit") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { more = false; a.onEdit() })
                    }
                    if (a.canInfo) {
                        DropdownMenuItem(text = { Text("Info") }, leadingIcon = { Icon(Icons.Filled.Info, null) }, onClick = { more = false; a.onInfo() })
                    }
                    if (a.canShare) {
                        DropdownMenuItem(text = { Text("Share out of Nook") }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { more = false; a.onShare() })
                    }
                    if (a.canSave) {
                        DropdownMenuItem(text = { Text("Save to phone") }, leadingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) }, onClick = { more = false; a.onSave() })
                    }
                    DropdownMenuItem(
                        text = { Text(if (a.allStarred) "Unstar" else "Star") },
                        leadingIcon = { Icon(Icons.Filled.Star, null) },
                        onClick = { more = false; a.onStar() },
                    )
                }
            }
        }
    }
}

/** Quick reactions, popped up above a message when it's the only one selected. The plus offers any emoji. */
@Composable
fun ReactionStrip(current: String?, onMore: () -> Unit, onPick: (String) -> Unit) {
    // A reaction that isn't one of the usual ones takes the last place, so it can be tapped off again.
    val shownReactions = if (current == null || current in REACTIONS) REACTIONS else REACTIONS.dropLast(1) + current
    Box(Modifier.padding(4.dp)) {
        Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp, shadowElevation = 8.dp) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                for ((i, e) in shownReactions.withIndex()) {
                    val chosen = current == e
                    var shown by remember { mutableStateOf(false) }
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        kotlinx.coroutines.delay(i * 35L)
                        shown = true
                    }
                    AnimatedVisibility(visible = shown, enter = scaleIn() + fadeIn()) {
                        Text(
                            e,
                            fontSize = 26.sp,
                            modifier = Modifier
                                .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, CircleShape)
                                .clickable(onClickLabel = "React with $e") { onPick(e) }
                                .padding(6.dp),
                        )
                    }
                }
                IconButton(onClick = onMore, modifier = Modifier.size(40.dp)) {
                    Icon(NookIcons.AddCircleOutline, contentDescription = "Any other emoji")
                }
            }
        }
    }
}

/** More emoji to react with, and a box that takes any emoji from the keyboard. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmojiDialog(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("React") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = "",
                    onValueChange = { typed -> Format.firstEmoji(typed)?.let(onPick) },
                    placeholder = { Text("Any emoji from your keyboard") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                FlowRow {
                    for (e in MORE_REACTIONS) {
                        Text(
                            e,
                            fontSize = 26.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(onClickLabel = "React with $e") { onPick(e) }
                                .padding(8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private val MORE_REACTIONS = listOf(
    "🔥", "😍", "🥰", "😘", "🤣", "😊", "😎", "🤩", "🥳", "🤔", "🙄", "😏", "😅", "😭", "😡", "🤯",
    "😱", "🥺", "😴", "🤮", "💀", "👀", "👏", "🙌", "💪", "🤝", "👎", "👌", "✌️", "🫶", "💯", "🎉",
    "💔", "💜", "💙", "💚", "🌹", "✨", "🍕", "☕",
)

// ---------------------------------------------------------------- dialogs

@Composable
fun DeleteDialog(count: Int, canDeleteForBoth: Boolean, onForBoth: () -> Unit, onHere: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (count == 1) "Delete message?" else "Delete $count messages?") },
        text = {
            Column {
                if (canDeleteForBoth) {
                    TextButton(onClick = onForBoth, modifier = Modifier.fillMaxWidth()) { Text("Delete for both of you") }
                }
                TextButton(onClick = onHere, modifier = Modifier.fillMaxWidth()) { Text("Delete on this phone only") }
                if (!canDeleteForBoth) {
                    Text(
                        "Only your own messages can be deleted on both phones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** When a message was sent, reached the relay, arrived and was read. */
@Composable
fun MessageInfoDialog(m: MessageEntity, peerName: String, readReceipts: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Message info") },
        text = {
            Column {
                Text(
                    m.preview().let { if (m.hasMedia && m.body.isNotBlank()) "$it\n${m.body}" else it },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                if (m.outgoing) {
                    InfoRow("Sent", Format.full(m.sentAt))
                    InfoRow("Reached the relay", m.postedAt?.let { Format.full(it) } ?: if (m.status == MessageEntity.PENDING) "Waiting to send" else "Yes")
                    InfoRow(
                        "Delivered",
                        m.deliveredAt?.let { Format.full(it) } ?: when (m.status) {
                            MessageEntity.DELIVERED, MessageEntity.SEEN -> "Yes"
                            else -> "Not confirmed yet"
                        },
                    )
                    InfoRow(
                        "Read by $peerName",
                        m.seenAt?.let { Format.full(it) } ?: when {
                            m.status == MessageEntity.SEEN -> "Yes"
                            else -> "Not yet (or they have read receipts off)"
                        },
                    )
                    if (m.viewOnce) InfoRow("Opened", if (m.opened) "Yes" else "Not yet")
                } else {
                    InfoRow("Sent by $peerName", Format.full(m.sentAt) + "  (their clock)")
                    InfoRow("Arrived", Format.full(m.localAt))
                    InfoRow(
                        "Read by you",
                        m.readAt?.let { Format.full(it) } ?: if (m.status == MessageEntity.READ) "Yes" else "Not yet",
                    )
                    if (!readReceipts) InfoRow("Read receipts", "Off, so they don't see when you read it")
                }
                if (m.edited) InfoRow("Edited", "Yes")
                m.expireAt?.let { InfoRow("Disappears", Format.full(it)) }
                if (m.hasMedia) {
                    val parts = listOfNotNull(
                        humanSize(m.mediaSize).ifBlank { null },
                        if (m.mediaDuration > 0) clock(m.mediaDuration) else null,
                        if (m.mediaWidth > 0) "${m.mediaWidth}×${m.mediaHeight}" else null,
                    )
                    if (parts.isNotEmpty()) InfoRow(kindName(m.kind), parts.joinToString(" · "))
                }
                InfoRow("Encryption", "End-to-end, AES-256-GCM, new key per message")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun kindName(kind: Int) = when (kind) {
    MessageEntity.KIND_PHOTO -> "Photo"
    MessageEntity.KIND_VIDEO -> "Video"
    MessageEntity.KIND_VOICE -> "Voice note"
    else -> "File"
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ScheduledDialog(
    items: List<MessageEntity>,
    onEdit: (MessageEntity) -> Unit,
    onSendNow: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scheduled messages") },
        text = {
            Column {
                if (items.isEmpty()) Text("Nothing scheduled")
                items.forEachIndexed { i, m ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    val at = m.scheduledAt ?: m.sentAt
                    Text(
                        Format.day(at) + ", " + Format.time(at),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(m.body, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Row {
                        TextButton(onClick = { onEdit(m) }) { Text("Edit") }
                        TextButton(onClick = { onSendNow(m.id) }) { Text("Send now") }
                        TextButton(onClick = { onCancel(m.id) }) { Text("Cancel it") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Changes the text or the time of a message that hasn't gone yet. */
@Composable
fun EditScheduledDialog(m: MessageEntity, fits: (String) -> Boolean, onSave: (String, Long) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable(m.id) { mutableStateOf(m.body) }
    var at by rememberSaveable(m.id) { mutableLongStateOf(m.scheduledAt ?: m.sentAt) }
    val ok = remember(text) { fits(text.trim()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit scheduled message") },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    maxLines = 6,
                    isError = !ok,
                    supportingText = if (ok) null else ({ Text("Too long for one message") }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { pickDateTime(context) { at = it } }) {
                    Text(Format.day(at) + ", " + Format.time(at))
                }
            }
        },
        confirmButton = { TextButton(enabled = ok && text.isNotBlank(), onClick = { onSave(text, at) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------------------------------------------------------------- in-chat helpers

@Composable
fun Banner(text: String, action: String, onAction: () -> Unit, onDismiss: (() -> Unit)?) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (onDismiss != null) TextButton(onClick = onDismiss) { Text("Not now") }
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

/** Small centred time between blocks of messages, e.g. "Today 18:12". */
@Composable
fun DayHeader(label: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.55f), RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun DateChip(label: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(50),
        shadowElevation = 1.dp,
        modifier = modifier,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
    }
}

/** Round button that jumps back to the newest message, with a count of what arrived meanwhile. */
@Composable
fun ScrollToBottom(visible: Boolean, unseen: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = visible, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut(), modifier = modifier) {
        Box {
            SmallFloatingActionButton(
                onClick = onClick,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Newest messages") }
            if (unseen > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .graphicsLayer(translationX = 10f, translationY = -10f)
                        .widthIn(min = 20.dp)
                        .height(20.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (unseen > 99) "99+" else unseen.toString(),
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

/** First screen of a new chat: what this space is, and a one-tap hello. */
@Composable
fun EmptyChat(peerName: String, onSayHi: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(72.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("Your nook with $peerName", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Only your two phones can read what's said here. Not the relay, not anyone else.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (hi in listOf("Hi 👋", "Hey ❤️", "Testing 🔒")) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.clickable { onSayHi(hi) },
                ) {
                    Text(hi, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
    }
}

/** Thin bar under the top bar while the relay can't be reached. */
@Composable
fun OfflineStrip(visible: Boolean, text: String) {
    AnimatedVisibility(visible = visible, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Box(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

