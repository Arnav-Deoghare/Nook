package com.arnav.nook.settings

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.IntentCompat
import com.arnav.nook.chat.Avatar
import com.arnav.nook.chat.PeerAvatar
import com.arnav.nook.chat.PhotoViewer
import com.arnav.nook.chat.SharedTabs
import com.arnav.nook.data.db.MessageEntity
import com.arnav.nook.data.db.kind
import com.arnav.nook.chat.isKeyboardImage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import com.arnav.nook.chat.TailedBubbleShape
import com.arnav.nook.crypto.BackupCrypto
import com.arnav.nook.transport.Notifications
import com.arnav.nook.transport.Updater
import com.arnav.nook.ui.theme.Accents
import com.arnav.nook.chat.PetNames
import com.arnav.nook.chat.PetPicture
import com.arnav.nook.ui.theme.ChatWallpaper
import com.arnav.nook.ui.theme.WallpaperNames
import com.arnav.nook.ui.theme.accentSwatch
import com.arnav.nook.util.Format
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.arnav.nook.ui.NookIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.arnav.nook.CrashLog
import com.arnav.nook.MainActivity
import com.arnav.nook.appContainer
import com.arnav.nook.data.ChatRepository
import com.arnav.nook.data.SettingsStore
import com.arnav.nook.data.db.PeerEntity
import com.arnav.nook.pairing.SafetyCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Modifier.screenPadding(): Modifier = this.safeDrawingPadding().padding(horizontal = 4.dp)

