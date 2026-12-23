package com.arnav.nook.chat

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import com.arnav.nook.appContainer
import com.arnav.nook.data.Klipy
import com.arnav.nook.data.StickerStore
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.net.Uri
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import com.arnav.nook.ui.theme.LocalBubbleColors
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
 * The message bar, Instagram-style: a round camera button, the text box, then mic (hold to record
 * a voice note), gallery and plus. Once you type they give way to Send; hold Send to schedule.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    /** A sticker or GIF tapped in the sticker panel. */
    onSendSticker: (StickerStore.Saved) -> Unit,
    /** A sticker or GIF tapped in the panel's KLIPY search. */
    onSendFound: (Klipy.Found) -> Unit,
    voice: VoiceUi,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // The sticker panel takes the keyboard's place; the keyboard coming back closes it.
    var stickersOpen by rememberSaveable { mutableStateOf(false) }
    // ...except when the keyboard is up for the panel's own search box.
    var panelSearchFocused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) { if (imeVisible && !panelSearchFocused) stickersOpen = false }
    LaunchedEffect(stickersOpen) { if (!stickersOpen) panelSearchFocused = false }
    LaunchedEffect(voice.recording) { if (voice.recording) stickersOpen = false }
    BackHandler(enabled = stickersOpen) { stickersOpen = false }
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
                    rememberQuoteThumb(if (editing == null) replyingTo else null)?.let {
                        Image(
                            it,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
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

        // One rounded bar, Instagram-style: camera on the left, the text box, then mic, gallery and
        // plus. Once you type, those give way to Send. While recording, the bar shows the timer.
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(28.dp))
                .padding(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (voice.recording) {
                Box(Modifier.weight(1f).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    RecordingBar(voice, dragX)
                }
            } else {
                CameraButton(onCamera)
                Box(Modifier.weight(1f)) {
                    MessageField(
                        draft = draft,
                        onDraft = onDraft,
                        canSend = canSend,
                        onSend = onSend,
                        onKeyboardImages = onKeyboardImages,
                    )
                }
            }

            // The mic stays in the same place while it's held, so the recording gesture carries on.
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
                        (scaleIn(tween(160, easing = FastOutSlowInEasing)) + fadeIn(tween(120))) togetherWith
                            (scaleOut(tween(100)) + fadeOut(tween(100)))
                    },
                    label = "send-mic",
                ) { send ->
                    if (send) {
                        val scheduling = editing == null && !voice.recording && canSend
                        SendButton(
                            enabled = canSend || (voice.recording && voice.locked),
                            editing = editing != null,
                            onClick = { if (voice.recording) voice.onSendLocked() else onSend() },
                            // Hold Send to send it later.
                            onLongClick = if (scheduling) { { pickDateTime(context, onSchedule) } } else null,
                        )
                    } else {
                        MicButton(voice, onDrag = { x, y -> dragX = x; dragY = y })
                    }
                }
            }

            if (!voice.recording && !showSend) {
                IconButton(onClick = onPickMedia) {
                    Icon(NookIcons.GalleryOutline, contentDescription = "Photo or video")
                }
                IconButton(
                    onClick = {
                        if (stickersOpen) {
                            stickersOpen = false
                        } else {
                            focus.clearFocus()
                            keyboard?.hide()
                            stickersOpen = true
                        }
                    },
                ) {
                    Icon(NookIcons.StickerOutline, contentDescription = if (stickersOpen) "Close stickers" else "Stickers")
                }
                AttachButton(onPickMedia, onPickFile)
            }
        }

        if (stickersOpen) StickerPanel(onSendSticker, onSendFound, onSearchFocus = { panelSearchFocused = it })
    }
}

/**
 * The sticker panel, in the keyboard's place: every sticker and GIF either of you has sent, plus
 * imported ones, on two tabs at the bottom (tap to send, hold to remove or select; the message in
 * the chat stays). The search button looks them up on KLIPY.
 */
