package com.arnav.nook.pairing

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.arnav.nook.appContainer
import com.arnav.nook.crypto.BackupCrypto
import com.arnav.nook.crypto.Invite
import com.arnav.nook.crypto.Pairing
import com.arnav.nook.crypto.PairingCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed class Step {
    object Start : Step()
    object Host : Step()
    object Join : Step()
    object Show : Step()
    object Scan : Step()
    class Confirm(val peerKey: ByteArray, val safetyCode: String, val viaInvite: Boolean) : Step()
}

/**
 * First-run flow. Main path: one phone taps "Invite", the other types the code, done.
 * Other ways: show/scan a QR code, or copy/paste the code.
 */
@Composable
fun PairingScreen(onPaired: () -> Unit, onCancel: (() -> Unit)? = null) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var myCode by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf<Step>(Step.Start) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { myCode = container.chat.identity().pairingCode() }

    // Restoring a backup instead of pairing (new phone, or moving from a debug to a release build).
    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var restoreError by remember { mutableStateOf<String?>(null) }
    var restored by remember { mutableStateOf(false) }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            restoreError = null
            restoreUri = uri
        }
    }

    fun restore(uri: Uri, passphrase: CharArray) {
        restoring = true
        restoreError = null
        // On the app's own scope: once files start moving, leaving the screen must not stop it.
        container.appScope.launch {
            try {
                val input = context.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Couldn't open that file.")
                input.use { container.restore(it, passphrase) }
                restoreUri = null
                restored = true
            } catch (e: BackupCrypto.WrongPassphraseException) {
                restoreError = "That passphrase doesn't open this backup."
            } catch (e: BackupCrypto.DamagedException) {
                restoreError = e.message
            } catch (e: IllegalStateException) {
                restoreError = e.message
            } catch (e: Exception) {
                restoreError = "Couldn't restore: ${e.message}"
            } finally {
                passphrase.fill(' ')
                restoring = false
            }
        }
    }

    fun confirm(key: ByteArray, viaInvite: Boolean, back: Step) {
        scope.launch {
            try {
                val result = container.chat.preview(key)
                error = null
                step = Step.Confirm(key, result.safetyCode, viaInvite)
            } catch (e: Pairing.SamePhoneException) {
                error = "That's this phone's own code. Use the code from their phone."
                step = back
            } catch (e: Exception) {
                error = "Couldn't read that code."
                step = back
            }
        }
    }

    fun accept(text: String) {
        val key = PairingCode.decode(text)
        if (key == null) {
            error = "That isn't a Nook pairing code."
            step = Step.Show
            return
        }
        confirm(key, viaInvite = false, back = Step.Show)
    }

    // "Pair again" from Settings: back on the first step returns to the chat unchanged.
    BackHandler(enabled = step == Step.Start && onCancel != null) { onCancel?.invoke() }

    BackHandler(enabled = step != Step.Start) {
        error = null
        step = when (step) {
            Step.Scan -> Step.Show
            else -> Step.Start
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (val s = step) {
            Step.Start -> StartStep(
                onInvite = { error = null; step = Step.Host },
                onJoin = { error = null; step = Step.Join },
                onOther = { error = null; step = Step.Show },
                onRestore = { restorePicker.launch(arrayOf("*/*")) },
                onCancel = onCancel,
            )
            Step.Host -> HostStep(
                onPeer = { key -> confirm(key, viaInvite = true, back = Step.Start) },
                onCancel = { step = Step.Start },
            )
            Step.Join -> JoinStep(
                onPeer = { key -> confirm(key, viaInvite = true, back = Step.Join) },
                onCancel = { step = Step.Start },
                outerError = error,
            )
            Step.Show -> ShowCode(
                myCode = myCode,
                error = error,
                onScan = { error = null; step = Step.Scan },
                onCopy = { myCode?.let { clipboard.setText(AnnotatedString(it)) } },
                onPaste = {
                    val text = clipboard.getText()?.text
                    if (text.isNullOrBlank()) error = "The clipboard is empty." else accept(text)
                },
            )
            Step.Scan -> ScanStep(
                onCode = { accept(it) },
                onCancel = { step = Step.Show },
            )
            is Step.Confirm -> ConfirmStep(
                safetyCode = s.safetyCode,
                myCode = myCode,
                viaInvite = s.viaInvite,
                onPair = { name ->
                    scope.launch {
                        if (container.chat.pair(name, s.peerKey)) container.settings.setKeyChangeUnchecked(true)
                        // Send them my profile (username and photo) on the new pairing.
                        container.profileChanged()
                        onPaired()
                    }
                },
                onRestart = { step = if (s.viaInvite) Step.Start else Step.Scan },
            )
        }
    }

    restoreUri?.let { uri ->
        RestoreDialog(
            busy = restoring,
            error = restoreError,
            onCancel = { if (!restoring) restoreUri = null },
            onRestore = { pass -> restore(uri, pass) },
        )
    }

    if (restored) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Chat restored") },
            text = {
                Text(
                    "Nook will restart to open it.\n\nThen remove Nook from the old phone (or use Delete everything " +
                        "there), so the two copies don't get out of step."
                )
            },
            confirmButton = {
                Button(onClick = {
                    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                    launch?.component?.let { context.startActivity(Intent.makeRestartActivityTask(it)) }
                    Runtime.getRuntime().exit(0)
                }) { Text("Restart Nook") }
            },
        )
    }
}