@Composable
fun Header(title: String, onBack: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
        Spacer(Modifier.width(4.dp))
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
fun SettingsScreen(peer: PeerEntity, onBack: () -> Unit, onShowMyCode: () -> Unit, onSearch: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val s = container.settings
    val scope = rememberCoroutineScope()

    val dark by s.dark.collectAsState()
    val appLock by s.appLock.collectAsState()
    val blockScreenshots by s.blockScreenshots.collectAsState()
    val preview by s.notificationPreview.collectAsState()
    val receipts by s.readReceipts.collectAsState()
    val typing by s.typingIndicator.collectAsState()
    val showConnectionType by s.showConnectionType.collectAsState()
    val relayUrl by s.relayUrl.collectAsState()
    val relayToken by s.relayToken.collectAsState()
    val laptop by s.laptop.collectAsState()
    val accent by s.accent.collectAsState()
    val wallpaper by s.wallpaper.collectAsState()
    val bubbleStyle by s.bubbleStyle.collectAsState()
    val myPet by s.myPet.collectAsState()
    val tone by s.tone.collectAsState()
    val muteUntil by s.muteUntil.collectAsState()
    val quietHours by s.quietHours.collectAsState()
    val quietStart by s.quietStart.collectAsState()
    val quietEnd by s.quietEnd.collectAsState()
    val wallpaperPhoto by container.wallpaperPhoto.collectAsState()
    val update by container.updater.state.collectAsState()
    var mutePicker by remember { mutableStateOf(false) }

    // Android's own sound picker; the choice gets a fresh notification channel.
    val tonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val picked = result.data?.let {
            IntentCompat.getParcelableExtra(it, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        }
        val value = when {
            picked == null -> SettingsStore.TONE_SILENT
            picked == Settings.System.DEFAULT_NOTIFICATION_URI -> ""
            else -> picked.toString()
        }
        s.setTone(value)
        Notifications.createChannels(context, s)
    }
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (container.photos.saveWallpaper(uri)) {
                s.setWallpaper(SettingsStore.WALLPAPER_PHOTO)
                container.loadWallpaperPhoto()
                container.themeChanged()
            } else {
                Toast.makeText(context, "Couldn't use that photo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Your profile: a photo and your Instagram username, both sent to them encrypted.
    val myPhoto by container.myPhoto.collectAsState()
    val myInstagram by s.myInstagram.collectAsState()
    var igDraft by remember(myInstagram) { mutableStateOf(myInstagram) }
    val myPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (container.photos.saveMyPhoto(uri)) {
                container.profileChanged()
            } else {
                Toast.makeText(context, "Couldn't use that photo", Toast.LENGTH_SHORT).show()
            }
        }
    }

    var name by remember(peer.name) { mutableStateOf(peer.name) }
    var urlDraft by remember(relayUrl) { mutableStateOf(relayUrl) }
    var tokenDraft by remember(relayToken) { mutableStateOf(relayToken) }
    var laptopUrlDraft by remember(laptop) { mutableStateOf(laptop.url) }
    var laptopTokenDraft by remember(laptop) { mutableStateOf(laptop.token) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }
    var confirmRepair by remember { mutableStateOf(false) }
    var autoDeletePicker by remember { mutableStateOf(false) }
    // Hidden settings (the relay server), shown after tapping the About text 7 times.
    var advanced by rememberSaveable { mutableStateOf(false) }
    // Re-checked when you come back from the battery settings.
    var batteryCheck by remember { mutableIntStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) batteryCheck++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var testBuildPrompt by remember { mutableStateOf(false) }
    var crashes by remember { mutableStateOf(CrashLog.entries(context)) }
    var reportDialog by remember { mutableStateOf(false) }

    // Backup: ask for a passphrase, then where to save, then write it on the app's own scope.
    val backupRunning by container.backupRunning.collectAsState()
    val lastBackup by s.lastBackup.collectAsState()
    var backupDialog by remember { mutableStateOf(false) }
    var backupPass by remember { mutableStateOf<CharArray?>(null) }
    val backupSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pass = backupPass
        backupPass = null
        if (uri == null || pass == null) {
            pass?.fill(' ')
            return@rememberLauncherForActivityResult
        }
        val appContext = context.applicationContext
        container.appScope.launch {
            val ok = try {
                val out = appContext.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IllegalStateException("Couldn't open the file")
                out.use { container.backup(it, pass) }
                true
            } catch (e: Exception) {
                android.util.Log.w("NookBackup", "Backup failed", e)
                try { DocumentsContract.deleteDocument(appContext.contentResolver, uri) } catch (_: Exception) {}
                false
            } finally {
                pass.fill(' ')
            }
            if (ok) container.settings.setLastBackup(System.currentTimeMillis())
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    appContext,
                    if (ok) "Backup saved. Keep the passphrase somewhere safe." else "Backup failed",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // Settings, Customize (the shared look) and Media (what you've sent each other).
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var viewingId by remember { mutableStateOf<String?>(null) }
    val allMessages by container.chat.chatMessages.collectAsState(initial = emptyList())
    val messages = remember(allMessages) {
        val t = System.currentTimeMillis()
        allMessages.filter { m -> m.expireAt.let { it == null || it > t } }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .screenPadding()
        ) {
            Header("Settings", onBack)
            TabRow(
                selectedTabIndex = tab,
                containerColor = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
            ) {
                listOf("Settings", "Customize", "Media").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            when (tab) {
            0 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            ProfileCard(peer)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                QuickAction(Icons.Filled.Search, "Search", onSearch)
                QuickAction(NookIcons.BellOff, if (muteUntil > System.currentTimeMillis()) "Muted" else "Mute") { mutePicker = true }
                QuickAction(Icons.Filled.Share, "My code", onShowMyCode)
            }

            Group("This chat") {
                Item(NookIcons.Palette, "Customize", "Theme, accent and wallpaper") { tab = 1 }
                Item(
                    icon = NookIcons.Clock,
                    title = "Disappearing messages",
                    subtitle = ChatRepository.disappearLabel(peer.disappearSeconds),
                    onClick = { autoDeletePicker = true },
                )
            }

            Group("Your profile") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar("", remember(myPhoto) { myPhoto?.asImageBitmap() }, 64.dp, description = "Your profile photo")
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            TextButton(onClick = {
                                myPhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }) { Text(if (myPhoto == null) "Add profile photo" else "Change photo") }
                            if (myPhoto != null) {
                                TextButton(onClick = {
                                    container.photos.myPhotoPath.delete()
                                    container.profileChanged()
                                }) { Text("Remove photo") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = igDraft,
                        onValueChange = { igDraft = it.take(80) },
                        label = { Text("Your Instagram username") },
                        prefix = { Text("@") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val cleaned = SettingsStore.cleanInstagram(igDraft)
                    AnimatedVisibility(igDraft.trim() != myInstagram && (cleaned.isNotEmpty() || igDraft.isBlank())) {
                        TextButton(onClick = {
                            s.setMyInstagram(cleaned)
                            igDraft = cleaned
                            container.profileChanged()
                        }) { Text("Save username") }
                    }
                }
            }

            Group("Contact") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.take(40) },
                        label = { Text("Their name") },
                        leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AnimatedVisibility(name.trim() != peer.name && name.isNotBlank()) {
                        TextButton(onClick = { scope.launch { container.chat.rename(name) } }) { Text("Save name") }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Safety code",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    SafetyCode(peer.safetyCode)
                }
                Item(Icons.Filled.Share, "Show my pairing code", onClick = onShowMyCode)
                Item(Icons.Filled.Refresh, "Pair again") {
                    confirmRepair = true
                }
                Item(Icons.Filled.Home, "Add to home screen") {
                    if (!Notifications.pinShortcut(context, peer.name)) {
                        Toast.makeText(context, "Your home screen app doesn't allow shortcuts", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            Group("Privacy") {
                Toggle(Icons.Filled.Lock, "App lock", appLock) { on ->
                    val activity = context as? FragmentActivity
                    if (on && (activity == null || !MainActivity.canAuthenticate(activity))) {
                        Toast.makeText(context, "Set a screen lock on your phone first", Toast.LENGTH_LONG).show()
                    } else {
                        s.setAppLock(on)
                    }
                }
                Toggle(NookIcons.Camera, "Block screenshots", blockScreenshots, s::setBlockScreenshots)
            }

            Group("Messages") {
                Toggle(NookIcons.DoneAll, "Read receipts", receipts, s::setReadReceipts)
                Toggle(
                    Icons.Filled.Edit,
                    "Send typing indicator",
                    typing,
                    s::setTypingIndicator,
                )
            }

            Group("Notifications") {
                Toggle(Icons.Filled.Notifications, "Show text in notifications", preview, s::setNotificationPreview)
                Item(
                    icon = NookIcons.MusicNote,
                    title = "Sound",
                    subtitle = toneLabel(context, tone),
                    onClick = {
                        val current: Uri? = when (tone) {
                            SettingsStore.TONE_SILENT -> null
                            "" -> Settings.System.DEFAULT_NOTIFICATION_URI
                            else -> Uri.parse(tone)
                        }
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Message sound")
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_NOTIFICATION_URI)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current)
                        try {
                            tonePicker.launch(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "No sound picker on this phone", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                Item(
                    icon = NookIcons.BellOff,
                    title = "Mute",
                    subtitle = muteLabel(muteUntil),
                    onClick = { mutePicker = true },
                )
                Toggle(
                    NookIcons.Moon,
                    "Quiet hours",
                    quietHours,
                    s::setQuietHours,
                )
                AnimatedVisibility(quietHours) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 66.dp, end = 16.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { pickTime(context, quietStart, s::setQuietStart) }) {
                            Text("From ${Format.clock(quietStart)}")
                        }
                        OutlinedButton(onClick = { pickTime(context, quietEnd, s::setQuietEnd) }) {
                            Text("To ${Format.clock(quietEnd)}")
                        }
                    }
                }
            }

            // Battery only shows when Nook is restricted. The relay server is technical (and changing
            // it on one phone breaks the chat), so it's hidden until you tap the About text 7 times.
            val unrestricted = remember(batteryCheck) { isIgnoringBattery(context) }
            val showRelay = advanced || relayUrl != SettingsStore.DEFAULT_RELAY
            if (!unrestricted || showRelay || showConnectionType) Group("Connection") {
                if (advanced || showConnectionType) {
                    Toggle(
                        Icons.Filled.Info,
                        "Show connection type",
                        showConnectionType,
                        s::setShowConnectionType,
                    )
                }
                if (!unrestricted) {
                    Item(
                        icon = Icons.Filled.Refresh,
                        title = "Battery optimisation",
                        subtitle = "Restricted",
                        warn = true,
                        onClick = { openBatterySettings(context) },
                    )
                }
                if (showRelay) {
                    var relayOpen by remember { mutableStateOf(false) }
                    Item(
                        icon = Icons.AutoMirrored.Filled.Send,
                        title = "Relay server",
                        subtitle = relayUrl.removePrefix("https://"),
                        onClick = { relayOpen = !relayOpen },
                    )
                    AnimatedVisibility(relayOpen) {
                        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                            OutlinedTextField(
                                value = urlDraft,
                                onValueChange = { urlDraft = it },
                                label = { Text("Server") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = tokenDraft,
                                onValueChange = { tokenDraft = it },
                                label = { Text("Access token (optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (urlDraft.trim().trimEnd('/') != relayUrl || tokenDraft.trim() != relayToken) {
                                    TextButton(onClick = {
                                        val url = urlDraft.trim()
                                        if (url.isNotBlank() && !url.startsWith("https://")) {
                                            Toast.makeText(context, "Use an https:// address", Toast.LENGTH_SHORT).show()
                                        } else {
                                            s.setRelay(url, tokenDraft)
                                            container.kickOutbox()
                                        }
                                    }) { Text("Save") }
                                }
                                if (relayUrl != SettingsStore.DEFAULT_RELAY) {
                                    TextButton(onClick = { s.setRelay(SettingsStore.DEFAULT_RELAY, "") }) { Text("Reset to ntfy.sh") }
                                }
                            }
                            // Your own relay, tried before the one above. The other phone gets it by itself.
                            OutlinedTextField(
                                value = laptopUrlDraft,
                                onValueChange = { laptopUrlDraft = it },
                                label = { Text("Laptop server (optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = laptopTokenDraft,
                                onValueChange = { laptopTokenDraft = it },
                                label = { Text("Laptop access token") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (laptopUrlDraft.trim().trimEnd('/') != laptop.url || laptopTokenDraft.trim() != laptop.token) {
                                    TextButton(onClick = {
                                        val url = laptopUrlDraft.trim()
                                        if (url.isNotBlank() && !url.startsWith("https://")) {
                                            Toast.makeText(context, "Use an https:// address", Toast.LENGTH_SHORT).show()
                                        } else {
                                            container.setLaptop(url, laptopTokenDraft)
                                        }
                                    }) { Text("Save laptop") }
                                }
                                if (laptop.isSet) {
                                    TextButton(onClick = { container.setLaptop("", "") }) { Text("Remove laptop") }
                                }
                            }
                        }
                    }
                }
            }

            Group("Data") {
                Item(
                    Icons.Filled.Lock,
                    "Back up chat",
                    when {
                        backupRunning -> "Backing up… keep Nook open"
                        lastBackup == 0L -> "Never backed up from this phone"
                        else -> "Last backup: ${Format.day(lastBackup)}, ${Format.time(lastBackup)}"
                    },
                ) {
                    if (!backupRunning) backupDialog = true
                }
                Item(Icons.Filled.Delete, "Delete all messages") { confirmClear = true }
                Item(Icons.Filled.Warning, "Delete everything and unpair", danger = true) {
                    confirmWipe = true
                }
            }

            Group("About") {
                val updater = container.updater
                if (update !is Updater.State.NotSetUp) {
                    Item(
                        icon = NookIcons.Update,
                        title = when (val u = update) {
                            is Updater.State.Available -> if (u.prerelease) "Test build ${u.version}" else "Update to ${u.version}"
                            is Updater.State.Downloading -> "Updating to ${u.version}"
                            is Updater.State.Ready -> "Install ${u.version} now"
                            is Updater.State.Installing -> "Installing ${u.version}…"
                            is Updater.State.Failed -> if (u.retry != null) "Try updating again" else "Check for updates"
                            else -> "Check for updates"
                        },
                        subtitle = when (val u = update) {
                            Updater.State.Checking -> "Checking GitHub…"
                            Updater.State.UpToDate -> "You're on the latest version (${updater.currentVersion})"
                            is Updater.State.Available ->
                                if (u.sizeBytes > 0) "%.1f MB".format(u.sizeBytes / 1_000_000.0) else null
                            is Updater.State.Downloading -> "Downloading… ${u.percent}%. You can leave Nook."
                            is Updater.State.Ready -> if (updater.canInstall()) "Downloaded" else "Tap to let Nook install it"
                            is Updater.State.Installing -> null
                            is Updater.State.Failed -> u.reason
                            else -> "Version ${updater.currentVersion}"
                        },
                        warn = update is Updater.State.Available,
                        onClick = {
                            scope.launch {
                                when (val u = update) {
                                    is Updater.State.Available -> updater.start(u)
                                    is Updater.State.Ready -> updater.installNow()
                                    Updater.State.Checking, is Updater.State.Downloading, is Updater.State.Installing -> Unit
                                    else -> {
                                        val retry = (u as? Updater.State.Failed)?.retry
                                        if (retry != null) {
                                            updater.start(retry)
                                        } else {
                                            val found = updater.check(includeTestBuilds = true)
                                            if (found is Updater.State.Available && found.prerelease) testBuildPrompt = true
                                        }
                                    }
                                }
                            }
                        },
                    )
                }
                Item(
                    icon = NookIcons.FileOutline,
                    title = "Report a problem",
                    subtitle = when (crashes.size) {
                        0 -> "No crashes recorded"
                        1 -> "1 crash recorded"
                        else -> "${crashes.size} crashes recorded"
                    },
                ) { reportDialog = true }
                var taps by remember { mutableIntStateOf(0) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            taps++
                            if (taps >= 7 && !advanced) {
                                advanced = true
                                Toast.makeText(context, "Advanced settings shown", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(16.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    IconBadge(Icons.Filled.Info, MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "Nook ${container.updater.currentVersion}. End-to-end encrypted. No accounts, no phone numbers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
            }
            1 -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Group("Appearance") {
                // The whole look is shared with them: changing any of it changes it on their phone too.
                Toggle(NookIcons.Moon, "Dark theme", dark) { s.setDark(it); container.themeChanged() }
                SectionLabel(NookIcons.Palette, "Accent colour", Accents.getOrNull(accent)?.name.orEmpty())
                AccentPicker(selected = accent, dark = dark, onPick = { s.setAccent(it); container.themeChanged() })
                SectionLabel(NookIcons.ChatBubble, "Bubble style", if (bubbleStyle == 1) "Tailed" else "Rounded")
                BubbleStylePicker(selected = bubbleStyle, onPick = { s.setBubbleStyle(it); container.themeChanged() })
                SectionLabel(NookIcons.Gallery, "Chat wallpaper", when {
                    wallpaper == SettingsStore.WALLPAPER_PHOTO -> "Your photo"
                    else -> WallpaperNames.getOrNull(wallpaper) ?: "Plain"
                })
                WallpaperPicker(
                    selected = wallpaper,
                    photo = wallpaperPhoto?.asImageBitmap(),
                    dark = dark,
                    onPick = { id ->
                        s.setWallpaper(id)
                        container.photos.deleteWallpaper()
                        container.wallpaperPhoto.value = null
                        container.themeChanged()
                    },
                    onPickPhoto = {
                        wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                )
                Spacer(Modifier.height(8.dp))
            }
            Group("Chat pets") {
                SectionLabel(NookIcons.StickerOutline, "Your pet", PetNames.getOrNull(myPet).orEmpty())
                PetPicker(selected = myPet, onPick = { s.setMyPet(it); container.petChanged() })
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(32.dp))
            }
            else -> SharedTabs(messages, peer.name, onOpenMedia = { viewingId = it.id })
            }
        }

        val viewing = viewingId?.let { id -> messages.firstOrNull { it.id == id } }
        if (viewing != null) {
            val album = remember(messages) {
                messages.filter {
                    !it.deleted && !it.viewOnce && it.mediaFile != null && !it.isKeyboardImage &&
                        (it.kind == MessageEntity.KIND_PHOTO || it.kind == MessageEntity.KIND_VIDEO)
                }
            }
            PhotoViewer(m = viewing, peerName = peer.name, onClose = { viewingId = null }, album = album)
        }
    }

    if (testBuildPrompt) {
        val u = container.updater.state.collectAsState().value as? Updater.State.Available
        if (u == null || !u.prerelease) {
            testBuildPrompt = false
        } else {
            AlertDialog(
                onDismissRequest = { testBuildPrompt = false },
                title = { Text("Test build available") },
                text = {
                    Text(
                        "Nook ${u.version} is a test build with the newest changes. It may have bugs. " +
                            "Once you're on it, you'll be offered newer test builds here and the next stable update in the chat."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        testBuildPrompt = false
                        container.updater.start(u)
                    }) { Text("Update") }
                },
                dismissButton = { TextButton(onClick = { testBuildPrompt = false }) { Text("Not now") } },
            )
        }
    }

    if (reportDialog) {
        ReportDialog(
            report = CrashLog.report(crashes),
            onClear = if (crashes.isEmpty()) null else ({
                CrashLog.clear(context)
                crashes = emptyList()
            }),
            onClose = { reportDialog = false },
        )
    }

    if (autoDeletePicker) {
        AlertDialog(
            onDismissRequest = { autoDeletePicker = false },
            title = { Text("Disappearing messages") },
            text = {
                Column {
                    Text(
                        "New messages are removed from both phones after this time. Starred messages disappear too.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    for (secs in ChatRepository.DISAPPEAR_OPTIONS) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    autoDeletePicker = false
                                    container.appScope.launch {
                                        container.chat.setDisappearing(secs)
                                        container.kickOutbox()
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = peer.disappearSeconds == secs, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(ChatRepository.disappearLabel(secs))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { autoDeletePicker = false }) { Text("Close") } },
        )
    }

    if (mutePicker) {
        val options = listOf(
            "Off" to 0L,
            "For 1 hour" to 60 * 60 * 1000L,
            "For 8 hours" to 8 * 60 * 60 * 1000L,
            "Until I turn it back on" to SettingsStore.MUTE_ALWAYS,
        )
        AlertDialog(
            onDismissRequest = { mutePicker = false },
            title = { Text("Mute notifications") },
            text = {
                Column {
                    Text(
                        "Messages still arrive and show up, just without sound or vibration.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    val now = System.currentTimeMillis()
                    for ((label, length) in options) {
                        val chosen = when (length) {
                            0L -> muteUntil <= now
                            SettingsStore.MUTE_ALWAYS -> muteUntil == SettingsStore.MUTE_ALWAYS
                            else -> false
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(selected = chosen, role = Role.RadioButton) {
                                    mutePicker = false
                                    s.setMuteUntil(
                                        when (length) {
                                            0L -> 0L
                                            SettingsStore.MUTE_ALWAYS -> SettingsStore.MUTE_ALWAYS
                                            else -> System.currentTimeMillis() + length
                                        }
                                    )
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = chosen, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { mutePicker = false }) { Text("Close") } },
        )
    }

    if (confirmRepair) {
        AlertDialog(
            onDismissRequest = { confirmRepair = false },
            title = { Text("Pair again?") },
            text = {
                Text(
                    "Use this when ${peer.name} reinstalled Nook or moved to a new phone without a backup. " +
                        "Your messages stay on this phone. You both go through pairing again, and if their " +
                        "security code changed, the chat will tell you so you can compare it."
                )
            },
            confirmButton = {
                Button(onClick = {
                    confirmRepair = false
                    container.repairing.value = true
                }) { Text("Pair again") }
            },
            dismissButton = { OutlinedButton(onClick = { confirmRepair = false }) { Text("Cancel") } },
        )
    }

    if (backupDialog) {
        BackupDialog(
            onCancel = { backupDialog = false },
            onConfirm = { pass ->
                backupDialog = false
                backupPass = pass
                backupSaver.launch("nook-backup-${java.time.LocalDate.now()}.nookbackup")
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all messages?") },
            text = { Text("They're removed from this phone. Their phone keeps its copy.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { container.chat.deleteAllMessages() }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Delete everything?") },
            text = {
                Text(
                    "Your keys, all messages and settings are destroyed. To chat again you'll both need to pair " +
                        "from scratch. Nook will close."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmWipe = false
                        container.wipeEverything()
                        (context as? FragmentActivity)?.finishAndRemoveTask()
                        Process.killProcess(Process.myPid())
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("Delete everything") }
            },
            dismissButton = { OutlinedButton(onClick = { confirmWipe = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BackupDialog(onCancel: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var pass by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val tooShort = pass.length < BackupCrypto.MIN_PASSPHRASE
    val mismatch = again.isNotEmpty() && again != pass
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Back up chat") },
        text = {
            Column {
                Text(
                    "Saves messages, photos, voice notes, videos, files, settings and keys in one encrypted file. " +
                        "Save it somewhere off this phone, like Drive or your laptop.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Without the passphrase the backup can't be opened, and nobody can reset it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Passphrase") },
                    supportingText = { Text("At least ${BackupCrypto.MIN_PASSPHRASE} characters") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = again,
                    onValueChange = { again = it },
                    label = { Text("Type it again") },
                    isError = mismatch,
                    supportingText = { if (mismatch) Text("Doesn't match") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(pass.toCharArray()) }, enabled = !tooShort && again == pass) {
                Text("Choose where to save")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Shows exactly what would be shared. Nothing leaves the phone until Share is tapped and an app is picked. */
@Composable
private fun ReportDialog(report: String, onClear: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Report a problem") },
        text = {
            Column {
                Text(
                    "This is only on your phone. Nook never sends it by itself. Read it through, then share it if you want to.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    report,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                context.startActivity(Intent.createChooser(send, "Share report"))
            }) { Text("Share") }
        },
        dismissButton = {
            if (onClear != null) TextButton(onClick = onClear) { Text("Clear") }
            TextButton(onClick = onClose) { Text("Close") }
        },
    )
}

@Composable
private fun ProfileCard(peer: PeerEntity) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PeerAvatar(peer.name, 76.dp)
        Spacer(Modifier.height(10.dp))
        Text(peer.name, style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "End-to-end encrypted",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuickAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 8.dp),
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.animateContentSize(), content = content)
    }
}

@Composable
private fun IconBadge(icon: ImageVector, tint: Color) {
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Toggle(icon: ImageVector, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val flip: (Boolean) -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onChange(it)
    }
    // The whole row is one switch for TalkBack, read as its title.
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = flip)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun Item(
    icon: ImageVector,
    title: String,
    /** A current value or status (never a description); null for none. */
    subtitle: String? = null,
    danger: Boolean = false,
    warn: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = when {
        danger -> MaterialTheme.colorScheme.error
        warn -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
    }
}

@Composable
private fun SectionLabel(icon: ImageVector, title: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Rows of accent colour swatches. */
@Composable
private fun AccentPicker(selected: Int, dark: Boolean, onPick: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 66.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in Accents.indices.chunked(6)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (i in row) {
                    val chosen = i == selected
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(accentSwatch(i, dark))
                            .border(
                                width = if (chosen) 3.dp else 0.dp,
                                color = if (chosen) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = CircleShape,
                            )
                            .selectable(selected = chosen, role = Role.RadioButton) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPick(i)
                            }
                            .semantics { contentDescription = Accents[i].name },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (chosen) {
                            Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Rounded or tailed bubbles, each shown as a tiny pair of bubbles. */
@Composable
private fun BubbleStylePicker(selected: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 66.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for ((style, name) in listOf(0 to "Rounded", 1 to "Tailed")) {
            val chosen = style == selected
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .border(
                        width = if (chosen) 2.dp else 1.dp,
                        color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    .selectable(selected = chosen, role = Role.RadioButton) { onPick(style) }
                    .padding(10.dp),
            ) {
                MiniBubble(mine = false, style = style)
                Spacer(Modifier.height(4.dp))
                MiniBubble(mine = true, style = style)
                Spacer(Modifier.height(6.dp))
                Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}

@Composable
private fun MiniBubble(mine: Boolean, style: Int) {
    val shape = if (style == 1) {
        TailedBubbleShape(mine, withTail = true, radius = 10.dp, tail = 5.dp)
    } else if (mine) {
        RoundedCornerShape(10.dp, 10.dp, 3.dp, 10.dp)
    } else {
        RoundedCornerShape(10.dp, 10.dp, 10.dp, 3.dp)
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            Modifier
                .width(if (mine) 64.dp else 80.dp)
                .height(20.dp)
                .background(
                    if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape,
                )
        )
    }
}

/** No pet, or one of the built-in ones. */
@Composable
private fun PetPicker(selected: Int, onPick: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (row in PetNames.indices.chunked(4)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in row) {
                    val chosen = i == selected
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = if (chosen) 2.dp else 1.dp,
                                color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(16.dp),
                            )
                            .selectable(selected = chosen, role = Role.RadioButton) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPick(i)
                            }
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        PetPicture(i, Modifier.fillMaxWidth().height(32.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(PetNames[i], style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
                // Keeps the tiles the same size if the last row isn't full.
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Built-in backgrounds as small previews, then "Your photo". */
@Composable
private fun WallpaperPicker(
    selected: Int,
    photo: androidx.compose.ui.graphics.ImageBitmap?,
    dark: Boolean,
    onPick: (Int) -> Unit,
    onPickPhoto: () -> Unit,
) {
    val ids = WallpaperNames.indices.toList() + SettingsStore.WALLPAPER_PHOTO
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 66.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(ids) { _, id ->
            val isPhoto = id == SettingsStore.WALLPAPER_PHOTO
            val chosen = id == selected
            val name = if (isPhoto) "Your photo" else WallpaperNames[id]
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .width(64.dp)
                        .aspectRatio(9f / 16f)
                        .clip(RoundedCornerShape(12.dp))
                        .border(
                            width = if (chosen) 3.dp else 1.dp,
                            color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .selectable(selected = chosen, role = Role.RadioButton) {
                            if (isPhoto) onPickPhoto() else onPick(id)
                        }
                        .semantics { contentDescription = "$name wallpaper" },
                    contentAlignment = Alignment.Center,
                ) {
                    ChatWallpaper(
                        id = if (isPhoto && photo == null) 0 else id,
                        photo = if (isPhoto) photo else null,
                        dark = dark,
                        modifier = Modifier.matchParentSize(),
                    )
                    if (isPhoto && photo == null) {
                        Icon(NookIcons.Gallery, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    name,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private fun toneLabel(context: Context, tone: String): String = when (tone) {
    "" -> "Phone's default sound"
    SettingsStore.TONE_SILENT -> "None"
    else -> try {
        RingtoneManager.getRingtone(context, Uri.parse(tone))?.getTitle(context) ?: "Custom sound"
    } catch (e: Exception) {
        "Custom sound"
    }
}

private fun muteLabel(until: Long): String {
    val now = System.currentTimeMillis()
    return when {
        until == SettingsStore.MUTE_ALWAYS -> "Muted until you turn it back on"
        until > now -> "Muted until ${Format.time(until)}" + if (Format.dayKey(until) != Format.dayKey(now)) " tomorrow" else ""
        else -> "Off"
    }
}

private fun pickTime(context: Context, minutes: Int, onPicked: (Int) -> Unit) {
    TimePickerDialog(
        context,
        { _, hour, minute -> onPicked(hour * 60 + minute) },
        minutes / 60,
        minutes % 60,
        DateFormat.is24HourFormat(context),
    ).show()
}

private fun isIgnoringBattery(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

@android.annotation.SuppressLint("BatteryLife")
private fun openBatterySettings(context: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    try {
        if (!isIgnoringBattery(context)) context.startActivity(direct) else
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (e: Exception) {
        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }
}