@Composable
private fun StickerPanel(
    onSend: (StickerStore.Saved) -> Unit,
    onSendFound: (Klipy.Found) -> Unit,
    onSearchFocus: (Boolean) -> Unit,
) {
    val stickers = LocalContext.current.appContainer.stickers
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val version by stickers.changes.collectAsState()
    val sections by produceState<StickerStore.Sections?>(null, version) { value = stickers.sections() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    // Names of the ticked stickers, or null when not selecting.
    var selection by remember { mutableStateOf<Set<String>?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val gifs = tab == 1
    fun closeSearch() {
        focus.clearFocus()
        searching = false
    }
    BackHandler(enabled = searching) { closeSearch() }
    BackHandler(enabled = selection != null) { selection = null }

    Column(
        Modifier
            .fillMaxWidth()
            // Shorter while searching, when the keyboard is up as well.
            .height(if (searching) 300.dp else 340.dp),
    ) {
        if (searching) {
            KlipySearch(gifs, onClose = { closeSearch() }, onSend = onSendFound, onSearchFocus = onSearchFocus)
        } else {
            val picked = selection
            if (picked != null) {
                SelectionBar(picked.size, onCancel = { selection = null }, onRemove = { confirmRemove = true })
            } else {
                PanelBar(gifs, onSearch = { searching = true }, onSelect = { selection = emptySet() })
            }
            Box(Modifier.weight(1f)) {
                sections?.let { all ->
                    if (if (gifs) all.gifs.isEmpty() else all.noStickers) {
                        PanelNote(if (gifs) "GIFs you or they send show up here" else "Stickers you or they send show up here")
                    } else {
                        StickerGrid(all, gifs, picked, onSend, onSelection = { selection = it })
                    }
                }
            }
        }
        TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
            Tab(selected = !gifs, onClick = { tab = 0; selection = null }, text = { Text("Stickers") })
            Tab(selected = gifs, onClick = { tab = 1; selection = null }, text = { Text("GIFs") })
        }
    }

    val names = selection
    if (confirmRemove && !names.isNullOrEmpty()) {
        val what = if (gifs) "GIF" else "sticker"
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(if (names.size == 1) "Remove 1 $what?" else "Remove ${names.size} ${what}s?") },
            text = { Text("They leave this panel for good, even if you import from WhatsApp again. Messages in the chat stay.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        selection = null
                        scope.launch { stickers.remove(names) }
                    },
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancel") } },
        )
    }
}

/** The top of the panel: what's shown, then search and the three-dot menu. */
@Composable
private fun PanelBar(gifs: Boolean, onSearch: () -> Unit, onSelect: () -> Unit) {
    val importing by LocalContext.current.appContainer.stickers.importing.collectAsState()
    val importFromWhatsApp = rememberWhatsAppImport()
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            importing?.let { "Importing\u2026 $it" } ?: if (gifs) "GIFs" else "Stickers",
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onSearch) {
            Icon(Icons.Filled.Search, contentDescription = if (gifs) "Search GIFs" else "Search stickers")
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
            NookMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Import from WhatsApp") },
                    leadingIcon = { Icon(NookIcons.StickerOutline, null) },
                    enabled = importing == null,
                    onClick = { menu = false; importFromWhatsApp() },
                )
                DropdownMenuItem(
                    text = { Text("Select") },
                    leadingIcon = { Icon(Icons.Filled.Check, null) },
                    onClick = { menu = false; onSelect() },
                )
            }
        }
    }
}

/** Takes the top bar's place while selecting. */
@Composable
private fun SelectionBar(count: Int, onCancel: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onCancel) { Icon(Icons.Filled.Close, contentDescription = "Stop selecting") }
        Text("$count selected", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onRemove, enabled = count > 0) {
            Icon(Icons.Filled.Delete, contentDescription = "Remove selected")
        }
    }
}

