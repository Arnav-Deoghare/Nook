package com.arnav.nook

import android.graphics.Color
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.app.Activity
import android.widget.Toast
import com.arnav.nook.chat.InstagramLink
import com.arnav.nook.chat.sendReelWithPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import androidx.core.content.IntentCompat
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.arnav.nook.lock.LockScreen
import com.arnav.nook.ui.theme.NookTheme
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

open class MainActivity : FragmentActivity() {

    private val locked = mutableStateOf(false)
    private var promptShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = applicationContext.appContainer
        locked.value = container.settings.appLock.value

        // Status and navigation bar icons follow Nook's own light/dark setting, not the phone's.
        lifecycleScope.launch {
            container.settings.dark.collect { dark ->
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
        }

        lifecycleScope.launch {
            combine(container.settings.blockScreenshots, container.forceSecure) { a, b -> a || b }.collect { block ->
                if (block) {
                    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }

        if (savedInstanceState == null) takeShare(intent)

        setContent {
            val dark by container.settings.dark.collectAsState()
            val accent by container.settings.accent.collectAsState()
            val ready by container.ready.collectAsState()
            val isLocked by locked
            NookTheme(darkTheme = dark, accent = accent) {
                when {
                    !ready -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    isLocked -> LockScreen(onUnlock = ::askToUnlock)
                    else -> NookApp()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeShare(intent)
    }

    /** Something shared to Nook from another app: hand it to the chat to send. */
    private fun takeShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { cleanSharedText(it) }?.takeIf { it.isNotBlank() }
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val mime = uri?.let { contentResolver.getType(it) } ?: intent.type
        if (text == null && uri == null) return
        appContainer.incomingShare.value = SharedContent(text, uri, mime)
    }

    override fun onStart() {
        super.onStart()
        appContainer.startRelayIfPaired(this)
        appContainer.updater.checkIfDue(appContainer.appScope)
    }

    override fun onResume() {
        super.onResume()
        if (locked.value) askToUnlock()
    }

    override fun onStop() {
        super.onStop()
        if (appContainer.settings.appLock.value && !isChangingConfigurations) locked.value = true
    }

    private fun askToUnlock() {
        if (promptShowing) return
        if (!canAuthenticate(this)) {
            // No screen lock on the phone, so there is nothing to check against.
            locked.value = false
            return
        }
        promptShowing = true
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    promptShowing = false
                    locked.value = false
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    promptShowing = false
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Nook")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
        )
    }

    companion object {
        const val AUTHENTICATORS =
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

        fun canAuthenticate(activity: FragmentActivity): Boolean =
            BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }
}

/**
 * "Share to Nook" for links and text. An Instagram reel or post is sent straight away with a "Sent"
 * toast, and this closes without showing anything, so you stay in Instagram. The reel goes with its
 * preview picture when Instagram gives one (that can take a few seconds), else as a plain link.
 * Anything else opens the chat with it ready to send, as before.
 */
class QuickShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { cleanSharedText(it) }?.takeIf { it.isNotBlank() }
        if (text == null || InstagramLink.find(text) == null) {
            startActivity(Intent(intent).setClass(this, MainActivity::class.java))
            finish()
            return
        }
        val app = applicationContext
        val container = app.appContainer
        container.startRelayIfPaired(this)
        container.appScope.launch {
            container.ready.first { it }
            val peer = container.chat.currentPeer()
            val sent = peer != null && (sendReelWithPreview(app, text, null) || container.chat.send(text))
            if (sent) container.kickOutbox()
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    app,
                    if (sent) "Sent to ${peer!!.name}" else "Couldn't send. Open Nook to try again.",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        finish()
    }
}

/** Text, a link or a photo/video another app shared to Nook, waiting for the chat to pick it up. */
class SharedContent(val text: String?, val uri: Uri?, val mime: String?)

/**
 * Instagram adds "?igsh=…" to shared links, which tells Instagram who shared it when the link is
 * opened. Nook drops it (and other query parameters on Instagram links) before sending.
 */
fun cleanSharedText(text: String): String =
    text.replace(Regex("""(https?://(?:www\.)?instagram\.com/[^\s?#]*)[?#]\S*""", RegexOption.IGNORE_CASE), "$1").trim()

/**
 * The same chat, opened as a floating chat bubble from a message notification. Android needs a
 * separate, resizable activity for that; everything else is shared with [MainActivity].
 */
class BubbleActivity : MainActivity()
