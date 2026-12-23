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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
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
                appContainer.laptopWake.trySend(Unit)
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
        // The laptop relay has a connection of its own, restarted when its address or the pairing changes.
        scope.launch {
            combine(settings.laptop, appContainer.chat.peer) { laptop, peer -> laptop to peer }
                .distinctUntilChanged { a, b ->
                    a.first === b.first && a.second?.pairedAt == b.second?.pairedAt &&
                        a.second?.inboxTopic == b.second?.inboxTopic
                }
                .collectLatest { (laptop, peer) ->
                    if (laptop.isSet && peer != null) laptopLoop(peer.inboxTopic, peer.pairedAt)
                }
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
            container.publicConnection.value = Connection.CONNECTING
            try {
                container.relay.stream(
                    topic = peer.inboxTopic,
                    since = peer.lastRelayId ?: "all",
                    onOpen = {
                        container.publicConnection.value = Connection.CONNECTED
                        container.kickOutbox()
                        container.kickMedia()
                        container.direct.relayReady()
                        backoff = 2_000L
                    },
                    onEvent = { event ->
                        container.onReceived(container.chat.receive(event.id, event.message))
                    },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Relay connection dropped: ${e.message}")
            }
            container.publicConnection.value = Connection.OFFLINE
            withTimeoutOrNull(backoff) { wake.receive() }
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }

    /**
     * Listens to the laptop relay beside the main one. It is often off, so this backs off further;
     * [com.arnav.nook.AppContainer.laptopWake] tries at once when the network or the app comes back.
     */
    private suspend fun laptopLoop(topic: String, pairedAt: Long) {
        val container = appContainer
        val settings = container.settings
        val key = settings.laptopKey(pairedAt)
        var backoff = 5_000L
        try {
            while (true) {
                val server = container.relay.laptop() ?: return
                try {
                    container.relay.stream(
                        topic = topic,
                        since = settings.laptopCursor(key) ?: "all",
                        server = server,
                        onOpen = {
                            backoff = 5_000L
                            container.laptopOpened(key)
                        },
                        onEvent = { event ->
                            val received = container.chat.receive(null, event.message)
                            settings.setLaptopCursor(key, event.id)
                            container.onLaptopReceived(received, event.message, event.time * 1000)
                        },
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Laptop connection dropped: ${e.message}")
                }
                container.laptopClosed()
                withTimeoutOrNull(backoff) { container.laptopWake.receive() }
                backoff = (backoff * 2).coerceAtMost(300_000L)
            }
        } finally {
            container.laptopClosed()
        }
    }

    override fun onDestroy() {
        networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        appContainer.publicConnection.value = Connection.OFFLINE
        appContainer.laptopClosed()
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
