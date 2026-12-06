package com.arnav.nook.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.arnav.nook.appContainer
import com.arnav.nook.pairing.QrCode

/** Shows this phone's code again, for when the other person hasn't scanned it yet. */
@Composable
fun MyCodeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var code by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { code = context.appContainer.chat.identity().pairingCode() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .screenPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Header("My pairing code", onBack)
            Spacer(Modifier.height(32.dp))
            code?.let { QrCode(it) }
            Spacer(Modifier.height(24.dp))
            Text(
                "Let them scan this in Nook on their phone. It only contains your public key, so it's safe to show.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(12.dp))
            TextButton(onClick = { code?.let { clipboard.setText(AnnotatedString(it)) } }) { Text("Copy code") }
        }
    }
}