/** Stickers in three parts: recently used, most used, then the rest. GIFs are one plain grid. */
@Composable
private fun StickerGrid(
    all: StickerStore.Sections,
    gifs: Boolean,
    selection: Set<String>?,
    onSend: (StickerStore.Saved) -> Unit,
    onSelection: (Set<String>) -> Unit,
) {
    val cell: @Composable (StickerStore.Saved) -> Unit = { s ->
        StickerCell(
            s,
            selected = selection?.contains(s.name),
            onClick = {
                when {
                    selection == null -> onSend(s)
                    s.name in selection -> onSelection(selection - s.name)
                    else -> onSelection(selection + s.name)
                }
            },
            onSelect = { onSelection(setOf(s.name)) },
        )
    }
    // Each tab keeps its own scroll position.
    key(gifs) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            contentPadding = PaddingValues(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (gifs) {
                items(all.gifs, key = { it.name }) { cell(it) }
                return@LazyVerticalGrid
            }
            if (all.recent.isNotEmpty()) {
                item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionTitle("Recently used")
                        Row(Modifier.fillMaxWidth()) {
                            for (i in 0 until StickerStore.RECENT_COUNT) {
                                Box(Modifier.weight(1f)) { all.recent.getOrNull(i)?.let { s -> key(s.name) { cell(s) } } }
                            }
                        }
                    }
                }
            }
            if (all.mostUsed.isNotEmpty()) {
                item(key = "most", span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Most used in the last 30 days") }
                // A sticker can be in both parts above, so its key says which one this is.
                items(all.mostUsed, key = { "most-" + it.name }) { cell(it) }
            }
            if (all.others.isNotEmpty()) {
                if (all.recent.isNotEmpty() || all.mostUsed.isNotEmpty()) {
                    item(key = "others", span = { GridItemSpan(maxLineSpan) }) { SectionTitle("All other stickers") }
                }
                items(all.others, key = { it.name }) { cell(it) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
    )
}

/** Copies WhatsApp's stickers into the panel: you allow its sticker folder once, Nook does the rest. */
@Composable
private fun rememberWhatsAppImport(): () -> Unit {
    val context = LocalContext.current
    val container = context.appContainer
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder ->
        if (folder == null) return@rememberLauncherForActivityResult
        val app = context.applicationContext
        // Runs in the app, not this panel, so closing the panel doesn't stop it.
        container.appScope.launch {
            val r = container.stickers.importFolder(folder)
            val text = when {
                r == null -> "Couldn't read that folder"
                r.added + r.skipped + r.failed == 0 -> "No stickers in that folder. Pick \"WhatsApp Stickers\"."
                else -> buildString {
                    append(if (r.added == 1) "1 sticker imported" else "${r.added} stickers imported")
                    if (r.skipped > 0) append(", ${r.skipped} skipped (already here or removed)")
                    if (r.failed > 0) append(", ${r.failed} couldn't be read")
                }
            }
            withContext(Dispatchers.Main) { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }
        }
    }
    return {
        try {
            pickFolder.launch(StickerStore.WHATSAPP_FOLDER)
        } catch (e: Exception) {
            Toast.makeText(context, "This phone has no folder picker", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun PanelNote(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** KLIPY search. Empty until something is searched: one search is one request, nothing else asks. */
@Composable
private fun ColumnScope.KlipySearch(
    gifs: Boolean,
    onClose: () -> Unit,
    onSend: (Klipy.Found) -> Unit,
    onSearchFocus: (Boolean) -> Unit,
) {
    val focus = LocalFocusManager.current
    val box = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    // The words actually searched for. Changing them or the tab runs the search again.
    var asked by remember { mutableStateOf<String?>(null) }
    val results by produceState<Result<List<Klipy.Found>>?>(null, asked, gifs) {
        value = null
        asked?.let { a -> value = runCatching { Klipy.search(a, gifs) } }
    }
    fun run() {
        val q = query.trim()
        if (q.isNotEmpty()) asked = q
        focus.clearFocus()
    }
    DisposableEffect(Unit) { onDispose { onSearchFocus(false) } }
    Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search") }
        if (!Klipy.enabled) return@Row
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(if (gifs) "Search GIFs on KLIPY" else "Search stickers on KLIPY") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { run() }),
            modifier = Modifier.weight(1f).focusRequester(box).onFocusChanged { onSearchFocus(it.isFocused) },
        )
        LaunchedEffect(Unit) { box.requestFocus() }
    }
    if (!Klipy.enabled) {
        Box(Modifier.weight(1f)) { PanelNote("Search needs a KLIPY key. Add NOOK_KLIPY_KEY to local.properties and rebuild.") }
        return
    }
    val r = results
    Box(Modifier.weight(1f)) {
        when {
            asked == null -> PanelNote(if (gifs) "Search for a GIF" else "Search for a sticker")
            r == null -> Unit
            r.isFailure -> PanelNote("Couldn't reach KLIPY. Check your connection, or try again later.")
            r.getOrThrow().isEmpty() -> PanelNote("Nothing found")
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(r.getOrThrow(), key = { it.id }) { f -> FoundCell(f, onSend) }
            }
        }
    }
    // KLIPY's terms ask for attribution wherever its content is shown.
    Text(
        "Powered by KLIPY",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.align(Alignment.End).padding(end = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun FoundCell(f: Klipy.Found, onSend: (Klipy.Found) -> Unit) {
    val bitmap by produceState<Bitmap?>(null, f.preview) { value = Klipy.preview(f) }
    val gif = f.mime == "image/gif"
    Box(
        Modifier
            .aspectRatio(1f)
            .padding(4.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClickLabel = "Send") { onSend(f) },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = if (gif) "GIF" else "Sticker",
                contentScale = if (gif) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerCell(
    s: StickerStore.Saved,
    /** Ticked or not while selecting; null when not selecting. */
    selected: Boolean?,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    val stickers = LocalContext.current.appContainer.stickers
    val scope = rememberCoroutineScope()
    val bitmap by produceState<Bitmap?>(null, s.name) { value = stickers.preview(s) }
    var menu by remember { mutableStateOf(false) }
    Box(
        Modifier
            .aspectRatio(1f)
            .padding(4.dp)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClickLabel = if (selected == null) "Send" else "Select",
                onLongClickLabel = "Remove or select",
                onClick = onClick,
                onLongClick = { if (selected == null) menu = true else onClick() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = (if (s.isGif) "GIF" else "Sticker") + if (selected == true) ", selected" else "",
                contentScale = if (s.isGif) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize().alpha(if (selected == true) 0.5f else 1f),
            )
        }
        if (selected == true) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .padding(2.dp),
            )
        }
        NookMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Remove") },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = {
                    menu = false
                    scope.launch { stickers.remove(setOf(s.name)) }
                },
            )
            DropdownMenuItem(
                text = { Text("Select") },
                leadingIcon = { Icon(Icons.Filled.Check, null) },
                onClick = { menu = false; onSelect() },
            )
        }
    }
}

