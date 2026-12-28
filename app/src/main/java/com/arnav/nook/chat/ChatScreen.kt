package com.arnav.nook.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arnav.nook.BubbleActivity
import com.arnav.nook.Connection
import com.arnav.nook.Draft
import androidx.compose.runtime.snapshotFlow
import com.arnav.nook.transport.DirectLink
import com.arnav.nook.appContainer
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.Klipy
import com.arnav.nook.data.PhotoStore
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.data.db.groupId
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import com.arnav.nook.data.db.progress
import com.arnav.nook.transport.Notifications
import com.arnav.nook.transport.Updater
import com.arnav.nook.ui.NookIcons
import com.arnav.nook.ui.theme.ChatWallpaper
import com.arnav.nook.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row in the list: a day header, a notice or a message. Newest first, because the list is reversed. */
private sealed class ChatRow {
    abstract val key: String
    class Day(val label: String, override val key: String) : ChatRow()
    class Notice(val m: MessageEntity) : ChatRow() {
        override val key: String get() = m.id
    }
    /** A message, or a stack of photos: then [m] stands for all of [stack]. */
    class Msg(
        val m: MessageEntity,
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
        val day: String,
        val stack: List<MessageEntity> = emptyList(),
    ) : ChatRow() {
        override val key: String get() = m.groupId
        val all: List<MessageEntity> get() = stack.ifEmpty { listOf(m) }
    }

    fun holds(id: String): Boolean = key == id || (this is Msg && all.any { it.id == id })
}

/** What a stack looks like as one message: its first photo, with whatever reactions any of them got. */
private fun leadOf(stack: List<MessageEntity>): MessageEntity = stack.first().copy(
    status = stack.minBy { it.progress }.status,
    myReaction = stack.firstNotNullOfOrNull { it.myReaction },
    theirReaction = stack.firstNotNullOfOrNull { it.theirReaction },
)

/** A new day, or an hour or more of quiet, starts a new block with its own small time label. */
private fun newBlock(a: MessageEntity, b: MessageEntity): Boolean =
    Format.dayKey(a.localAt) != Format.dayKey(b.localAt) || b.localAt - a.localAt >= 60 * 60 * 1000L

private fun buildRows(all: List<MessageEntity>): List<ChatRow> {
    // Photos of one stack become a single row, where the first of them arrived. Deleted ones drop out
    // of the stack, unless that would leave nothing.
    val stacks = all.filter { it.stackId != null }.groupBy { it.groupId }.mapValues { (_, photos) ->
        val kept = photos.filter { !it.deleted }.ifEmpty { photos.take(1) }
        kept.sortedBy { it.stackIndex }
    }
    val messages = all.distinctBy { it.groupId }.map { m -> stacks[m.stackId]?.let(::leadOf) ?: m }
    val out = ArrayList<ChatRow>(messages.size + 8)
    var dayLabel = ""
    for ((i, m) in messages.withIndex()) {
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        dayLabel = Format.day(m.localAt)
        if (prev == null || newBlock(prev, m)) {
            out.add(ChatRow.Day("$dayLabel ${Format.time(m.localAt)}", "ts-${m.id}"))
        }
        if (m.system) {
            out.add(ChatRow.Notice(m))
            continue
        }
        val first = prev == null || prev.system || prev.outgoing != m.outgoing || newBlock(prev, m)
        val last = next == null || next.system || next.outgoing != m.outgoing || newBlock(m, next)
        out.add(ChatRow.Msg(m, first, last, dayLabel, stacks[m.stackId].orEmpty()))
    }
    out.reverse()
    return out
}