@Composable
private fun RestoreDialog(busy: Boolean, error: String?, onCancel: () -> Unit, onRestore: (CharArray) -> Unit) {
    var pass by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Restore from a backup") },
        text = {
            Column {
                Text(
                    "This moves your chat to this phone: messages, media, settings and keys. Afterwards, remove " +
                        "Nook from the old phone.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Backup passphrase") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (busy) {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Restoring… keep Nook open", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onRestore(pass.toCharArray()) }, enabled = !busy && pass.isNotEmpty()) { Text("Restore") }
        },
        dismissButton = { TextButton(onClick = onCancel, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun StartStep(
    onInvite: () -> Unit,
    onJoin: () -> Unit,
    onOther: () -> Unit,
    onRestore: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(72.dp))
        Text("Nook", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(
            "A private line between two phones.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(64.dp))
        Button(onClick = onInvite, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Invite someone") }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onJoin, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("I have a code") }
        Spacer(Modifier.height(24.dp))
        Text(
            "One of you invites, the other types the code. That's it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(32.dp))
        TextButton(onClick = onOther) { Text("Other ways: QR code or paste") }
        if (onCancel != null) {
            TextButton(onClick = onCancel) { Text("Cancel, keep the current pairing") }
        } else {
            TextButton(onClick = onRestore) { Text("Restore from a backup") }
        }
    }
}

@Composable
private fun HostStep(onPeer: (ByteArray) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val clipboard = LocalClipboardManager.current
    var code by remember { mutableStateOf(Invite.newCode()) }
    var expired by remember { mutableStateOf(false) }
    var startedAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(code) {
        expired = false
        startedAt = System.currentTimeMillis()
        val me = container.chat.identity()
        val peer = InviteSession(container.relay, me).host(code)
        if (peer != null) onPeer(peer) else expired = true
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val left = ((InviteSession.HOST_TIMEOUT_MS - (now - startedAt)) / 1000).coerceAtLeast(0)

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Text("Your invite code", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(24.dp))
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Text(
                Invite.pretty(code),
                fontFamily = FontFamily.Monospace,
                fontSize = 30.sp,
                letterSpacing = 2.sp,
                color = if (expired) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { clipboard.setText(AnnotatedString(Invite.pretty(code))) }, enabled = !expired) {
                Text("Copy")
            }
            TextButton(
                enabled = !expired,
                onClick = {
                    val send = Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "My Nook invite code: ${Invite.pretty(code)} (works once, for 10 minutes)")
                    context.startActivity(Intent.createChooser(send, "Share invite code"))
                },
            ) { Text("Share") }
        }
        Spacer(Modifier.height(24.dp))
        if (expired) {
            Text("This code has expired.", color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            Button(onClick = { code = Invite.newCode() }) { Text("Make a new code") }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Waiting for them to enter it…  ${left / 60}:${"%02d".format(left % 60)}")
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            "On their phone: open Nook, tap \"I have a code\" and type this. It works once and expires in 10 minutes. " +
                "Telling them in person or on a call is safest.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun JoinStep(onPeer: (ByteArray) -> Unit, onCancel: () -> Unit, outerError: String?) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(outerError) }
    val focus = remember { FocusRequester() }
    val normalized = Invite.normalize(input)

    LaunchedEffect(Unit) { focus.requestFocus() }

    fun connect() {
        val code = normalized ?: return
        connecting = true
        error = null
        scope.launch {
            val me = container.chat.identity()
            val peer = InviteSession(container.relay, me).join(code)
            connecting = false
            if (peer != null) {
                onPeer(peer)
            } else {
                error = "No one answered. Check the code, and that their invite screen is still open."
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))
        Text("Enter their code", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "The 12-character code shown on their phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it.take(20).uppercase() },
            placeholder = { Text("XXXX-XXXX-XXXX", fontFamily = FontFamily.Monospace) },
            singleLine = true,
            enabled = !connecting,
            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 2.sp),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { connect() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Spacer(Modifier.height(20.dp))
        if (connecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Connecting…")
            }
        } else {
            Button(onClick = { connect() }, enabled = normalized != null, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Connect")
            }
        }
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Text(error!!, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel, enabled = !connecting) { Text("Back") }
    }
}

@Composable
private fun ShowCode(
    myCode: String?,
    error: String?,
    onScan: () -> Unit,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Pair with a QR code", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(24.dp))
        if (myCode != null) QrCode(myCode) else Spacer(Modifier.height(260.dp))
        Spacer(Modifier.height(24.dp))
        Text(
            "Sit together. Each of you scans the other's code, so both phones have scanned once.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text("Scan their code") }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton(onClick = onCopy) { Text("Copy my code") }
            TextButton(onClick = onPaste) { Text("Paste their code") }
        }
    }
}

@Composable
private fun ScanStep(onCode: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(Manifest.permission.CAMERA) }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Scan their code", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Point the camera at the code on their phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (granted) {
                QrScanner(
                    isValid = { PairingCode.decode(it) != null },
                    onCode = onCode,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Camera access is needed to scan.", textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { launcher.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel) { Text("Back") }
    }
}

@Composable
private fun ConfirmStep(
    safetyCode: String,
    myCode: String?,
    viaInvite: Boolean,
    onPair: (String) -> Unit,
    onRestart: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var showMine by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Text(if (viaInvite) "Connected" else "Check the safety code", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Text(
            if (viaInvite) {
                "The same numbers are on their phone now. Comparing them is optional: the invite code already protects you."
            } else {
                "Once they've scanned your code, the same numbers appear on their phone. If they match, nobody is in the middle."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        SafetyCode(safetyCode)
        Spacer(Modifier.height(24.dp))

        if (viaInvite) {
            // Both phones already have each other's key.
        } else if (showMine && myCode != null) {
            QrCode(myCode, size = 220.dp)
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { showMine = false }) { Text("Hide my code") }
        } else {
            TextButton(onClick = { showMine = true }) { Text("Show my code for them to scan") }
        }
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(40) },
            label = { Text("Their name") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { saving = true; onPair(name) },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Start chatting") }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRestart) { Text(if (viaInvite) "Start over" else "Scan again") }
    }
}

@Composable
fun SafetyCode(code: String) {
    val groups = code.split(" ")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            groups.chunked(3).forEach { row ->
                Text(
                    row.joinToString("   "),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 22.sp,
                    letterSpacing = 1.sp,
                )
            }
        }
    }
}

private class IntroPage(val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: String, val body: String)

private val introPages = listOf(
    IntroPage(
        androidx.compose.material.icons.Icons.Filled.Favorite,
        "Just the two of you",
        "Nook connects exactly two phones. No accounts, no phone numbers, no contact list.",
    ),
    IntroPage(
        androidx.compose.material.icons.Icons.Filled.Lock,
        "Locked end to end",
        "Every message, photo and voice note is encrypted on your phone. Only theirs can open it.",
    ),
    IntroPage(
        androidx.compose.material.icons.Icons.Filled.Home,
        "Kept on your phones",
        "Chats live only on the two phones. The relay just passes sealed envelopes and forgets them.",
    ),
)

/** First-run welcome: three short pages, then pairing. */
@Composable
fun IntroScreen(onDone: () -> Unit) {
    val pager = androidx.compose.foundation.pager.rememberPagerState { introPages.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == introPages.lastIndex
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                androidx.compose.animation.AnimatedVisibility(!last) {
                    TextButton(onClick = onDone) { Text("Skip") }
                }
            }
            androidx.compose.foundation.pager.HorizontalPager(
                state = pager,
                modifier = Modifier.weight(1f),
            ) { index ->
                val page = introPages[index]
                val offset = (pager.currentPage - index) + pager.currentPageOffsetFraction
                Column(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val f = kotlin.math.abs(offset).coerceIn(0f, 1f)
                            alpha = 1f - f * 0.7f
                            scaleX = 1f - f * 0.12f
                            scaleY = 1f - f * 0.12f
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    IntroGlyph(page.icon)
                    Spacer(Modifier.height(36.dp))
                    Text(page.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        page.body,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                repeat(introPages.size) { i ->
                    val selected = pager.currentPage == i
                    val width by androidx.compose.animation.core.animateDpAsState(if (selected) 22.dp else 8.dp, label = "dot")
                    Box(
                        Modifier
                            .height(8.dp)
                            .width(width)
                            .clip(CircleShape)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                            )
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                androidx.compose.animation.AnimatedContent(last, label = "introButton") { isLast ->
                    Text(if (isLast) "Get started" else "Next", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun IntroGlyph(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val pulse = androidx.compose.animation.core.rememberInfiniteTransition(label = "glyph")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = 1.08f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1600),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "scale",
    )
    Box(contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(170.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
        )
        Box(
            Modifier
                .size(116.dp)
                .clip(CircleShape)
                .background(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(52.dp))
        }
    }
}
