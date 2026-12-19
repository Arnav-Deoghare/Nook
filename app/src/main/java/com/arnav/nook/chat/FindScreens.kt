package com.arnav.nook.chat

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.arnav.nook.data.db.kind
import com.arnav.nook.ui.NookIcons
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arnav.nook.appContainer
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import com.arnav.nook.util.Format
import kotlinx.coroutines.delay

/** Searches every message on this phone. Nothing leaves the device. */
@Composable
fun SearchScreen(peerName: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val container = LocalContext.current.appContainer
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MessageEntity>>(emptyList()) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query) {
        delay(200)
        results = container.chat.search(query)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search messages") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
            }
            when {
                query.isBlank() -> Hint("Type to search your chat.")
                results.isEmpty() -> Hint("No messages found.")
                else -> ResultList(results, peerName, query, onOpen)
            }
        }
    }
}

@Composable
fun StarredScreen(peerName: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val container = LocalContext.current.appContainer
    val starred by container.chat.starredMessages.collectAsState(initial = emptyList())

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                Text("Starred messages", style = MaterialTheme.typography.titleLarge)
            }
            if (starred.isEmpty()) {
                Hint("Long-press any message and tap Star to keep it here.")
            } else {
                ResultList(starred, peerName, null, onOpen)
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ResultList(list: List<MessageEntity>, peerName: String, query: String?, onOpen: (String) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { m ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(m.id) }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (m.outgoing) "You" else peerName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        Format.day(m.sentAt) + ", " + Format.time(m.sentAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    highlight(if (m.hasMedia) m.preview() + (if (m.body.isNotBlank() && m.mediaName != null) " " + m.body else "") else m.body, query),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

private fun highlight(text: String, query: String?): AnnotatedString {
    val q = query?.trim().orEmpty()
    if (q.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var start = 0
        while (true) {
            val i = text.indexOf(q, start, ignoreCase = true)
            if (i < 0) {
                append(text.substring(start))
                break
            }
            append(text.substring(start, i))
            pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
            append(text.substring(i, i + q.length))
            pop()
            start = i + q.length
        }
    }
}

/**
 * Everything shared in the chat, opened by tapping their name at the top: photos and videos in a
 * grid, files, and links (Instagram reels and posts included). All of it is already on this phone.
 */
@Composable
fun MediaFilesScreen(
    messages: List<MessageEntity>,
    peerName: String,
    onBack: () -> Unit,
    onOpenMedia: (MessageEntity) -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                PeerAvatar(peerName, 32.dp, clickable = false)
                Spacer(Modifier.width(10.dp))
                Text(peerName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SharedTabs(messages, peerName, onOpenMedia)
        }
    }
}

/** Images, Reels (Instagram links), Docs and Links shared in the chat, each in its own tab. */
@Composable
fun SharedTabs(messages: List<MessageEntity>, peerName: String, onOpenMedia: (MessageEntity) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val shown = remember(messages) { messages.filter { !it.deleted && !it.system }.sortedByDescending { it.sentAt } }
    val media = remember(shown) {
        shown.filter {
            (it.kind == MessageEntity.KIND_PHOTO || it.kind == MessageEntity.KIND_VIDEO) &&
                !it.viewOnce && !it.isKeyboardImage
        }
    }
    val files = remember(shown) { shown.filter { it.kind == MessageEntity.KIND_FILE } }
    val allLinks = remember(shown) {
        shown.filter { !it.hasMedia }.flatMap { m -> findLinks(m.body).map { m to it } }
    }
    val (reels, links) = remember(allLinks) { allLinks.partition { (_, url) -> InstagramLink.find(url) != null } }

    Column(Modifier.fillMaxSize()) {
            TabRow(
                selectedTabIndex = tab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) {
                listOf("Images" to media.size, "Reels" to reels.size, "Docs" to files.size, "Links" to links.size).forEachIndexed { i, (label, n) ->
                    Tab(
                        selected = tab == i,
                        onClick = { tab = i },
                        text = { Text(if (n > 0) "$label  $n" else label) },
                    )
                }
            }
            when (tab) {
                0 -> if (media.isEmpty()) Hint("Photos and videos you send each other show up here.") else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(104.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        gridItems(media, key = { it.id }) { m -> MediaTile(m) { onOpenMedia(m) } }
                    }
                }
                2 -> if (files.isEmpty()) Hint("Files you send each other show up here.") else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(files, key = { it.id }) { m ->
                            SharedRow(
                                icon = { Icon(NookIcons.File, null, tint = MaterialTheme.colorScheme.primary) },
                                title = m.mediaName ?: "File",
                                subtitle = listOfNotNull(
                                    if (m.mediaSize > 0) humanSize(m.mediaSize) else null,
                                    (if (m.outgoing) "You" else peerName) + ", " + Format.day(m.sentAt),
                                ).joinToString("  ·  "),
                                onClick = {
                                    if (m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null) {
                                        scope.launch { openFile(context, m) }
                                    } else {
                                        Toast.makeText(context, "That file hasn't downloaded yet", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                }
                else -> if ((if (tab == 1) reels else links).isEmpty()) {
                    Hint(if (tab == 1) "Reels and posts you send each other show up here." else "Links you send each other show up here.")
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(if (tab == 1) reels else links, key = { (m, url) -> m.id + url }) { (m, url) ->
                            val ig = remember(url) { InstagramLink.find(url) }
                            SharedRow(
                                icon = {
                                    Icon(
                                        if (ig != null) Icons.Filled.PlayArrow else Icons.Filled.Share,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                title = when {
                                    ig != null -> "Instagram ${ig.kind.lowercase()}" + (ig.account?.let { " · @$it" } ?: "")
                                    else -> url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
                                },
                                subtitle = (if (m.outgoing) "You" else peerName) + ", " + Format.day(m.sentAt),
                                onClick = {
                                    val full = if (url.startsWith("http", ignoreCase = true)) url else "https://$url"
                                    if (ig != null) {
                                        openInstagram(context, full)
                                    } else {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(full)))
                                        } catch (e: Exception) {
                                            Toast.makeText(context, "No app can open this link", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
    }
}

@Composable
private fun MediaTile(m: MessageEntity, onClick: () -> Unit) {
    val container = LocalContext.current.appContainer
    // The tiny blurred preview shows only until the real picture is decoded.
    val thumb = remember(m.id, m.thumb) { container.photos.thumbBitmap(m.thumb)?.asImageBitmap() }
    val sharp by produceState<ImageBitmap?>(null, m.id, m.mediaState, m.mediaFile) {
        value = if (m.mediaState == MessageEntity.MEDIA_READY && m.mediaFile != null) {
            container.photos.gridBitmap(m)?.asImageBitmap()
        } else {
            null
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClickLabel = "Open", onClick = onClick)
            .semantics {
                contentDescription = (if (m.kind == MessageEntity.KIND_VIDEO) "Video" else "Photo") +
                    (m.body.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
            },
        contentAlignment = Alignment.Center,
    ) {
        val shown = sharp ?: thumb
        if (shown != null) {
            Image(
                shown,
                null,
                contentScale = ContentScale.Crop,
                filterQuality = if (sharp != null) FilterQuality.Medium else FilterQuality.Low,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(NookIcons.Gallery, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (m.kind == MessageEntity.KIND_VIDEO) {
            Icon(
                Icons.Filled.PlayArrow,
                null,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .size(20.dp),
            )
        }
    }
}

@Composable
private fun SharedRow(icon: @Composable () -> Unit, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { icon() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Web links in a message (not email addresses or phone numbers). */
private fun findLinks(text: String): List<String> {
    if (text.isBlank()) return emptyList()
    val out = ArrayList<String>()
    val m = android.util.Patterns.WEB_URL.matcher(text)
    while (m.find()) {
        val s = m.group()
        val before = if (m.start() > 0) text[m.start() - 1] else ' '
        if (before == '@') continue
        if (s.startsWith("http", ignoreCase = true) || s.contains('/') || s.startsWith("www.", ignoreCase = true)) out += s
    }
    return out.distinct()
}