/** The round camera button at the start of the bar, in the chat's accent gradient. */
@Composable
private fun CameraButton(onClick: () -> Unit) {
    val colors = LocalBubbleColors.current
    Box(
        Modifier
            .padding(4.dp)
            .size(40.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(colors.mine))
            .clickable(onClickLabel = "Open camera", onClick = onClick)
            .semantics { contentDescription = "Camera" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(NookIcons.Camera, contentDescription = null, tint = colors.onMine, modifier = Modifier.size(22.dp))
    }
}

/** The plus: photo or video, or any file. */
@Composable
private fun AttachButton(onPickMedia: () -> Unit, onPickFile: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(NookIcons.AddCircleOutline, contentDescription = "Attach") }
        NookMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Photo or video") },
                leadingIcon = { Icon(NookIcons.Gallery, null) },
                onClick = { open = false; onPickMedia() },
            )
            DropdownMenuItem(
                text = { Text("File") },
                leadingIcon = { Icon(NookIcons.File, null) },
                onClick = { open = false; onPickFile() },
            )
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
        focusedContainerColor = Color.Transparent,
        unfocusedContainerColor = Color.Transparent,
    )
    BasicTextField(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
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
                shape = RoundedCornerShape(24.dp),
                colors = colors,
                contentPadding = TextFieldDefaults.contentPaddingWithoutLabel(start = 10.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            )
        },
    )
}

@Composable
private fun SendButton(enabled: Boolean, editing: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val colors = LocalBubbleColors.current
    val scale by animateFloatAsState(if (enabled) 1f else 0.9f, label = "send-scale")
    val currentClick by rememberUpdatedState(onClick)
    val currentLong by rememberUpdatedState(onLongClick)
    val currentEnabled by rememberUpdatedState(enabled)
    // Tap gestures instead of clickable, so tapping Send doesn't take focus from the text box.
    Box(
        Modifier
            .padding(4.dp)
            .size(40.dp)
            .graphicsLayer(scaleX = scale, scaleY = scale)
            .clip(CircleShape)
            .background(
                if (enabled) Brush.linearGradient(colors.mine)
                else SolidColor(MaterialTheme.colorScheme.surfaceVariant),
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (currentEnabled) currentClick() },
                    onLongPress = { if (currentEnabled) currentLong?.invoke() },
                )
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(label = if (editing) "Save edit" else "Send") { if (currentEnabled) currentClick(); true }
                if (onLongClick != null) {
                    onLongClick(label = "Schedule message") { currentLong?.invoke(); true }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (editing) Icons.Filled.Check else Icons.AutoMirrored.Filled.Send,
            contentDescription = if (editing) "Save edit" else "Send",
            tint = if (enabled) colors.onMine else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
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
        tween(160, easing = FastOutSlowInEasing),
        label = "mic-scale",
    )
    Box(
        Modifier
            .size(48.dp)
            .graphicsLayer(scaleX = grow, scaleY = grow)
            .background(if (voice.recording) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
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
        Icon(
            if (voice.recording) NookIcons.Mic else NookIcons.MicOutline,
            contentDescription = "Hold to record a voice note",
            tint = if (voice.recording) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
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
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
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
