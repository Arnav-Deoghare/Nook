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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arnav.nook.Connection
import com.arnav.nook.appContainer
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import com.arnav.nook.transport.Notifications
import com.arnav.nook.ui.NookIcons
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
    class Msg(val m: MessageEntity, val firstInGroup: Boolean, val lastInGroup: Boolean, val day: String) : ChatRow() {
        override val key: String get() = m.id
    }
}

private fun buildRows(messages: List<MessageEntity>): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    var lastDay = -1
    var dayLabel = ""
    for ((i, m) in messages.withIndex()) {
        val day = Format.dayKey(m.localAt)
        if (day != lastDay) {
            dayLabel = Format.day(m.localAt)
            out.add(ChatRow.Day(dayLabel, "day-$day"))
            lastDay = day
        }
        if (m.system) {
            out.add(ChatRow.Notice(m))
            continue
        }
        val prev = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        val first = prev == null || prev.system || prev.outgoing != m.outgoing || Format.dayKey(prev.localAt) != day
        val last = next == null || next.system || next.outgoing != m.outgoing || Format.dayKey(next.localAt) != day
        out.add(ChatRow.Msg(m, first, last, dayLabel))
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
    val sendProblem by container.sendProblem.collectAsState()
    val readReceipts by container.settings.readReceipts.collectAsState()
    val askedBattery by container.settings.askedBattery.collectAsState()
    val chatVisible by container.chatVisible.collectAsState()
    val typingUntil by container.peerTypingUntil.collectAsState()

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
                    Notifications.cancelMessages(context)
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
    val listState = rememberLazyListState()
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex <= 1 } }

    // New messages: follow along if you're at the bottom (or it's yours); otherwise count them on the button.
    var unseen by remember { mutableIntStateOf(0) }
    var lastSeenId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages.lastOrNull()?.id) {
        val newest = messages.lastOrNull() ?: return@LaunchedEffect
        val first = lastSeenId == null
        if (lastSeenId != null && lastSeenId != newest.id) {
            if (atBottom || newest.outgoing) listState.animateScrollToItem(0) else unseen++
        } else if (first && jumpTo == null) {
            listState.scrollToItem(0)
        }
        lastSeenId = newest.id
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
        val index = rows.indexOfFirst { it.key == id }
        if (index < 0) {
            Toast.makeText(context, "That message is no longer here", Toast.LENGTH_SHORT).show()
        } else {
            scope.launch {
                listState.animateScrollToItem(index)
                highlighted = id
                delay(1_500)
                if (highlighted == id) highlighted = null
            }
        }
    }
    LaunchedEffect(jumpTo, rows.size) {
        if (jumpTo != null && rows.isNotEmpty()) {
            jump(jumpTo)
            onJumpHandled()
        }
    }

    var draft by rememberSaveable { mutableStateOf("") }
    var replyingToId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val replyingTo = replyingToId?.let { byId[it] }
    val editing = editingId?.let { byId[it] }
    val tooLong = remember(draft, replyingToId) { !chat.fits(draft.trim(), replyingToId) }
    val neverHeardBack = loaded && messages.isNotEmpty() && messages.none { !it.outgoing && !it.system }
    var showScheduled by remember { mutableStateOf(false) }
    var viewingId by rememberSaveable { mutableStateOf<String?>(null) }

    // ---------------------------------------------------------------- selection
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(byId) { selectedIds = selectedIds.filterTo(HashSet()) { it in byId } }
    val selected = remember(selectedIds, byId) { selectedIds.mapNotNull { byId[it] }.sortedBy { it.localAt } }
    var confirmDelete by remember { mutableStateOf(false) }
    var infoFor by remember { mutableStateOf<String?>(null) }
    val clearSelection = { selectedIds = emptySet() }

    BackHandler(enabled = selectedIds.isNotEmpty()) { clearSelection() }
    BackHandler(enabled = selectedIds.isEmpty() && (replyingToId != null || editingId != null)) {
        if (editingId != null) draft = ""
        replyingToId = null
        editingId = null
    }

    val actions = remember(rows) {
        BubbleActions(
            onReply = { m -> editingId = null; replyingToId = m.id },
            onReact = { m, e -> scope.launch { chat.react(m.id, e); container.kickOutbox() } },
            onJumpTo = jump,
            onOpenMedia = { m -> viewingId = m.id },
            onRetryMedia = { m -> scope.launch { chat.retryUpload(m.id); container.kickMedia() } },
            onToggleSelect = { m ->
                if (!m.system) {
                    selectedIds = if (m.id in selectedIds) selectedIds - m.id else selectedIds + m.id
                }
            },
        )
    }

    // ---------------------------------------------------------------- photos, video, files
    var cameraOpen by remember { mutableStateOf(false) }
    var photoSource by remember { mutableStateOf<PhotoSource?>(null) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val type = context.contentResolver.getType(uri).orEmpty()
            photoSource = if (type.startsWith("video")) PhotoSource.Video(uri) else PhotoSource.Gallery(uri)
        }
    }
    val launchGallery = {
        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }
    var pendingFile by remember { mutableStateOf<PickedFile?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val info = describeFile(context, uri)
            if (info.size > ChatRepository.MAX_MEDIA_BYTES) {
                Toast.makeText(context, "Files can be up to 14 MB on the free relay", Toast.LENGTH_LONG).show()
            } else {
                pendingFile = info
            }
        }
    }

    // ---------------------------------------------------------------- voice notes
    val recorder = container.voiceRecorder
    val recElapsed by recorder.elapsed.collectAsState()
    val recLevel by recorder.level.collectAsState()
    var recording by remember { mutableStateOf(false) }
    var recLocked by remember { mutableStateOf(false) }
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
                                single.mediaState == MessageEntity.MEDIA_READY && single.mediaFile != null,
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
                                val list = selected
                                clearSelection()
                                scope.launch { shareMessages(context, list) }
                            },
                            onSave = {
                                val m = single
                                clearSelection()
                                if (m != null) {
                                    scope.launch {
                                        val ok = container.photos.saveToPhone(m)
                                        Toast.makeText(context, if (ok) savedMessage(m) else "Couldn't save", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    )
                } else {
                    ChatTopBar(
                        name = peer.name,
                        status = when {
                            sendProblem != null -> sendProblem.orEmpty()
                            connection == Connection.CONNECTED -> "End-to-end encrypted"
                            connection == Connection.CONNECTING -> "Connecting…"
                            else -> "Offline, messages will wait"
                        },
                        typing = peerTyping,
                        disappearing = peer.disappearSeconds,
                        onSearch = onSearch,
                        onStarred = onStarred,
                        onSettings = onOpenSettings,
                    )
                }
            }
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
                if (loaded && rows.isEmpty()) {
                    EmptyChat(peer.name, onSayHi = { sendText(it) }, modifier = Modifier.align(Alignment.Center))
                }
                LazyColumn(
                    state = listState,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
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
                                    highlighted = highlighted == row.m.id,
                                    selected = row.m.id in selectedIds,
                                    selectionMode = selectedIds.isNotEmpty(),
                                    actions = actions,
                                )
                            }
                        }
                    }
                }

                // Quick reactions for a single selected message.
                val single = selected.singleOrNull()
                androidx.compose.animation.AnimatedVisibility(
                    visible = single != null && !single.deleted,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    ReactionStrip(current = single?.myReaction) { e ->
                        val m = single ?: return@ReactionStrip
                        clearSelection()
                        scope.launch { chat.react(m.id, e); container.kickOutbox() }
                    }
                }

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
                        .padding(end = 16.dp, bottom = 12.dp),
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

            AnimatedVisibility(visible = tooLong) {
                Text(
                    "Too long for one message. Split it into a few.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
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
                        val ok = if (editId != null) chat.edit(editId, text) else chat.send(text, replyId)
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
                onCamera = { cameraOpen = true },
                onPickMedia = launchGallery,
                onPickFile = { pickFile.launch(arrayOf("*/*")) },
                voice = voiceUi,
            )
        }

        // ---------------------------------------------------------------- full-screen layers
        if (cameraOpen && photoSource == null) {
            CameraScreen(
                onClose = { cameraOpen = false },
                onCaptured = { bitmap -> photoSource = PhotoSource.Camera(bitmap) },
                onPickGallery = launchGallery,
            )
        }

        val sending = photoSource
        if (sending != null) {
            PhotoComposeScreen(
                source = sending,
                // Cancelling goes back to the camera if that's where the photo came from.
                onCancel = { photoSource = null },
                onSend = { media, caption, viewOnce ->
                    val replyId = replyingToId
                    photoSource = null
                    cameraOpen = false
                    replyingToId = null
                    scope.launch {
                        if (chat.sendMedia(media, caption, viewOnce, replyId)) {
                            container.kickMedia()
                        } else {
                            Toast.makeText(context, "Caption too long", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            )
        }

        val viewing = viewingId?.let { byId[it] }
        if (viewing != null) {
            PhotoViewer(m = viewing, peerName = peer.name, onClose = { viewingId = null })
        } else if (viewingId != null) {
            LaunchedEffect(viewingId) { viewingId = null }
        }
    }

    // ---------------------------------------------------------------- dialogs
    pendingFile?.let { f ->
        AlertDialog(
            onDismissRequest = { pendingFile = null },
            title = { Text("Send file?") },
            text = { Text("${f.name}\n${humanSize(f.size)}") },
            confirmButton = {
                TextButton(onClick = {
                    pendingFile = null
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
                        else Toast.makeText(context, "That file is too large", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { pendingFile = null }) { Text("Cancel") } },
        )
    }

    if (confirmDelete) {
        val targets = selected
        DeleteDialog(
            count = targets.size,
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

    if (showScheduled) {
        ScheduledDialog(
            items = scheduled,
            onSendNow = { id -> scope.launch { if (chat.sendScheduledNow(id) > 0) container.kickOutbox() } },
            onCancel = { id -> scope.launch { chat.cancelScheduled(id); container.runScheduled() } },
            onDismiss = { showScheduled = false },
        )
    }
}

/** Copies one message as-is, or several as "[time] Name: text" lines. */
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