@Composable
fun ChatScreen(
    peer: PeerEntity,
    jumpTo: String?,
    onJumpHandled: () -> Unit,
    onOpenSettings: () -> Unit,
    onShowMyCode: () -> Unit,
    onSearch: () -> Unit,
    onStarred: () -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val chat = container.chat
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    val allMessages by chat.chatMessages.collectAsState(initial = null)
    val scheduled by chat.scheduledMessages.collectAsState(initial = emptyList())
    val connection by container.connection.collectAsState()
    val laptopConnected by container.laptopConnected.collectAsState()
    val laptopConfirmed by container.settings.laptopConfirmed.collectAsState()
    val directState by container.direct.state.collectAsState()
    val showConnectionType by container.settings.showConnectionType.collectAsState()
    val sendProblem by container.sendProblem.collectAsState()
    val readReceipts by container.settings.readReceipts.collectAsState()
    val askedBattery by container.settings.askedBattery.collectAsState()
    val chatVisible by container.chatVisible.collectAsState()
    val typingUntil by container.peerTypingUntil.collectAsState()
    val bubbleStyle by container.settings.bubbleStyle.collectAsState()
    val wallpaper by container.settings.wallpaper.collectAsState()
    // The header's bell: message notifications hidden completely for an hour.
    val muteUntil by container.settings.hideUntil.collectAsState()
    var muteTick by remember { mutableStateOf(System.currentTimeMillis()) }
    val muted = muteUntil > muteTick
    LaunchedEffect(muteUntil) {
        muteTick = System.currentTimeMillis()
        if (muteUntil in (muteTick + 1) until Long.MAX_VALUE) {
            delay(muteUntil - muteTick)
            muteTick = System.currentTimeMillis()
        }
    }
    val wallpaperPhoto by container.wallpaperPhoto.collectAsState()
    val wallpaperImage = remember(wallpaperPhoto) { wallpaperPhoto?.asImageBitmap() }
    val dark by container.settings.dark.collectAsState()
    val myPet by container.settings.myPet.collectAsState()
    val peerPet by container.settings.peerPet.collectAsState()
    // The messages stop above the pets, so a pet never covers one.
    val petRoom = if (hasPet(myPet, peerPet)) PetStripHeight else 0.dp

    // A slow clock so disappearing messages vanish on time, plus a wake-up when "typing…" runs out.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(typingUntil) {
        now = System.currentTimeMillis()
        val wait = typingUntil - now
        if (wait > 0) {
            delay(wait + 50)
            now = System.currentTimeMillis()
        }
    }
    val loaded = allMessages != null
    val messages = remember(allMessages, now) {
        val t = System.currentTimeMillis()
        allMessages.orEmpty().filter { m -> m.expireAt.let { it == null || it > t } }
    }
    val byId = remember(messages) { messages.associateBy { it.id } }
    val peerTyping = typingUntil > now

    // Offline strip only after a few seconds, so a quick reconnect doesn't flash it.
    var showOffline by remember { mutableStateOf(false) }
    LaunchedEffect(connection) {
        showOffline = false
        if (connection != Connection.CONNECTED) {
            delay(4_000)
            showOffline = true
        }
    }

    // Track whether the chat is actually on screen.
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryOk by remember { mutableStateOf(isIgnoringBattery(context)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    container.chatVisible.value = true
                    // In a chat bubble the notification *is* the bubble, so leave it be.
                    if (context !is BubbleActivity) Notifications.cancelMessages(context)
                    batteryOk = isIgnoringBattery(context)
                }
                Lifecycle.Event.ON_PAUSE -> container.chatVisible.value = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            container.chatVisible.value = true
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            container.chatVisible.value = false
        }
    }

    // Keeps the conversation shortcut (launcher long-press, notifications, bubbles) named right.
    LaunchedEffect(peer.name) { Notifications.publishShortcut(context, peer.name) }

    // Anything new while we're looking at it counts as read.
    LaunchedEffect(messages.size, chatVisible) {
        if (chatVisible && messages.any { !it.outgoing && it.status == MessageEntity.UNREAD }) {
            if (chat.markRead(readReceipts)) container.kickOutbox()
        }
    }

    // Ask for notification permission once (Android 13+).
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val rows = remember(messages) { buildRows(messages) }
    // "Seen" / "Sent" goes under my newest message, while it's the newest in the chat.
    val statusFor = remember(messages) {
        messages.lastOrNull { !it.system }?.takeIf { it.outgoing && !it.deleted }
    }
    // The pets notice when either of these moves on.
    val lastReceivedAt = remember(messages) { messages.lastOrNull { !it.system && !it.outgoing }?.localAt ?: 0L }
    val lastSentAt = remember(messages) { messages.lastOrNull { !it.system && it.outgoing }?.localAt ?: 0L }
    // Swiping the chat left slides every message over to show its time.
    val reveal = remember { Animatable(0f) }
    val listState = rememberLazyListState()
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }

    // New messages: follow along if you're at the bottom (or it's yours); otherwise count them on the button.
    var unseen by remember { mutableIntStateOf(0) }
    var lastSeenId by remember { mutableStateOf<String?>(null) }
    // The photos of a stack count as one new message.
    LaunchedEffect(messages.lastOrNull()?.groupId) {
        val newest = messages.lastOrNull() ?: return@LaunchedEffect
        val first = lastSeenId == null
        if (lastSeenId != null && lastSeenId != newest.groupId) {
            if (atBottom || newest.outgoing) listState.animateScrollToItem(0) else unseen++
        } else if (first && jumpTo == null) {
            listState.scrollToItem(0)
        }
        lastSeenId = newest.groupId
    }
    LaunchedEffect(atBottom) { if (atBottom) unseen = 0 }

    // The date of what's on screen floats at the top while you scroll.
    val floatingDay by remember(rows) {
        derivedStateOf {
            val top = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf null
            (rows.getOrNull(top) as? ChatRow.Msg)?.day
        }
    }

    // Jump to a message picked from search, starred, or a reply quote, and flash it.
    var highlighted by remember { mutableStateOf<String?>(null) }
    val jump: (String) -> Unit = { id ->
        val index = rows.indexOfFirst { it.holds(id) }
        if (index < 0) {
            Toast.makeText(context, "That message is no longer here", Toast.LENGTH_SHORT).show()
        } else {
            scope.launch {
                listState.animateScrollToItem(index)
                // Lift it from the bottom edge to about a third of the way up, so it's easy to spot.
                val lift = listState.layoutInfo.viewportSize.height / 3f
                if (index > 0 && lift > 0f) listState.animateScrollBy(-lift)
                // Two soft flashes.
                repeat(2) {
                    highlighted = rows[index].key
                    delay(550)
                    highlighted = null
                    delay(250)
                }
            }
        }
    }
    LaunchedEffect(jumpTo, rows.size) {
        if (jumpTo != null && rows.isNotEmpty()) {
            jump(jumpTo)
            onJumpHandled()
        }
    }

    // Kept in the container too, because this screen goes away while Settings, Search or the app lock shows.
    var draft by rememberSaveable { mutableStateOf(container.draft.text) }
    var replyingToId by rememberSaveable { mutableStateOf(container.draft.replyingTo) }
    var editingId by rememberSaveable { mutableStateOf(container.draft.editing) }
    LaunchedEffect(Unit) {
        snapshotFlow { Draft(draft, replyingToId, editingId) }.collect { container.draft = it }
    }
    val replyingTo = replyingToId?.let { byId[it] }
    val editing = editingId?.let { byId[it] }
    // Long texts go as several messages; an edit has to stay one.
    val partCount = remember(draft, replyingToId, editingId) {
        if (chat.fits(draft.trim(), replyingToId)) 1 else if (editingId != null) 0 else chat.parts(draft, replyingToId).size
    }
    val tooLong = partCount == 0 || partCount > ChatRepository.MAX_PARTS
    val neverHeardBack = loaded && messages.isNotEmpty() && messages.none { !it.outgoing && !it.system }
    var showScheduled by remember { mutableStateOf(false) }
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }
    // Set while the viewer was opened from a stack: it then swipes through that stack only.
    var viewingStack by rememberSaveable { mutableStateOf<String?>(null) }
    // Photos, files and links, opened by tapping their name at the top.
    var sharedOpen by rememberSaveable { mutableStateOf(false) }

    // ---------------------------------------------------------------- selection
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    // A stack is selected as one message, by the photo that stands for it.
    val selectable = remember(rows) { rows.filterIsInstance<ChatRow.Msg>().associateBy { it.m.id } }
    LaunchedEffect(selectable) { selectedIds = selectedIds.filterTo(HashSet()) { it in selectable } }
    val selectedRows = remember(selectedIds, selectable) { selectedIds.mapNotNull { selectable[it] }.sortedBy { it.m.localAt } }
    val selected = remember(selectedRows) { selectedRows.map { it.m } }
    var confirmDelete by remember { mutableStateOf(false) }
    var infoFor by remember { mutableStateOf<String?>(null) }
    // The message to react to with any emoji, and the scheduled one being changed.
    var emojiFor by remember { mutableStateOf<String?>(null) }
    var editScheduledId by rememberSaveable { mutableStateOf<String?>(null) }
    val clearSelection = { selectedIds = emptySet() }

    BackHandler(enabled = selectedIds.isNotEmpty()) { clearSelection() }
    BackHandler(enabled = selectedIds.isEmpty() && (replyingToId != null || editingId != null)) {
        if (editingId != null) draft = ""
        replyingToId = null
        editingId = null
    }

    // In a stack, a reaction changes where it already is, or else goes on the photo standing for the stack.
    val reactionTarget: (String) -> String = { id ->
        selectable[id]?.stack?.firstOrNull { it.myReaction != null }?.id ?: id
    }
    val actions = remember(rows) {
        BubbleActions(
            onReply = { m -> editingId = null; replyingToId = m.id },
            onReact = { m, e ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch { chat.react(reactionTarget(m.id), e); container.kickOutbox() }
            },
            onJumpTo = jump,
            onOpenMedia = { m -> viewingStack = m.stackId; viewingId = m.id },
            onRetryMedia = { m ->
                scope.launch {
                    if (m.mediaState != MessageEntity.MEDIA_GONE) {
                        chat.retryUpload(m.id)
                        container.kickMedia()
                    } else if (m.mediaError != MessageEntity.GONE_LOST && chat.askAgain(m.id)) {
                        container.kickOutbox()
                        Toast.makeText(context, "Asked ${peer.name} to send it again", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onToggleSelect = { m ->
                if (!m.system) {
                    selectedIds = if (m.id in selectedIds) selectedIds - m.id else selectedIds + m.id
                }
            },
        )
    }

    // ---------------------------------------------------------------- photos, video, files
    var cameraOpen by remember { mutableStateOf(false) }
    val photoSource by container.pickedPhoto.collectAsState()
    // The keyboard goes away whenever a photo, the camera, the gallery or the file picker opens.
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val hideKeyboard = {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    LaunchedEffect(cameraOpen, photoSource, viewingId) {
        if (cameraOpen || photoSource != null || viewingId != null) hideKeyboard()
    }
    // Two or more picked photos, waiting to be sent as one stack.
    val photoStack by container.pickedStack.collectAsState()
    val pickContract = remember { ActivityResultContracts.PickMultipleVisualMedia(ChatRepository.MAX_STACK) }
    val pickPhoto = rememberLauncherForActivityResult(pickContract) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val (videos, photos) = uris.partition { context.contentResolver.getType(it).orEmpty().startsWith("video") }
        when {
            photos.isEmpty() -> container.pickedPhoto.value = PhotoSource.Video(videos.first())
            photos.size == 1 -> container.pickedPhoto.value = PhotoSource.Gallery(photos.first())
            // Older phones fall back to a picker that ignores the limit.
            else -> container.pickedStack.value = photos.take(ChatRepository.MAX_STACK)
        }
        val note = when {
            videos.isNotEmpty() && uris.size > 1 -> "Videos go one at a time, so " + if (photos.isEmpty()) "only the first was picked" else "only the photos were picked"
            photos.size > ChatRepository.MAX_STACK -> "Only the first ${ChatRepository.MAX_STACK} photos were picked"
            else -> null
        }
        if (note != null) Toast.makeText(context, note, Toast.LENGTH_LONG).show()
    }
    val launchGallery = {
        hideKeyboard()
        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    // Something shared to Nook from another app (a reel link, text, a photo or video): ready to send.
    val share by container.incomingShare.collectAsState()
    LaunchedEffect(share) {
        val s = share ?: return@LaunchedEffect
        container.incomingShare.value = null
        val uri = s.uri
        val mime = s.mime.orEmpty()
        if (uri != null && (mime.startsWith("image") || mime.startsWith("video"))) {
            container.pickedPhoto.value = if (mime.startsWith("video")) PhotoSource.Video(uri) else PhotoSource.Gallery(uri)
        }
        s.text?.let { t -> draft = if (draft.isBlank()) t else draft.trimEnd() + " " + t }
    }
    val pendingFile by container.pickedFile.collectAsState()
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val info = describeFile(context, uri)
            if (info.size > ChatRepository.maxMediaBytes()) {
                Toast.makeText(context, ChatRepository.tooBigText(), Toast.LENGTH_LONG).show()
            } else {
                container.pickedFile.value = info
            }
        }
    }

    // ---------------------------------------------------------------- voice notes
    val recorder = container.voiceRecorder
    val recElapsed by recorder.elapsed.collectAsState()
    val recLevel by recorder.level.collectAsState()
    var recording by remember { mutableStateOf(false) }
    var recLocked by remember { mutableStateOf(false) }
    val laptopSetup by container.settings.laptop.collectAsState()
    val call by container.calls.state.collectAsState()
    val startCall = rememberCallStarter()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Toast.makeText(
            context,
            if (granted) "Now hold the mic to record" else "Microphone access is needed for voice notes",
            Toast.LENGTH_SHORT,
        ).show()
    }
    fun finishVoice() {
        val result = recorder.stop()
        recording = false
        recLocked = false
        if (result == null) {
            Toast.makeText(context, "Hold to record, let go to send", Toast.LENGTH_SHORT).show()
            return
        }
        val replyId = replyingToId
        replyingToId = null
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        scope.launch {
            chat.sendMedia(
                ChatRepository.MediaOut(
                    MessageEntity.KIND_VOICE, result.bytes,
                    durationMs = result.durationMs, mime = "audio/mp4", waveform = result.waveform,
                ),
                caption = "", viewOnce = false, replyTo = replyId,
            )
            container.kickMedia()
        }
    }
    DisposableEffect(Unit) { onDispose { recorder.cancel(); container.voicePlayer.stop() } }
    val voiceUi = VoiceUi(
        recording = recording,
        locked = recLocked,
        elapsedMs = recElapsed,
        level = recLevel,
        onStart = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                micPermission.launch(Manifest.permission.RECORD_AUDIO)
                false
            } else {
                container.voicePlayer.stop()
                val ok = recorder.start(scope)
                if (ok) {
                    recording = true
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                } else {
                    Toast.makeText(context, "Couldn't start the microphone", Toast.LENGTH_SHORT).show()
                }
                ok
            }
        },
        onRelease = { finishVoice() },
        onCancel = {
            recorder.cancel()
            recording = false
            recLocked = false
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        },
        onLock = {
            recLocked = true
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        },
        onSendLocked = { finishVoice() },
    )

    fun sendText(text: String) {
        scope.launch {
            if (chat.send(text)) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                container.kickOutbox()
            }
        }
    }

    // ---------------------------------------------------------------- layout
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            AnimatedContent(
                targetState = selectedIds.isNotEmpty(),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "topbar",
            ) { selecting ->
                if (selecting) {
                    val single = selected.singleOrNull()
                    SelectionBar(
                        SelectionActions(
                            count = selected.size,
                            canReply = single != null && !single.deleted,
                            allStarred = selected.isNotEmpty() && selected.all { it.starred },
                            canCopy = selected.any { !it.deleted && it.body.isNotBlank() },
                            canEdit = single != null && single.outgoing && !single.deleted && !single.viewOnce &&
                                (single.body.isNotBlank() || single.hasMedia),
                            canInfo = single != null,
                            canShare = selected.any { !it.deleted && !it.viewOnce },
                            canSave = single != null && single.hasMedia && !single.viewOnce &&
                                selectedRows.single().all.any { it.mediaState == MessageEntity.MEDIA_READY && it.mediaFile != null },
                            onClose = clearSelection,
                            onReply = {
                                single?.let { editingId = null; replyingToId = it.id }
                                clearSelection()
                            },
                            onStar = {
                                val target = !selected.all { it.starred }
                                val ids = selected.map { it.id }
                                scope.launch { ids.forEach { chat.setStar(it, target) } }
                                clearSelection()
                            },
                            onCopy = {
                                copyMessages(context, selected, peer.name)
                                clearSelection()
                            },
                            onDelete = { confirmDelete = true },
                            onEdit = {
                                single?.let { replyingToId = null; editingId = it.id; draft = it.body }
                                clearSelection()
                            },
                            onInfo = {
                                infoFor = single?.id
                                clearSelection()
                            },
                            onShare = {
                                val list = selectedRows.flatMap { it.all }
                                clearSelection()
                                scope.launch { shareMessages(context, list) }
                            },
                            onSave = {
                                val m = single
                                val stack = selectedRows.singleOrNull()?.stack.orEmpty()
                                clearSelection()
                                if (stack.size > 1) {
                                    scope.launch {
                                        val saved = stack.count { container.photos.saveToPhone(it) }
                                        Toast.makeText(context, "Saved $saved of ${stack.size} photos", Toast.LENGTH_SHORT).show()
                                    }
                                } else if (m != null) {
                                    scope.launch {
                                        val ok = container.photos.saveToPhone(m)
                                        Toast.makeText(context, if (ok) savedMessage(m) else "Couldn't save", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    )
                } else {
                    val viaLaptop = laptopConnected && laptopConfirmed == container.settings.laptopKey(peer.pairedAt)
                    ChatTopBar(
                        name = peer.name,
                        status = when {
                            showConnectionType -> when {
                                directState == DirectLink.State.DIRECT -> "Direct"
                                directState == DirectLink.State.CONNECTING -> if (viaLaptop) "Laptop · going direct…" else "Relay · going direct…"
                                viaLaptop -> "Laptop"
                                connection == Connection.CONNECTED -> "Relay"
                                else -> "Offline"
                            } + (sendProblem?.let { " · $it" } ?: "")
                            sendProblem != null -> sendProblem.orEmpty()
                            directState == DirectLink.State.DIRECT -> "End-to-end encrypted"
                            connection == Connection.CONNECTED -> "End-to-end encrypted"
                            connection == Connection.CONNECTING -> "Connecting…"
                            else -> "Offline, messages will wait"
                        },
                        typing = peerTyping,
                        disappearing = peer.disappearSeconds,
                        onSearch = onSearch,
                        onStarred = onStarred,
                        onOpenShared = { sharedOpen = true },
                        onSettings = onOpenSettings,
                        muted = muted,
                        onCall = if (laptopSetup.isSet) ({ video ->
                            // Already on a call: back to it.
                            if (call != null) container.calls.minimized.value = false else startCall(video)
                        }) else null,
                        onToggleMute = {
                            if (muted) {
                                container.settings.setHideUntil(0L)
                                Toast.makeText(context, "Notifications on", Toast.LENGTH_SHORT).show()
                            } else {
                                val until = System.currentTimeMillis() + 60 * 60 * 1000L
                                container.settings.setHideUntil(until)
                                com.arnav.nook.transport.Notifications.cancelMessages(context)
                                Toast.makeText(context, "No notifications until ${Format.time(until)}", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
            call?.let { c -> OngoingCallStrip(c, onOpen = { container.calls.minimized.value = false }) }
            OfflineStrip(
                visible = showOffline && selectedIds.isEmpty(),
                text = if (connection == Connection.CONNECTING) "Connecting to the relay…" else "No connection. Messages will send when you're back online.",
            )

            AnimatedVisibility(visible = !batteryOk && !askedBattery && selectedIds.isEmpty()) {
                Banner(
                    text = "Let Nook run in the background so messages arrive instantly.",
                    action = "Allow",
                    onAction = { requestIgnoreBattery(context) },
                    onDismiss = { container.settings.setAskedBattery(true) },
                )
            }
            val update by container.updater.state.collectAsState()
            val updateDismissed by container.updater.bannerDismissed.collectAsState()
            AnimatedVisibility(
                // Stable updates only: test builds are offered in Settings, never here.
                visible = when (val u = update) {
                    is Updater.State.Available -> !u.prerelease
                    is Updater.State.Downloading -> !u.prerelease
                    is Updater.State.Ready -> !u.prerelease
                    is Updater.State.Failed -> u.retry?.prerelease == false
                    else -> false
                } && !updateDismissed && selectedIds.isEmpty(),
            ) {
                val u = update
                Banner(
                    text = when (u) {
                        is Updater.State.Available -> "Nook ${u.version} is available."
                        is Updater.State.Downloading -> "Downloading Nook ${u.version}… ${u.percent}%. You can leave Nook."
                        is Updater.State.Ready -> when {
                            !container.updater.canInstall() -> "Nook ${u.version} is downloaded. Android needs you to allow Nook to install it."
                            Build.VERSION.SDK_INT < 31 -> "Nook ${u.version} is downloaded."
                            else -> "Nook ${u.version} is downloaded. It installs once you leave Nook."
                        }
                        is Updater.State.Failed -> "Nook didn't update. ${u.reason}."
                        else -> ""
                    },
                    action = when (u) {
                        is Updater.State.Ready -> if (container.updater.canInstall()) "Install now" else "Allow"
                        is Updater.State.Failed -> "Try again"
                        is Updater.State.Downloading -> "Hide"
                        else -> "Update"
                    },
                    onAction = {
                        when (u) {
                            is Updater.State.Available -> container.updater.start(u)
                            is Updater.State.Ready -> container.updater.installNow()
                            is Updater.State.Failed -> u.retry?.let { container.updater.start(it) }
                            else -> container.updater.bannerDismissed.value = true
                        }
                    },
                    onDismiss = if (u is Updater.State.Downloading) null else ({ container.updater.bannerDismissed.value = true }),
                )
            }
            // A month without a backup: a reminder, which "Not now" puts off for another month.
            val lastBackup by container.settings.lastBackup.collectAsState()
            val backupReminded by container.settings.backupReminded.collectAsState()
            AnimatedVisibility(
                visible = selectedIds.isEmpty() && now - maxOf(lastBackup, backupReminded, peer.pairedAt) > BACKUP_REMINDER_MS,
            ) {
                Banner(
                    text = if (lastBackup == 0L) "This chat has never been backed up from this phone. If the phone is lost, so are your messages."
                        else "Your last backup was on ${Format.day(lastBackup)}.",
                    action = "Back up in Settings",
                    onAction = onOpenSettings,
                    onDismiss = { container.settings.setBackupReminded(System.currentTimeMillis()) },
                )
            }
            // After "Pair again" with a different key: stays until they confirm the codes match.
            val keyChanged by container.settings.keyChangeUnchecked.collectAsState()
            var showSafetyCode by remember { mutableStateOf(false) }
            AnimatedVisibility(visible = keyChanged && selectedIds.isEmpty()) {
                Banner(
                    text = "${peer.name}'s security code changed. Compare it with them, in person or on a call, " +
                        "before you trust new messages.",
                    action = "Compare codes",
                    onAction = { showSafetyCode = true },
                    onDismiss = null,
                )
            }
            if (showSafetyCode) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showSafetyCode = false },
                    title = { Text("Compare security codes") },
                    text = {
                        Column {
                            Text(
                                "${peer.name}'s phone should show exactly these digits. If they don't match, " +
                                    "someone may be in between: don't trust the chat, and pair again in person.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(16.dp))
                            com.arnav.nook.pairing.SafetyCode(peer.safetyCode)
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            showSafetyCode = false
                            container.settings.setKeyChangeUnchecked(false)
                        }) { Text("They match") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { showSafetyCode = false }) { Text("Not yet") }
                    },
                )
            }
            AnimatedVisibility(visible = neverHeardBack && selectedIds.isEmpty()) {
                Banner(
                    text = "Haven't heard back yet? Make sure ${peer.name} finished pairing on their phone too.",
                    action = "Show my code",
                    onAction = onShowMyCode,
                    onDismiss = null,
                )
            }

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                ChatWallpaper(wallpaper, wallpaperImage, dark, Modifier.matchParentSize())
                if (loaded && rows.isEmpty()) {
                    EmptyChat(peer.name, onSayHi = { sendText(it) }, modifier = Modifier.align(Alignment.Center))
                }
                // Quick reactions for a single selected message pop up above that bubble.
                val single = selected.singleOrNull()
                val reactionBar: @Composable () -> Unit = {
                    ReactionStrip(
                        current = single?.myReaction,
                        onMore = {
                            emojiFor = single?.id
                            clearSelection()
                        },
                    ) { e ->
                        val m = single ?: return@ReactionStrip
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        clearSelection()
                        val target = reactionTarget(m.id)
                        scope.launch { chat.react(target, e); container.kickOutbox() }
                    }
                }
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = petRoom),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(rows, key = { it.key }, contentType = { it::class }) { row ->
                        Box(Modifier.animateItem()) {
                            when (row) {
                                is ChatRow.Day -> DayHeader(row.label)
                                is ChatRow.Notice -> SystemNotice(row.m.body)
                                is ChatRow.Msg -> Bubble(
                                    m = row.m,
                                    quoted = row.m.replyTo?.let { byId[it] },
                                    peerName = peer.name,
                                    firstInGroup = row.firstInGroup,
                                    lastInGroup = row.lastInGroup,
                                    highlighted = highlighted == row.key,
                                    selected = row.m.id in selectedIds,
                                    selectionMode = selectedIds.isNotEmpty(),
                                    actions = actions,
                                    reveal = reveal,
                                    status = if (statusFor != null && row.holds(statusFor.id)) statusLabel(row.m.status) else null,
                                    reactionBar = if (single != null && !single.deleted && single.id == row.m.id) reactionBar else null,
                                    style = bubbleStyle,
                                    stack = row.stack,
                                )
                            }
                        }
                    }
                }

                PetStrip(
                    mine = myPet,
                    theirs = peerPet,
                    ready = loaded,
                    receivedAt = lastReceivedAt,
                    sentAt = lastSentAt,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                // Floating date while scrolling.
                val day = floatingDay
                androidx.compose.animation.AnimatedVisibility(
                    visible = listState.isScrollInProgress && day != null && single == null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp),
                ) { DateChip(day.orEmpty()) }

                ScrollToBottom(
                    visible = !atBottom,
                    unseen = unseen,
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 12.dp + petRoom),
                )
            }

            AnimatedVisibility(visible = scheduled.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showScheduled = true },
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(NookIcons.Clock, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (scheduled.size == 1) "1 scheduled message" else "${scheduled.size} scheduled messages",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = partCount != 1) {
                Text(
                    when {
                        partCount == 0 -> "Too long for one message. Shorten it to save the edit."
                        tooLong -> "Too long to send at once"
                        else -> "Long message: it will go as $partCount messages"
                    },
                    color = if (tooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            val sendKeyboardImages: (List<KeyboardImage>, Any) -> Unit = { images, keepAlive ->
                val replyId = replyingToId
                replyingToId = null
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                scope.launch {
                    var sent = 0
                    for (img in images) {
                        val p = container.photos.prepareKeyboardImage(img.uri, img.mime)
                        if (p == null) {
                            Toast.makeText(context, "Couldn't send that. It may be over ${ChatRepository.maxMediaLabel()}.", Toast.LENGTH_SHORT).show()
                            continue
                        }
                        val mime = if (img.mime in PhotoStore.KEEP_AS_IS) img.mime else "image/jpeg"
                        val ok = chat.sendMedia(
                            ChatRepository.MediaOut(
                                MessageEntity.KIND_PHOTO, p.jpeg, p.width, p.height,
                                mime = mime, thumb = p.thumb.takeIf { it.isNotEmpty() },
                            ),
                            caption = "", viewOnce = false, replyTo = if (sent == 0) replyId else null,
                        )
                        if (ok) {
                            sent++
                            container.stickers.markUsed(p.jpeg, mime)
                        }
                    }
                    if (sent > 0) container.kickMedia()
                    // The keyboard's read permission lasts as long as this object does.
                    keepAlive.hashCode()
                }
            }
            Composer(
                draft = draft,
                onDraft = {
                    draft = it
                    if (it.isNotBlank() && editingId == null) container.onTyping()
                },
                replyingTo = replyingTo,
                editing = editing,
                peerName = peer.name,
                onCancel = {
                    if (editingId != null) draft = ""
                    replyingToId = null
                    editingId = null
                },
                canSend = draft.isNotBlank() && !tooLong,
                onSend = {
                    val text = draft
                    val replyId = replyingToId
                    val editId = editingId
                    draft = ""
                    replyingToId = null
                    editingId = null
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    scope.launch {
                        // An Instagram reel or post goes with its preview picture and poster when
                        // Instagram hands them out; otherwise as plain text, which shows the drawn card.
                        val reelSent = editId == null && sendReelWithPreview(context, text, replyId)
                        val ok = reelSent || if (editId != null) chat.edit(editId, text) else chat.send(text, replyId)
                        if (ok) {
                            container.kickOutbox()
                        } else {
                            draft = text
                            replyingToId = replyId
                            editingId = editId
                            Toast.makeText(context, "Couldn't send that", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onSchedule = { at ->
                    val text = draft
                    val replyId = replyingToId
                    draft = ""
                    replyingToId = null
                    scope.launch {
                        if (chat.schedule(text, replyId, at)) {
                            container.runScheduled()
                            Toast.makeText(context, "Scheduled for ${Format.day(at)}, ${Format.time(at)}", Toast.LENGTH_SHORT).show()
                        } else {
                            draft = text
                        }
                    }
                },
                onCamera = {
                    hideKeyboard()
                    cameraOpen = true
                },
                onPickMedia = launchGallery,
                onPickFile = {
                    hideKeyboard()
                    pickFile.launch(arrayOf("*/*"))
                },
                onKeyboardImages = sendKeyboardImages,
                onSendSticker = { sticker ->
                    scope.launch {
                        val file = container.stickers.copyForSending(sticker, container.photos.workFile("sticker-" + sticker.name))
                        if (file == null) {
                            Toast.makeText(context, "Couldn't send that sticker", Toast.LENGTH_SHORT).show()
                        } else {
                            sendKeyboardImages(listOf(KeyboardImage(Uri.fromFile(file), sticker.mime)), Unit)
                        }
                    }
                },
                onSendFound = { found ->
                    scope.launch {
                        // Downloaded here, then sent encrypted like any sticker; it's saved to "Your stickers" once sent.
                        val file = container.photos.workFile("klipy-" + System.nanoTime() + "." + found.mime.substringAfter('/'))
                        if (Klipy.download(found, file, ChatRepository.maxMediaBytes().toLong())) {
                            sendKeyboardImages(listOf(KeyboardImage(Uri.fromFile(file), found.mime)), Unit)
                        } else {
                            Toast.makeText(context, "Couldn't get that from KLIPY", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                voice = voiceUi,
            )
        }

        // ---------------------------------------------------------------- full-screen layers
        if (cameraOpen && photoSource == null && photoStack.isEmpty()) {
            CameraScreen(
                onClose = { cameraOpen = false },
                onCaptured = { bitmap -> container.pickedPhoto.value = PhotoSource.Camera(bitmap) },
                onVideo = { uri -> container.pickedPhoto.value = PhotoSource.Video(uri, captured = true) },
                onPickGallery = launchGallery,
            )
        }

        val sending = photoSource
        if (sending != null) {
            PhotoComposeScreen(
                source = sending,
                // Cancelling goes back to the camera if that's where the photo came from.
                onCancel = { container.pickedPhoto.value = null },
                onSend = { media, caption, viewOnce ->
                    val replyId = replyingToId
                    container.pickedPhoto.value = null
                    cameraOpen = false
                    replyingToId = null
                    scope.launch {
                        if (chat.sendMedia(media, caption, viewOnce, replyId)) {
                            container.kickMedia()
                        } else {
                            Toast.makeText(
                                context,
                                if (chat.captionFits(caption)) ChatRepository.tooBigText() else "Caption too long",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            )
        }

        if (photoStack.isNotEmpty()) {
            StackComposeScreen(
                uris = photoStack,
                onCancel = { container.pickedStack.value = emptyList() },
                onSend = { photos, caption ->
                    val replyId = replyingToId
                    container.pickedStack.value = emptyList()
                    cameraOpen = false
                    replyingToId = null
                    // Not tied to this screen, so leaving the chat can't cut a stack short.
                    container.appScope.launch {
                        val queued = if (photos.size == 1) {
                            if (chat.sendMedia(photos[0], caption, viewOnce = false, replyTo = replyId)) 1 else 0
                        } else {
                            chat.sendStack(photos, caption, replyId)
                        }
                        if (queued > 0) container.kickMedia()
                        if (queued < photos.size) withContext(Dispatchers.Main) {
                            Toast.makeText(context, "Couldn't send ${photos.size - queued} of ${photos.size} photos", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
        }

        if (sharedOpen) {
            BackHandler(enabled = viewingId == null) { sharedOpen = false }
            MediaFilesScreen(
                messages = messages,
                peerName = peer.name,
                onBack = { sharedOpen = false },
                onOpenMedia = { m -> viewingStack = null; viewingId = m.id },
            )
        }

        val viewing = viewingId?.let { byId[it] }
        if (viewing != null) {
            val album = remember(messages, viewingStack) {
                messages.filter {
                    (viewingStack == null || it.stackId == viewingStack) && !it.deleted && !it.viewOnce && it.mediaFile != null && !it.isKeyboardImage &&
                        it.reelPicture == null &&
                        (it.kind == MessageEntity.KIND_PHOTO || it.kind == MessageEntity.KIND_VIDEO)
                }.let { list -> if (viewingStack == null) list else list.sortedBy { it.stackIndex } }
            }
            PhotoViewer(
                m = viewing,
                peerName = peer.name,
                onClose = { viewingId = null },
                album = album,
                onReply = { target, text ->
                    val ok = chat.send(text, target.id)
                    if (ok) container.kickOutbox()
                    ok
                },
            )
        } else if (viewingId != null) {
            LaunchedEffect(viewingId) { viewingId = null }
        }
    }

    // ---------------------------------------------------------------- dialogs
    pendingFile?.let { f ->
        AlertDialog(
            onDismissRequest = { container.pickedFile.value = null },
            title = { Text("Send file?") },
            text = { Text("${f.name}\n${humanSize(f.size)}") },
            confirmButton = {
                TextButton(onClick = {
                    container.pickedFile.value = null
                    val replyId = replyingToId
                    replyingToId = null
                    scope.launch {
                        val bytes = withContext(Dispatchers.IO) {
                            try { context.contentResolver.openInputStream(f.uri)?.use { it.readBytes() } } catch (e: Exception) { null }
                        }
                        if (bytes == null) {
                            Toast.makeText(context, "Couldn't read that file", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        val ok = chat.sendMedia(
                            ChatRepository.MediaOut(MessageEntity.KIND_FILE, bytes, name = f.name, mime = f.mime),
                            caption = "", viewOnce = false, replyTo = replyId,
                        )
                        if (ok) container.kickMedia()
                        else Toast.makeText(context, ChatRepository.tooBigText(), Toast.LENGTH_LONG).show()
                    }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { container.pickedFile.value = null }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        val targets = selectedRows.flatMap { it.all }
        DeleteDialog(
            count = selected.size,
            canDeleteForBoth = targets.isNotEmpty() && targets.all { it.outgoing && !it.deleted && !it.system },
            onForBoth = {
                confirmDelete = false
                clearSelection()
                scope.launch {
                    targets.forEach { chat.deleteForBoth(it.id) }
                    container.kickOutbox()
                }
            },
            onHere = {
                confirmDelete = false
                clearSelection()
                scope.launch { targets.forEach { chat.deleteMessage(it.id) } }
            },
            onDismiss = { confirmDelete = false },
        )
    }

    infoFor?.let { id ->
        val m = byId[id]
        if (m == null) {
            LaunchedEffect(id) { infoFor = null }
        } else {
            MessageInfoDialog(m, peer.name, readReceipts, onDismiss = { infoFor = null })
        }
    }

    emojiFor?.let { id ->
        EmojiDialog(
            onPick = { e ->
                emojiFor = null
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val target = reactionTarget(id)
                scope.launch { chat.react(target, e); container.kickOutbox() }
            },
            onDismiss = { emojiFor = null },
        )
    }

    scheduled.firstOrNull { it.id == editScheduledId }?.let { m ->
        EditScheduledDialog(
            m,
            fits = { chat.fits(it, m.replyTo) },
            onSave = { text, at ->
                editScheduledId = null
                scope.launch {
                    val ok = chat.editScheduled(m.id, text, at)
                    container.runScheduled()
                    if (!ok) Toast.makeText(context, "That message has already gone", Toast.LENGTH_SHORT).show()
                }
            },
            onDismiss = { editScheduledId = null },
        )
    }

    if (showScheduled) {
        ScheduledDialog(
            items = scheduled,
            onEdit = { m -> showScheduled = false; editScheduledId = m.id },
            onSendNow = { id -> scope.launch { if (chat.sendScheduledNow(id) > 0) container.kickOutbox() } },
            onCancel = { id -> scope.launch { chat.cancelScheduled(id); container.runScheduled() } },
            onDismiss = { showScheduled = false },
        )
    }
}

private const val BACKUP_REMINDER_MS = 30L * 24 * 60 * 60 * 1000

/** Copies one message as-is, or several as "[time] Name: text" lines. */
/**
 * Sends a message holding an Instagram reel or post link as a photo of its preview, with the
 * link (tidied, poster's username and the post's own caption added) as the caption. False if
 * there's no link or no preview, so the caller sends it as plain text.
 */
internal suspend fun sendReelWithPreview(context: Context, text: String, replyTo: String?): Boolean {
    val link = InstagramLink.find(text) ?: return false
    val container = context.appContainer
    val preview = kotlinx.coroutines.withTimeoutOrNull(8_000) { InstagramLink.fetchPreview(link) } ?: return false
    val bytes = preview.picture
    val author = link.account ?: preview.author
    val bitmap = runCatching { android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() ?: return false
    val photo = runCatching { container.photos.prepare(bitmap) }.getOrNull()
    bitmap.recycle()
    if (photo == null) return false
    // The post's caption is a nice-to-have: drop it if the message would get too long.
    val caption = text.replace(link.url, link.cleanUrl(author, preview.caption))
        .takeIf { container.chat.captionFits(it) }
        ?: text.replace(link.url, link.cleanUrl(author)).takeIf { container.chat.captionFits(it) }
        ?: return false
    val ok = container.chat.sendPhoto(photo, caption, viewOnce = false, replyTo = replyTo)
    if (ok) container.kickMedia()
    return ok
}

private fun copyMessages(context: Context, list: List<MessageEntity>, peerName: String) {
    val usable = list.filter { !it.deleted && it.body.isNotBlank() }
    if (usable.isEmpty()) return
    val text = if (usable.size == 1) {
        usable[0].body
    } else {
        usable.joinToString("\n") { m ->
            "[${Format.day(m.sentAt)} ${Format.time(m.sentAt)}] ${if (m.outgoing) "Me" else peerName}: ${m.body}"
        }
    }
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm.setPrimaryClip(ClipData.newPlainText("Nook", text))
    if (Build.VERSION.SDK_INT < 33) {
        Toast.makeText(context, if (usable.size == 1) "Copied" else "Copied ${usable.size} messages", Toast.LENGTH_SHORT).show()
    }
}

/** Hands text and/or readable copies of media to another app. View-once media never leaves Nook. */
private suspend fun shareMessages(context: Context, list: List<MessageEntity>) {
    val container = context.appContainer
    val usable = list.filter { !it.deleted && !it.viewOnce && !it.system }
    val texts = usable.filter { it.body.isNotBlank() }.joinToString("\n") { it.body }
    val media = usable.filter { it.hasMedia && it.mediaState == MessageEntity.MEDIA_READY && it.mediaFile != null }
    val uris = ArrayList<Uri>()
    var mime: String? = null
    for (m in media) {
        container.photos.openableUri(m)?.let { uris.add(it) }
        val t = container.photos.mimeOf(m)
        mime = if (mime == null || mime == t) t else "*/*"
    }
    val intent = when {
        uris.isEmpty() && texts.isBlank() -> return
        uris.isEmpty() -> Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texts)
        uris.size == 1 -> Intent(Intent.ACTION_SEND).setType(mime ?: "*/*").putExtra(Intent.EXTRA_STREAM, uris[0])
        else -> Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime ?: "*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    if (uris.isNotEmpty() && texts.isNotBlank()) intent.putExtra(Intent.EXTRA_TEXT, texts)
    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, "Share (leaves Nook unencrypted)"))
}

/** A file the user picked, before it is read and sent. */
class PickedFile(val uri: Uri, val name: String, val size: Long, val mime: String?)

private fun describeFile(context: Context, uri: Uri): PickedFile {
    var name = "file"
    var size = -1L
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sz = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0) name = c.getString(n) ?: name
                if (sz >= 0 && !c.isNull(sz)) size = c.getLong(sz)
            }
        }
    } catch (_: Exception) {
    }
    return PickedFile(uri, name, size, context.contentResolver.getType(uri))
}

private fun isIgnoringBattery(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@android.annotation.SuppressLint("BatteryLife")
private fun requestIgnoreBattery(context: Context) {
    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
