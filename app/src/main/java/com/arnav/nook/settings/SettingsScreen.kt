package com.arnav.nook.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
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
fun SettingsScreen(peer: PeerEntity, onBack: () -> Unit, onShowMyCode: () -> Unit) {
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
    val relayUrl by s.relayUrl.collectAsState()
    val relayToken by s.relayToken.collectAsState()

    var name by remember(peer.name) { mutableStateOf(peer.name) }
    var urlDraft by remember(relayUrl) { mutableStateOf(relayUrl) }
    var tokenDraft by remember(relayToken) { mutableStateOf(relayToken) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }
    var autoDeletePicker by remember { mutableStateOf(false) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val text = container.chat.exportText()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    true
                } catch (e: Exception) {
                    false
                }
            }
            Toast.makeText(context, if (ok) "Chat exported" else "Export failed", Toast.LENGTH_SHORT).show()
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .screenPadding()
                .verticalScroll(rememberScrollState())
        ) {
            Header("Settings", onBack)
            ProfileCard(peer)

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
                        "Safety code. It should match the one on their phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    SafetyCode(peer.safetyCode)
                }
                Item(Icons.Filled.Share, "Show my pairing code", "Use it to pair again on a new phone", onClick = onShowMyCode)
            }

            Group("Privacy") {
                Toggle(Icons.Filled.Lock, "App lock", "Ask for fingerprint, face or screen lock when opening Nook", appLock) { on ->
                    val activity = context as? FragmentActivity
                    if (on && (activity == null || !MainActivity.canAuthenticate(activity))) {
                        Toast.makeText(context, "Set a screen lock on your phone first", Toast.LENGTH_LONG).show()
                    } else {
                        s.setAppLock(on)
                    }
                }
                Toggle(NookIcons.Camera, "Block screenshots", "Also hides Nook in the recent apps screen", blockScreenshots, s::setBlockScreenshots)
                Item(
                    icon = NookIcons.Clock,
                    title = "Disappearing messages",
                    subtitle = ChatRepository.disappearLabel(peer.disappearSeconds) + ". Applies to new messages on both phones.",
                    onClick = { autoDeletePicker = true },
                )
            }

            Group("Messages") {
                Toggle(NookIcons.DoneAll, "Read receipts", "Let them see when you've read their messages", receipts, s::setReadReceipts)
                Toggle(
                    Icons.Filled.Edit,
                    "Send typing indicator",
                    "Let them see \"typing…\". Uses more of the free relay's daily limit.",
                    typing,
                    s::setTypingIndicator,
                )
                Toggle(Icons.Filled.Notifications, "Show text in notifications", "Off: notifications only say \"New message\"", preview, s::setNotificationPreview)
            }

            Group("Appearance") {
                Toggle(Icons.Filled.Star, "Dark theme", null, dark, s::setDark)
            }

            Group("Connection") {
                val unrestricted = isIgnoringBattery(context)
                Item(
                    icon = Icons.Filled.Refresh,
                    title = "Battery optimisation",
                    subtitle = if (unrestricted) "Unrestricted, messages arrive instantly" else
                        "Restricted. Tap to allow Nook to run in the background",
                    warn = !unrestricted,
                    onClick = { openBatterySettings(context) },
                )
                var relayOpen by remember { mutableStateOf(false) }
                Item(
                    icon = Icons.AutoMirrored.Filled.Send,
                    title = "Relay server",
                    subtitle = relayUrl.removePrefix("https://"),
                    onClick = { relayOpen = !relayOpen },
                )
                AnimatedVisibility(relayOpen) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        Text(
                            "Encrypted messages pass through this ntfy server. It can't read them. Both phones must use the same server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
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
                    }
                }
            }

            Group("Data") {
                Item(Icons.Filled.Share, "Export chat", "Save a plain .txt copy, for example to your laptop. The copy isn't encrypted.") {
                    exporter.launch("nook-chat.txt")
                }
                Item(Icons.Filled.Delete, "Delete all messages", "On this phone only. Stays paired.") { confirmClear = true }
                Item(Icons.Filled.Warning, "Delete everything and unpair", "Keys, messages and settings. Can't be undone.", danger = true) {
                    confirmWipe = true
                }
            }

            Group("About") {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    IconBadge(Icons.Filled.Info, MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "Nook 1.0. X25519 key agreement, HKDF-SHA256, a hash ratchet for forward secrecy, " +
                            "and AES-256-GCM per message. Messages are padded so their length is hidden. " +
                            "The database is encrypted with SQLCipher, using a key held in the Android Keystore. " +
                            "No accounts, no phone numbers, no Google services.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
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
private fun ProfileCard(peer: PeerEntity) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                peer.name.trim().take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(peer.name, style = MaterialTheme.typography.titleLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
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
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun Toggle(icon: ImageVector, title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    val flip: (Boolean) -> Unit = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onChange(it)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { flip(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = flip)
    }
}

@Composable
private fun Item(
    icon: ImageVector,
    title: String,
    subtitle: String,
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
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
    }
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
