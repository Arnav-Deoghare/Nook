package com.arnav.nook.transport

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.arnav.nook.Connection
import com.arnav.nook.appContainer
import com.arnav.nook.data.db.hasMedia
import com.arnav.nook.data.db.preview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps one long-lived HTTPS connection to the relay and feeds every event to the repository.
 * This replaces Google push: Android requires a visible (but silent, minimised) notification for it.
 * Reconnects with backoff, immediately when the network comes back, and resumes from the last
 * handled event so nothing is missed or handled twice.
 */
class RelayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notification = Notifications.relay(this, "Connecting…")
        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(
                this, Notifications.RELAY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(Notifications.RELAY_ID, notification)
        }
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                wake.trySend(Unit)
                appContainer.kickOutbox()
                appContainer.kickMedia()
            }
        }
        cm.registerDefaultNetworkCallback(cb)
        networkCallback = cb

        // Reconnect at once if the relay address or token is changed in settings.
        val settings = appContainer.settings
        scope.launch {
            combine(settings.relayUrl, settings.relayToken) { a, b -> a + b }
                .distinctUntilChanged()
                .drop(1)
                .collect { restartLoop() }
        }
        // Keep the persistent notification honest about the connection.
        scope.launch {
            appContainer.connection.collect { state ->
                Notifications.updateRelay(
                    this@RelayService,
                    when (state) {
                        Connection.CONNECTED -> "Private connection active"
                        Connection.CONNECTING -> "Connecting…"
                        Connection.OFFLINE -> "Waiting for network"
                    }
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch { receiveLoop() }
        return START_STICKY
    }

    private fun restartLoop() {
        loop?.cancel()
        loop = scope.launch { receiveLoop() }
    }

    private suspend fun receiveLoop() {
        val container = appContainer
        var backoff = 2_000L
        while (true) {
            val peer = container.chat.currentPeer()
            if (peer == null) {
                stopSelf()
                return
            }
            container.connection.value = Connection.CONNECTING
            try {
                container.relay.stream(
                    topic = peer.inboxTopic,
                    since = peer.lastRelayId ?: "all",
                    onOpen = {
                        container.connection.value = Connection.CONNECTED
                        container.kickOutbox()
                        container.kickMedia()
                        backoff = 2_000L
                    },
                    onEvent = { event ->
                        val r = container.chat.receive(event.id, event.message)
                        when {
                            r.typing -> container.peerTypingUntil.value = System.currentTimeMillis() + 12_000L
                            r.stopTyping -> container.peerTypingUntil.value = 0L
                        }
                        r.profile?.let { container.onPeerProfile(it) }
                        r.theme?.let { container.onPeerTheme(it) }
                        r.message?.let { m ->
                            if (m.hasMedia) container.kickMedia()
                            onNewMessage(m.preview())
                        }
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Relay connection dropped: ${e.message}")
            }
            container.connection.value = Connection.OFFLINE
            withTimeoutOrNull(backoff) { wake.receive() }
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }

    private suspend fun onNewMessage(@Suppress("UNUSED_PARAMETER") body: String) {
        val c = appContainer
        if (c.chatVisible.value) {
            if (c.chat.markRead(c.settings.readReceipts.value)) c.kickOutbox()
            return
        }
        val peer = c.chat.currentPeer() ?: return
        val unread = try { c.chat.unreadMessages() } catch (e: Exception) { emptyList() }
        Notifications.message(
            this,
            peerName = peer.name,
            lines = if (c.settings.notificationPreview.value) unread.map { it.preview() to it.localAt } else null,
            unread = unread.size.coerceAtLeast(1),
        )
    }

    override fun onDestroy() {
        networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        appContainer.connection.value = Connection.OFFLINE
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "NookRelay"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, RelayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RelayService::class.java))
        }
    }
}
