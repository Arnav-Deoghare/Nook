package com.arnav.nook.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import com.arnav.nook.appContainer
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import com.arnav.nook.ui.NookIcons
import com.arnav.nook.ui.theme.LocalBubbleColors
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
 * One message. Swipe right to reply; swipe left (anywhere in the chat) to slide every message
 * over and show its time. Double-tap to ❤️. Long-press selects it (the top bar then shows
 * actions, and the reaction bar pops up above it); while anything is selected, taps select or
 * unselect instead of opening things.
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
    /** Shared by every bubble: how far the chat is swiped left to show times (0 or negative, px). */
    reveal: Animatable<Float, AnimationVector1D>,
    /** "Seen", "Delivered", "Sent"… under my newest message; null elsewhere. */
    status: String? = null,
    /** The reaction bar, shown above this bubble while it's the only one selected. */
    reactionBar: (@Composable () -> Unit)? = null,
    /** 0 rounded, 1 tailed (see Settings › Appearance). */
    style: Int = 0,
    /** Every photo of the stack [m] stands for; empty for an ordinary message. */
    stack: List<MessageEntity> = emptyList(),
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val mine = m.outgoing
    val colors = LocalBubbleColors.current

    val fg = if (mine) colors.onMine else colors.onTheirs
    val bubbleBg: Modifier.(Shape) -> Modifier = { s ->
        if (mine) background(Brush.linearGradient(colors.mine), s) else background(colors.theirs, s)
    }
    // 1 to 3 emoji on their own, or a keyboard sticker/GIF without a caption, go without a bubble.
    val emoji = remember(m.body) { Format.emojiOnly(m.body) }
    // An Instagram reel or post link shows as a card instead of a bubble.
    // A reel sent with its preview picture arrives as a photo with the link as its caption.
    val stacked = stack.size > 1
    val reel = remember(m.body, m.deleted, m.kind, m.viewOnce, stacked) {
        val reelPhoto = m.kind == MessageEntity.KIND_PHOTO && !m.viewOnce && !m.isKeyboardImage
        if (m.deleted || stacked || (m.hasMedia && !reelPhoto)) null else InstagramLink.find(m.body)
    }
    // Ordinary photos and videos sit edge to edge, Instagram-style: no bubble around them, and any
    // caption gets its own bubble below. View-once ones keep their bubble.
    val bareMedia = !m.deleted && !m.viewOnce && !m.isKeyboardImage &&
        (m.kind == MessageEntity.KIND_PHOTO || m.kind == MessageEntity.KIND_VIDEO)
    val bare = !m.deleted &&
        ((!m.hasMedia && (emoji > 0 || reel != null)) || (m.isKeyboardImage && m.body.isBlank()) || bareMedia)
    val tailed = style == 1
    val tailWidth = 8.dp
    val big = 22.dp
    val small = 6.dp
    val shape: Shape = when {
        tailed -> TailedBubbleShape(mine, withTail = lastInGroup, radius = 18.dp, tail = tailWidth)
        // Fully rounded; bubbles in a run from the same person hug each other with smaller inner corners.
        mine -> RoundedCornerShape(
            topStart = big,
            topEnd = if (firstInGroup) big else small,
            bottomStart = big,
            bottomEnd = if (lastInGroup) big else small,
        )
        else -> RoundedCornerShape(
            topStart = if (firstInGroup) big else small,
            topEnd = big,
            bottomStart = if (lastInGroup) big else small,
            bottomEnd = big,
        )
    }
    // The tail sits in extra room on its side, so every bubble in the tailed style lines up.
    val padStart = 14.dp + if (tailed && !mine) tailWidth else 0.dp
    val padEnd = 14.dp + if (tailed && mine) tailWidth else 0.dp
    val rowTint by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
            highlighted -> MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
            else -> Color.Transparent
        },
        label = "row-tint",
    )

    val density = LocalDensity.current
    val trigger = with(density) { 64.dp.toPx() }
    val maxDrag = with(density) { 96.dp.toPx() }
    val maxReveal = with(density) { 64.dp.toPx() }
    val drag = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val canReply = !m.deleted && !selectionMode
    val canHeart = !m.deleted && !selectionMode && m.status != MessageEntity.SCHEDULED
    val time = Format.time(m.sentAt)

    Box(
        Modifier
            .fillMaxWidth()
            .background(rowTint)
            .padding(top = if (firstInGroup) 8.dp else 2.dp, bottom = 1.dp)
            .pointerInput(m.id, canReply, selectionMode) {
                if (selectionMode) return@pointerInput
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (armed) actions.onReply(m)
                        armed = false
                        scope.launch { drag.animateTo(0f) }
                        scope.launch { reveal.animateTo(0f) }
                    },
                    onDragCancel = {
                        armed = false
                        scope.launch { drag.animateTo(0f) }
                        scope.launch { reveal.animateTo(0f) }
                    },
                ) { change, amount ->
                    change.consume()
                    if (drag.value <= 0f && (amount < 0f || reveal.value < 0f)) {
                        // Swipe left: slide the whole chat over to show times.
                        val r = (reveal.value + amount).coerceIn(-maxReveal, 0f)
                        scope.launch { reveal.snapTo(r) }
                    } else if (canReply) {
                        // Swipe right: reply.
                        val next = (drag.value + amount).coerceIn(0f, maxDrag)
                        scope.launch { drag.snapTo(next) }
                        if (!armed && next >= trigger) {
                            armed = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        } else if (armed && next < trigger) {
                            armed = false
                        }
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
        if (reveal.value < -1f) {
            Text(
                time,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .offset { IntOffset((reveal.value + maxReveal).roundToInt(), 0) }
                    .padding(end = 12.dp)
                    .alpha((-reveal.value / maxReveal).coerceIn(0f, 1f)),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .offset { IntOffset((drag.value + reveal.value).roundToInt(), 0) }
                .padding(horizontal = 12.dp),
            horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(visible = selectionMode, enter = scaleIn(), exit = scaleOut()) {
                SelectDot(selected)
            }
            if (selectionMode && mine) Spacer(Modifier.weight(1f))
            if (!mine) {
                // Their avatar sits beside the last bubble of each run.
                Box(Modifier.align(Alignment.Bottom).padding(bottom = 2.dp).size(28.dp)) {
                    if (lastInGroup) PeerAvatar(peerName, 28.dp)
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                // A reply shows what it answers above it, as a faded bubble of its own.
                if (m.replyTo != null && !m.deleted) {
                    ReplyContext(quoted, peerName, mine) { if (!selectionMode) actions.onJumpTo(m.replyTo) }
                }
                Column(
                    Modifier
                        // A shared reel or post has its share buttons beside it, so it gets a little more room.
                        .widthIn(max = if (reel != null) 310.dp else 280.dp)
                        .then(if (bare) Modifier else Modifier.bubbleBg(shape))
                        .combinedClickable(
                            onClickLabel = if (selectionMode) "Select or unselect" else null,
                            onLongClickLabel = "Select",
                            onClick = { if (selectionMode) actions.onToggleSelect(m) },
                            onDoubleClick = if (canHeart) {
                                { actions.onReact(m, REACTIONS[0]) }
                            } else null,
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                actions.onToggleSelect(m)
                            },
                        )
                        .semantics {
                            stateDescription = (if (mine) "Sent " else "Received ") + time
                            customActions = listOfNotNull(
                                if (canReply) CustomAccessibilityAction("Reply") { actions.onReply(m); true } else null,
                                if (canHeart) CustomAccessibilityAction("React with ❤️") { actions.onReact(m, REACTIONS[0]); true } else null,
                            )
                        }
                        .then(
                            if (bareMedia) Modifier
                            else if (bare) Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            else Modifier.padding(start = padStart, end = padEnd, top = 9.dp, bottom = 9.dp)
                        )
                ) {
                    if (reactionBar != null) {
                        // Pops up just above the bubble, on the sender's side.
                        Popup(
                            alignment = if (mine) Alignment.TopEnd else Alignment.TopStart,
                            offset = with(density) { IntOffset(0, -64.dp.roundToPx()) },
                        ) { reactionBar() }
                    }
                    if (m.deleted) {
                        Text(
                            if (mine) "You deleted this message" else "Message deleted",
                            color = fg.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        if (m.hasMedia && reel == null) {
                            Box {
                                if (stacked) {
                                    StackContent(
                                        photos = stack,
                                        fg = fg,
                                        onOpen = { actions.onOpenMedia(it) },
                                        onRetry = { failed -> failed.forEach(actions.onRetryMedia) },
                                        onLongPress = {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            actions.onToggleSelect(m)
                                        },
                                    )
                                } else {
                                    MediaContent(
                                        m = m,
                                        fg = fg,
                                        onOpen = { actions.onOpenMedia(m) },
                                        onRetry = { actions.onRetryMedia(m) },
                                    )
                                }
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
                            if (m.body.isNotBlank()) Spacer(Modifier.height(if (bareMedia) 2.dp else 6.dp))
                        }
                        if (reel != null) {
                            ReelCard(
                                link = reel,
                                preview = m.takeIf { it.hasMedia },
                                mine = mine,
                                onOpen = {
                                    when {
                                        selectionMode -> actions.onToggleSelect(m)
                                        m.hasMedia && m.mediaState == MessageEntity.MEDIA_FAILED -> actions.onRetryMedia(m)
                                        else -> openInstagram(context, reel.url)
                                    }
                                },
                                onShare = {
                                    if (selectionMode) actions.onToggleSelect(m) else shareInstagramLink(context, reel)
                                },
                                onRemix = {
                                    if (selectionMode) actions.onToggleSelect(m) else openInstagram(context, reel.url)
                                },
                                onLongPress = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actions.onToggleSelect(m)
                                },
                            )
                            // Whatever the sender wrote with the link goes in a bubble of its own below,
                            // as Instagram does.
                            if (reel.caption.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                LinkedText(
                                    reel.caption,
                                    mine = mine,
                                    fg = fg,
                                    selectionMode = selectionMode,
                                    onSelect = { actions.onToggleSelect(m) },
                                    modifier = Modifier
                                        .bubbleBg(shape)
                                        .padding(start = padStart, end = padEnd, top = 9.dp, bottom = 9.dp),
                                )
                            }
                        } else if (bare && emoji > 0) {
                            Text(
                                m.body.trim(),
                                fontSize = when (emoji) { 1 -> 52.sp; 2 -> 44.sp; else -> 36.sp },
                                lineHeight = when (emoji) { 1 -> 60.sp; 2 -> 52.sp; else -> 44.sp },
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        } else if (!m.hasMedia || m.body.isNotBlank()) {
                            LinkedText(
                                m.body,
                                mine = mine,
                                fg = fg,
                                selectionMode = selectionMode,
                                onSelect = { actions.onToggleSelect(m) },
                                // The caption under an edge-to-edge photo or video, in a bubble of its own.
                                modifier = if (bareMedia) {
                                    Modifier
                                        .bubbleBg(shape)
                                        .padding(start = padStart, end = padEnd, top = 9.dp, bottom = 9.dp)
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                    // No time in the bubble (swipe left for it); only small marks when there's something to say.
                    val edited = m.edited && !m.deleted
                    if (m.starred || m.expireAt != null || edited) {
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
                                Icon(Icons.Filled.Star, "Starred", tint = metaFg.copy(alpha = 0.75f), modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            if (m.expireAt != null) {
                                Icon(NookIcons.Clock, "Disappears", tint = metaFg.copy(alpha = 0.75f), modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            if (edited) {
                                Text("Edited", style = MaterialTheme.typography.labelSmall, color = metaFg.copy(alpha = 0.75f))
                            }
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

                if (status != null) {
                    Text(
                        status,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, end = 4.dp),
                    )
                }
            }
        }
    }
}

/**
 * Their round profile photo, or their initial on the accent gradient if they haven't set one.
 * Tapping it opens their Instagram profile (the Instagram app if installed); with no username
 * it shows a small profile card instead.
 */
@Composable
fun PeerAvatar(name: String, size: Dp, clickable: Boolean = true) {
    val context = LocalContext.current
    val container = context.appContainer
    val photo by container.peerPhoto.collectAsState()
    val instagram by container.settings.peerInstagram.collectAsState()
    var card by remember { mutableStateOf(false) }
    val image = remember(photo) { photo?.asImageBitmap() }
    Avatar(
        name = name,
        image = image,
        size = size,
        modifier = if (clickable) Modifier.clickable(
            onClickLabel = if (instagram.isNotBlank()) "Open $name's Instagram" else "Show $name's profile",
        ) {
            if (instagram.isNotBlank()) openInstagram(context, "https://www.instagram.com/$instagram/") else card = true
        } else Modifier,
    )
    if (card) {
        AlertDialog(
            onDismissRequest = { card = false },
            confirmButton = { TextButton(onClick = { card = false }) { Text("Close") } },
            icon = { Avatar(name, image, 96.dp) },
            title = { Text(name) },
            text = { Text("$name hasn't added an Instagram username in Nook yet.") },
        )
    }
}

/** A round photo, or the initial on the accent gradient. */
@Composable
fun Avatar(
    name: String,
    image: ImageBitmap?,
    size: Dp,
    modifier: Modifier = Modifier,
    description: String = "$name's profile photo",
) {
    val colors = LocalBubbleColors.current
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(colors.mine), CircleShape)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        } else if (name.isBlank()) {
            Icon(Icons.Filled.Person, null, tint = colors.onMine, modifier = Modifier.size(size * 0.55f))
        } else {
            Text(
                name.trim().take(1).uppercase(),
                color = colors.onMine,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Opens an Instagram link: Android hands instagram.com links to the Instagram app when it's
 * installed, otherwise the browser. Tracking parameters (like igsh, which says who shared it)
 * are dropped first.
 */
fun openInstagram(context: android.content.Context, url: String) {
    val clean = url.substringBefore('?').substringBefore('#')
    try {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(clean))
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (e: android.content.ActivityNotFoundException) {
        android.widget.Toast.makeText(context, "No app can open Instagram links", android.widget.Toast.LENGTH_SHORT).show()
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


/**
 * Above a reply: a small caption ("You replied to Sam") and the message it answers as a faded
 * bubble of its own, with a thin bar on the outer edge. Tapping it jumps to the original.
 */
@Composable
private fun ReplyContext(quoted: MessageEntity?, peerName: String, mine: Boolean, onClick: () -> Unit) {
    val colors = LocalBubbleColors.current
    val caption = when {
        quoted == null -> if (mine) "You replied" else "$peerName replied"
        mine && quoted.outgoing -> "Replied to yourself"
        mine -> "You replied to $peerName"
        quoted.outgoing -> "$peerName replied to you"
        else -> "$peerName replied to themselves"
    }
    val unavailable = quoted == null || quoted.deleted
    val text = if (unavailable) "Message unavailable" else quoted!!.preview()
    val thumb = rememberQuoteThumb(quoted)
    val quoteShape = RoundedCornerShape(18.dp)
    val quoteFg = if (quoted?.outgoing == true) colors.onMine else colors.onTheirs

    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier
            .padding(bottom = 2.dp)
            .clearAndSetSemantics {
                contentDescription = "$caption. Reply to: $text"
                if (!unavailable) onClick(label = "Show original") { onClick(); true }
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(NookIcons.Reply, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(3.dp))
        Row(Modifier.height(IntrinsicSize.Min)) {
            val bar = @Composable {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(2.dp))
                )
            }
            if (!mine) { bar(); Spacer(Modifier.width(6.dp)) }
            Box(
                Modifier
                    .widthIn(max = 240.dp)
                    .alpha(0.6f)
                    .clip(quoteShape)
                    .then(
                        if (quoted?.outgoing == true) Modifier.background(Brush.linearGradient(colors.mine), quoteShape)
                        else Modifier.background(colors.theirs, quoteShape)
                    )
                    .clickable(enabled = !unavailable, onClick = onClick),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (thumb != null) {
                        Image(
                            thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.padding(start = 6.dp).size(40.dp).clip(RoundedCornerShape(12.dp)),
                        )
                    }
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (unavailable) quoteFg.copy(alpha = 0.6f) else quoteFg,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            if (mine) { Spacer(Modifier.width(6.dp)); bar() }
        }
    }
}

/**
 * A small picture of a quoted photo, video or reel for reply quotes: the photo itself scaled down
 * once it's on this phone, the tiny preview until then. Null for anything else or view-once.
 */
@Composable
fun rememberQuoteThumb(m: MessageEntity?): ImageBitmap? {
    val container = LocalContext.current.appContainer
    val usable = m?.takeIf {
        !it.deleted && !it.viewOnce && (it.kind == MessageEntity.KIND_PHOTO || it.kind == MessageEntity.KIND_VIDEO)
    }
    val small = remember(usable?.id, usable?.thumb) { container.photos.thumbBitmap(usable?.thumb)?.asImageBitmap() }
    val sharp by androidx.compose.runtime.produceState<ImageBitmap?>(null, usable?.id, usable?.mediaState) {
        value = usable?.takeIf { it.kind == MessageEntity.KIND_PHOTO }
            ?.let { runCatching { container.photos.bitmap(it, full = false) }.getOrNull()?.asImageBitmap() }
    }
    return sharp ?: small
}

/** An Instagram reel or post link found in a message, with whatever else the sender wrote. */
class InstagramLink(
    val url: String,
    val kind: String,
    val account: String?,
    val caption: String,
    /** "reel", "p" or "tv", and the post's code, for building a clean link. */
    val path: String = "reel",
    val code: String = "",
    /** The post's own caption on Instagram, when the sender's phone could get it. */
    val postCaption: String? = null,
) {
    /**
     * The link without tracking parameters, with the poster's username in it when known. The
     * post's own caption, when given, rides along after a # (Instagram never sees what follows a
     * #, and older Nook versions just show it as part of the link).
     */
    fun cleanUrl(user: String? = account, postCaption: String? = null): String =
        "https://www.instagram.com/" + (user?.let { "$it/" } ?: "") + "$path/$code/" +
            (postCaption?.takeIf { it.isNotBlank() }?.let { "#c=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")

    /** What the sender's phone got from Instagram: the picture, the poster and the caption. */
    class Preview(val picture: ByteArray, val author: String?, val caption: String?)

    companion object {
        private val USER = Regex("[A-Za-z0-9._]{1,30}")
        private val CDN = Regex("""^https://[A-Za-z0-9.-]+\.(cdninstagram\.com|fbcdn\.net)/""")
        private val previewClient by lazy {
            okhttp3.OkHttpClient.Builder()
                .connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                .callTimeout(7, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        }

        /** Longest post caption carried with a link; the card shows two lines of it anyway. */
        const val MAX_POST_CAPTION = 120

        /**
         * Asks Instagram's public oEmbed endpoint for a reel's or post's picture, poster and
         * caption, the way any link preview does. Only the sender's phone does this, once, as it
         * sends a link they just opened in Instagram anyway; the picture then travels encrypted
         * like any photo, so the other phone never contacts Instagram. Null if anything fails (no
         * login, offline, private post): the link is then sent as plain text and shows the drawn card.
         */
        suspend fun fetchPreview(link: InstagramLink): Preview? =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val api = "https://www.instagram.com/api/v1/oembed/?url=" +
                        java.net.URLEncoder.encode(link.cleanUrl(null), "UTF-8")
                    val json = previewClient.newCall(okhttp3.Request.Builder().url(api).build()).execute().use { r ->
                        if (!r.isSuccessful) return@runCatching null
                        org.json.JSONObject(r.body?.string() ?: return@runCatching null)
                    }
                    val author = json.optString("author_name").takeIf { USER.matches(it) }
                    val title = json.optString("title").replace(Regex("\\s+"), " ").trim()
                        .takeIf { it.isNotBlank() }
                        ?.let { if (it.length > MAX_POST_CAPTION) it.take(MAX_POST_CAPTION - 1).trimEnd() + "…" else it }
                    val thumb = json.optString("thumbnail_url")
                    if (!CDN.containsMatchIn(thumb)) return@runCatching null
                    val bytes = previewClient.newCall(okhttp3.Request.Builder().url(thumb).build()).execute().use { r ->
                        val body = r.body
                        if (!r.isSuccessful || body == null || body.contentLength() > MAX_PREVIEW_BYTES) return@runCatching null
                        body.bytes()
                    }
                    if (bytes.size > MAX_PREVIEW_BYTES) null else Preview(bytes, author, title)
                }.getOrNull()
            }

        private const val MAX_PREVIEW_BYTES = 3L * 1024 * 1024

        private val LINK = Regex(
            """https?://(?:www\.|m\.)?instagram\.com/(?:([A-Za-z0-9._]{1,30})/)?(reels?|p|tv)/([A-Za-z0-9_-]+)\S*""",
            RegexOption.IGNORE_CASE,
        )

        fun find(text: String): InstagramLink? {
            val m = LINK.find(text) ?: return null
            val kind = when (m.groupValues[2].lowercase()) {
                "p" -> "Post"
                "tv" -> "Video"
                else -> "Reel"
            }
            val account = m.groupValues[1].takeIf { it.isNotBlank() && it.lowercase() !in setOf("reel", "reels", "p", "tv") }
            val caption = text.removeRange(m.range).trim()
            val path = when (m.groupValues[2].lowercase()) { "p" -> "p"; "tv" -> "tv"; else -> "reel" }
            val postCaption = m.value.substringAfter("#c=", "").takeIf { it.isNotBlank() }?.let {
                runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull()
            }?.take(MAX_POST_CAPTION)?.takeIf { it.isNotBlank() }
            return InstagramLink(m.value, kind, account, caption, path, m.groupValues[3], postCaption)
        }
    }
}

/** Hands a shared reel or post's link (without tracking or the carried caption) to another app. */
fun shareInstagramLink(context: android.content.Context, link: InstagramLink) {
    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TEXT, link.cleanUrl())
    context.startActivity(
        android.content.Intent.createChooser(send, "Share ${link.kind.lowercase()}")
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

/**
 * A shared Instagram reel or post, laid out the way Instagram's DMs show them. The picture is the
 * preview the sender's phone fetched and sent encrypted; the receiver never contacts Instagram.
 * Without a picture, an accent-coloured placeholder stands in.
 *
 * A reel (or video) is a tall picture with a play button and a small reel mark in the corner.
 * A post has a header with the poster, the picture, then "username caption" cut to two lines.
 * A send button (share the link out of Nook) and a remix button (open it in Instagram) sit
 * beside the card, on the side away from the sender.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReelCard(
    link: InstagramLink,
    preview: MessageEntity?,
    mine: Boolean,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onRemix: () -> Unit,
    onLongPress: () -> Unit,
) {
    val colors = LocalBubbleColors.current
    val container = LocalContext.current.appContainer
    val full by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, preview?.id, preview?.mediaState, preview?.mediaFile) {
        // While uploading, the sender already has the file, so show it instead of the blurry thumb.
        val loadable = preview?.mediaState == MessageEntity.MEDIA_READY || preview?.mediaState == MessageEntity.MEDIA_UPLOADING
        value = if (preview != null && loadable && preview.mediaFile != null) {
            container.photos.bitmap(preview, full = false)
        } else {
            null
        }
    }
    val small = remember(preview?.id, preview?.thumb) { preview?.let { container.photos.thumbBitmap(it.thumb) } }
    val picture = full ?: small
    val busy = preview != null &&
        (preview.mediaState == MessageEntity.MEDIA_UPLOADING || preview.mediaState == MessageEntity.MEDIA_DOWNLOADING)
    val isPost = link.kind == "Post"
    val cardShape = RoundedCornerShape(20.dp)
    val description = "Instagram ${link.kind.lowercase()}" +
        (link.account?.let { " from @$it" } ?: "") +
        (link.postCaption?.let { ". $it" } ?: "")

    // The picture, or an accent placeholder, with the loading spinner on top.
    val pictureBox: @Composable (Modifier) -> Unit = { mod ->
        Box(
            mod.background(
                MaterialTheme.colorScheme.surfaceContainerHigh
            ),
        ) {
            if (picture != null) {
                Image(
                    picture.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (busy) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.TopEnd).padding(12.dp).size(18.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
            }
            if (!isPost) {
                // Big play button in the middle, and the small reel mark bottom left.
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier.align(Alignment.Center).size(64.dp),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp)
                        .size(24.dp)
                        .background(Color.White.copy(alpha = 0.92f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PlayArrow, null, tint = Color(0xFF3A3A3A), modifier = Modifier.size(16.dp))
                }
                // Whose reel it is, always; without a picture or username, at least what it is.
                val label = link.account?.let { "@$it" } ?: if (picture == null) link.kind else null
                if (label != null) {
                    Text(
                        label,
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall.copy(
                            shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 6f),
                        ),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                    )
                }
            }
        }
    }

    val card: @Composable () -> Unit = {
        if (isPost) {
            Column(
                Modifier
                    .width(250.dp)
                    .clip(cardShape)
                    .background(colors.theirs)
                    .combinedClickable(onClickLabel = "Open on Instagram", onClick = onOpen, onLongClick = onLongPress)
                    .semantics(mergeDescendants = true) { contentDescription = description },
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(link.account ?: "Instagram", null, 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        link.account ?: "Instagram",
                        color = colors.onTheirs,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                pictureBox(Modifier.fillMaxWidth().aspectRatio(4f / 5f))
                link.postCaption?.let { text ->
                    Text(
                        buildAnnotatedString {
                            link.account?.let { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(it) }; append(" ") }
                            append(text)
                        },
                        color = colors.onTheirs,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
                    )
                }
            }
        } else {
            pictureBox(
                Modifier
                    .width(200.dp)
                    .height(300.dp)
                    .clip(cardShape)
                    .combinedClickable(onClickLabel = "Watch on Instagram", onClick = onOpen, onLongClick = onLongPress)
                    .semantics(mergeDescendants = true) { contentDescription = description }
            )
        }
    }

    // Round grey buttons beside the card, centred on it.
    val buttons: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((icon, label, action) in listOf(
                Triple(NookIcons.SendOutline, "Share ${link.kind.lowercase()}", onShare),
                Triple(NookIcons.Remix, "Remix on Instagram", onRemix),
            )) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.theirs)
                        .clickable(onClickLabel = label, onClick = action),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = label, tint = colors.onTheirs, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        if (mine) {
            buttons()
            Spacer(Modifier.width(8.dp))
        }
        card()
        if (!mine) {
            Spacer(Modifier.width(8.dp))
            buttons()
        }
    }
}

/**
 * A message's text with its links tappable. The links take touches before the bubble does, so
 * this passes on what the bubble would have done: a long-press selects the message, and while
 * selecting, a tap on a link selects too instead of opening it.
 */
@Composable
private fun LinkedText(
    body: String,
    mine: Boolean,
    fg: Color,
    selectionMode: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val linkColor = if (mine) fg else MaterialTheme.colorScheme.primary
    val selecting by rememberUpdatedState(selectionMode)
    val select by rememberUpdatedState(onSelect)
    val text = remember(body, linkColor) {
        linkify(body, linkColor) { url -> if (selecting) select() else openLink(context, url) }
    }
    Text(
        text,
        color = fg,
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // Only a link has taken the touch by now; anywhere else the bubble handles it.
                if (!down.isConsumed) return@awaitEachGesture
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation(PointerEventPass.Initial)
                    true
                }
                if (ended == null) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    select()
                    // Keep the rest of the touch from the link, so letting go doesn't open it.
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        },
    )
}

/** Opens a link from a message in the browser (or the mail or phone app). */
fun openLink(context: android.content.Context, url: String) {
    try {
        // Android only recognises lower-case "https", and keyboards like to start with a capital.
        val uri = android.net.Uri.parse(url).normalizeScheme()
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
    } catch (e: Exception) {
        android.widget.Toast.makeText(context, "No app can open this link", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/**
 * Where a web link found at [start] until [end] really ends: without the full stop or bracket of the
 * sentence around it, but with a closing bracket that is its own, as in ".../Foo_(bar)".
 */
fun webLinkEnd(text: String, start: Int, end: Int): Int {
    var e = end
    fun open() = text.substring(start, e).let { s -> s.count { it == '(' } - s.count { it == ')' } }
    if (e < text.length && text[e] == ')' && open() > 0) e++
    while (e > start + 1 && (text[e - 1] in ".,;:!?'\"" || (text[e - 1] == ')' && open() < 0))) e--
    return e
}

/**
 * Makes web links, email addresses and phone numbers in a message tappable. Only how the text is
 * drawn changes: the message itself is sent and stored exactly as it was typed.
 */
fun linkify(text: String, color: Color, onOpen: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    append(text)
    val style = TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline))
    val taken = ArrayList<IntRange>()
    fun add(pattern: java.util.regex.Pattern, toUrl: (String) -> String?) {
        val m = pattern.matcher(text)
        while (m.find()) {
            val end = if (pattern === android.util.Patterns.WEB_URL) webLinkEnd(text, m.start(), m.end()) else m.end()
            val range = m.start() until end
            if (taken.any { it.first < range.last + 1 && range.first < it.last + 1 }) continue
            val url = toUrl(text.substring(m.start(), end)) ?: continue
            taken += range
            addLink(LinkAnnotation.Url(url, style) { onOpen(url) }, m.start(), end)
        }
    }
    add(android.util.Patterns.EMAIL_ADDRESS) { "mailto:$it" }
    add(android.util.Patterns.WEB_URL) { s ->
        when {
            s.startsWith("http://", true) || s.startsWith("https://", true) -> s
            s.contains('.') && !s.contains('@') -> "https://$s"
            else -> null
        }
    }
    add(android.util.Patterns.PHONE) { s -> if (s.count { it.isDigit() } >= 7) "tel:" + s.filter { it.isDigit() || it == '+' } else null }
}

/** What to write under my newest message, Instagram-style, instead of ticks. */
fun statusLabel(status: Int): String = when (status) {
    MessageEntity.PENDING -> "Sending…"
    MessageEntity.SEEN -> "Seen"
    MessageEntity.DELIVERED -> "Delivered"
    MessageEntity.SCHEDULED -> "Scheduled"
    else -> "Sent"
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
