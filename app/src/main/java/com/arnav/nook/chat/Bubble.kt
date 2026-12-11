package com.arnav.nook.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import com.arnav.nook.ui.NookIcons
import com.arnav.nook.util.Format
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val REACTIONS = listOf("❤️", "😂", "😮", "😢", "🙏", "👍")

/** Everything a bubble can ask the chat screen to do. Message actions live in the selection bar. */
class BubbleActions(
    val onReply: (MessageEntity) -> Unit,
    val onReact: (MessageEntity, String) -> Unit,
    val onJumpTo: (String) -> Unit,
    val onOpenMedia: (MessageEntity) -> Unit,
    val onRetryMedia: (MessageEntity) -> Unit,
    /** Long-press, or a tap while something is already selected. */
    val onToggleSelect: (MessageEntity) -> Unit,
)

@Composable
fun SystemNotice(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(12.dp)) {
            Text(
                text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * One message. Swipe right to reply. Long-press selects it (the top bar then shows actions);
 * while anything is selected, taps select or unselect instead of opening things.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Bubble(
    m: MessageEntity,
    quoted: MessageEntity?,
    peerName: String,
    firstInGroup: Boolean,
    lastInGroup: Boolean,
    highlighted: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    actions: BubbleActions,
    /** 0 rounded, 1 tailed (see Settings › Appearance). */
    style: Int = 0,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val mine = m.outgoing

    val bg = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val fg = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    // 1 to 3 emoji on their own, or a keyboard sticker/GIF without a caption, go without a bubble.
    val emoji = remember(m.body) { Format.emojiOnly(m.body) }
    val bare = !m.deleted && m.replyTo == null &&
        ((!m.hasMedia && emoji > 0) || (m.isKeyboardImage && m.body.isBlank()))
    val tailed = style == 1
    val tailWidth = 8.dp
    val shape: Shape = when {
        tailed -> TailedBubbleShape(mine, withTail = lastInGroup, radius = 18.dp, tail = tailWidth)
        // Bubbles in a run from the same person tuck their inner corners together; the last one gets the point.
        mine -> RoundedCornerShape(
            topStart = 18.dp,
            topEnd = if (firstInGroup) 18.dp else 6.dp,
            bottomStart = 18.dp,
            bottomEnd = if (lastInGroup) 4.dp else 6.dp,
        )
        else -> RoundedCornerShape(
            topStart = if (firstInGroup) 18.dp else 6.dp,
            topEnd = 18.dp,
            bottomStart = if (lastInGroup) 4.dp else 6.dp,
            bottomEnd = 18.dp,
        )
    }
    // The tail sits in extra room on its side, so every bubble in the tailed style lines up.
    val padStart = 12.dp + if (tailed && !mine) tailWidth else 0.dp
    val padEnd = 12.dp + if (tailed && mine) tailWidth else 0.dp
    val rowTint by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            highlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
            else -> Color.Transparent
        },
        label = "row-tint",
    )

    // Swipe right to reply.
    val density = LocalDensity.current
    val trigger = with(density) { 64.dp.toPx() }
    val maxDrag = with(density) { 96.dp.toPx() }
    val drag = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val canSwipe = !m.deleted && !selectionMode

    Box(
        Modifier
            .fillMaxWidth()
            .background(rowTint)
            .padding(top = if (firstInGroup) 8.dp else 2.dp, bottom = 1.dp)
            .pointerInput(m.id, canSwipe) {
                if (!canSwipe) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (armed) actions.onReply(m)
                        armed = false
                        scope.launch { drag.animateTo(0f) }
                    },
                    onDragCancel = {
                        armed = false
                        scope.launch { drag.animateTo(0f) }
                    },
                ) { change, amount ->
                    change.consume()
                    val next = (drag.value + amount).coerceIn(0f, maxDrag)
                    scope.launch { drag.snapTo(next) }
                    if (!armed && next >= trigger) {
                        armed = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    } else if (armed && next < trigger) {
                        armed = false
                    }
                }
            },
    ) {
        if (drag.value > 4f) {
            Icon(
                NookIcons.Reply,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp)
                    .size(22.dp)
                    .alpha((drag.value / trigger).coerceIn(0f, 1f)),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset(drag.value.roundToInt(), 0) }
                .padding(horizontal = 12.dp),
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(visible = selectionMode, enter = scaleIn(), exit = scaleOut()) {
                SelectDot(selected)
            }
            if (selectionMode && mine) Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                Column(
                    Modifier
                        .widthIn(max = 300.dp)
                        .then(if (bare) Modifier else Modifier.background(bg, shape))
                        .combinedClickable(
                            onClickLabel = if (selectionMode) "Select or unselect" else null,
                            onLongClickLabel = "Select",
                            onClick = { if (selectionMode) actions.onToggleSelect(m) },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                actions.onToggleSelect(m)
                            },
                        )
                        .semantics {
                            if (canSwipe) {
                                customActions = listOf(
                                    CustomAccessibilityAction("Reply") { actions.onReply(m); true },
                                )
                            }
                        }
                        .then(
                            if (bare) Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            else Modifier.padding(start = padStart, end = padEnd, top = 8.dp, bottom = 8.dp)
                        )
                ) {
                    if (m.replyTo != null && !m.deleted) {
                        Quote(quoted, peerName, fg) { if (!selectionMode) actions.onJumpTo(m.replyTo) }
                        Spacer(Modifier.height(6.dp))
                    }
                    if (m.deleted) {
                        Text(
                            if (mine) "You deleted this message" else "Message deleted",
                            color = fg.copy(alpha = 0.6f),
                            fontStyle = FontStyle.Italic,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        if (m.hasMedia) {
                            Box {
                                MediaContent(
                                    m = m,
                                    fg = fg,
                                    onOpen = { actions.onOpenMedia(m) },
                                    onRetry = { actions.onRetryMedia(m) },
                                )
                                // While selecting, a tap on the media selects instead of opening it.
                                if (selectionMode) {
                                    Box(
                                        Modifier
                                            .matchParentSize()
                                            .combinedClickable(
                                                onClick = { actions.onToggleSelect(m) },
                                                onLongClick = { actions.onToggleSelect(m) },
                                            )
                                    )
                                }
                            }
                            if (m.body.isNotBlank()) Spacer(Modifier.height(6.dp))
                        }
                        if (bare && emoji > 0) {
                            Text(
                                m.body.trim(),
                                fontSize = when (emoji) { 1 -> 52.sp; 2 -> 44.sp; else -> 36.sp },
                                lineHeight = when (emoji) { 1 -> 60.sp; 2 -> 52.sp; else -> 44.sp },
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        } else if (!m.hasMedia || m.body.isNotBlank()) {
                            Text(m.body, color = fg, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    // Without a bubble, the time and ticks sit on a small pill so they stay readable on any wallpaper.
                    val metaFg = if (bare) MaterialTheme.colorScheme.onSurface else fg
                    Row(
                        Modifier
                            .align(Alignment.End)
                            .padding(top = 2.dp)
                            .then(
                                if (bare) Modifier
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f), RoundedCornerShape(50))
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                                else Modifier
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (m.starred) {
                            Icon(Icons.Filled.Star, null, tint = metaFg.copy(alpha = 0.75f), modifier = Modifier.size(11.dp))
                            Spacer(Modifier.width(3.dp))
                        }
                        if (m.expireAt != null) {
                            Icon(NookIcons.Clock, null, tint = metaFg.copy(alpha = 0.75f), modifier = Modifier.size(11.dp))
                            Spacer(Modifier.width(3.dp))
                        }
                        val meta = (if (m.edited && !m.deleted) "edited · " else "") + Format.time(m.sentAt)
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = metaFg.copy(alpha = 0.75f))
                        if (mine && !m.deleted) {
                            Spacer(Modifier.width(4.dp))
                            Ticks(m.status, metaFg)
                        }
                    }
                }

                val reactions = listOfNotNull(m.theirReaction, m.myReaction)
                AnimatedVisibility(visible = reactions.isNotEmpty() && !m.deleted, enter = scaleIn(), exit = scaleOut()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(50),
                        tonalElevation = 2.dp,
                        modifier = Modifier
                            .offset(y = (-6).dp)
                            .padding(horizontal = 8.dp)
                            .border(1.dp, MaterialTheme.colorScheme.background, RoundedCornerShape(50))
                            .clickable(enabled = m.myReaction != null && !selectionMode) {
                                m.myReaction?.let { actions.onReact(m, it) }
                            },
                    ) {
                        val label = if (reactions.size == 2 && reactions[0] == reactions[1]) {
                            reactions[0] + " 2"
                        } else {
                            reactions.distinct().joinToString(" ")
                        }
                        Text(
                            label,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .semantics { contentDescription = "Reactions: " + reactions.joinToString(", ") },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectDot(selected: Boolean) {
    Box(
        Modifier
            .padding(end = 10.dp)
            .size(22.dp)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun Quote(quoted: MessageEntity?, peerName: String, fg: Color, onClick: () -> Unit) {
    val author = when {
        quoted == null -> ""
        quoted.outgoing -> "You"
        else -> peerName
    }
    val text = when {
        quoted == null -> "Original message not available"
        quoted.deleted -> "Message deleted"
        else -> quoted.preview()
    }
    Row(
        Modifier
            .height(IntrinsicSize.Min)
            .background(fg.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
            .clickable(enabled = quoted != null, onClick = onClick)
            .padding(end = 8.dp)
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
        )
        Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
            if (author.isNotEmpty()) {
                Text(author, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = fg.copy(alpha = 0.75f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Clock while waiting, one tick once the relay has it, two coloured ticks once they've read it. */
@Composable
private fun Ticks(status: Int, fg: Color) {
    val tint = if (status == MessageEntity.SEEN) MaterialTheme.colorScheme.primary else fg.copy(alpha = 0.7f)
    val icon = when (status) {
        MessageEntity.PENDING -> NookIcons.Clock
        MessageEntity.SENT -> Icons.Filled.Done
        else -> NookIcons.DoneAll
    }
    val label = when (status) {
        MessageEntity.PENDING -> "Sending"
        MessageEntity.SENT -> "Sent"
        MessageEntity.SEEN -> "Read"
        MessageEntity.SCHEDULED -> "Scheduled"
        else -> "Sent"
    }
    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(15.dp))
}

/**
 * The "tailed" bubble style: a rounded bubble with a small curved tail at the bottom corner on
 * the sender's side. Only the last bubble of a run shows the tail; the room for it is always
 * reserved so a run of bubbles lines up.
 */
class TailedBubbleShape(
    private val mine: Boolean,
    private val withTail: Boolean,
    private val radius: Dp,
    private val tail: Dp,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(size.height / 2f)
        val t = with(density) { tail.toPx() }
        val w = size.width
        val h = size.height
        val left = if (mine) 0f else t
        val right = if (mine) w - t else w
        val tailCorner = if (withTail) CornerRadius.Zero else CornerRadius(r, r)
        val body = Path().apply {
            addRoundRect(
                RoundRect(
                    left = left, top = 0f, right = right, bottom = h,
                    topLeftCornerRadius = CornerRadius(r, r),
                    topRightCornerRadius = CornerRadius(r, r),
                    bottomRightCornerRadius = if (mine) tailCorner else CornerRadius(r, r),
                    bottomLeftCornerRadius = if (mine) CornerRadius(r, r) else tailCorner,
                )
            )
        }
        if (!withTail) return Outline.Generic(body)
        val rise = minOf(h * 0.6f, r * 1.1f)
        val tailPath = Path().apply {
            if (mine) {
                moveTo(right, h - rise)
                quadraticBezierTo(right, h, w, h)
                lineTo(right - r, h)
                lineTo(right, h - rise)
            } else {
                moveTo(left, h - rise)
                quadraticBezierTo(left, h, 0f, h)
                lineTo(left + r, h)
                lineTo(left, h - rise)
            }
            close()
        }
        val outline = Path()
        outline.op(body, tailPath, PathOperation.Union)
        return Outline.Generic(outline)
    }
}
