package com.arnav.nook.pairing

import com.arnav.nook.crypto.Identity
import com.arnav.nook.crypto.Invite
import com.arnav.nook.transport.NtfyClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Base64

/**
 * Runs one invite over the relay. The host shows a code and waits; the joiner types the code,
 * posts its sealed public key and waits for the host's. Both end up with the other's public key
 * and then pair exactly as with a QR code.
 */
class InviteSession(private val relay: NtfyClient, private val me: Identity) {

    /** Waits for someone to enter [code]. Returns their public key, or null when the invite expires. */
    suspend fun host(code: String, timeoutMs: Long = HOST_TIMEOUT_MS): ByteArray? {
        val keys = Invite.derive(code)
        return withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val result = CompletableDeferred<ByteArray>()
                val listener = launch {
                    listen(keys.topic) { text ->
                        val peer = decode(text)?.let { Invite.open(keys, Invite.JOINER, it) }
                        if (peer != null && !result.isCompleted && !peer.contentEquals(me.publicKey)) {
                            publishUntilSent(keys.topic, encode(Invite.seal(keys, Invite.HOST, me.publicKey)))
                            result.complete(peer)
                        }
                    }
                }
                val peer = result.await()
                listener.cancel()
                peer
            }
        }
    }

    /** Joins the invite behind [code]. Returns the host's public key, or null if nobody answers. */
    suspend fun join(code: String, timeoutMs: Long = JOIN_TIMEOUT_MS): ByteArray? {
        val keys = Invite.derive(code)
        return withTimeoutOrNull(timeoutMs) {
            publishUntilSent(keys.topic, encode(Invite.seal(keys, Invite.JOINER, me.publicKey)))
            coroutineScope {
                val result = CompletableDeferred<ByteArray>()
                val listener = launch {
                    listen(keys.topic) { text ->
                        val peer = decode(text)?.let { Invite.open(keys, Invite.HOST, it) }
                        if (peer != null && !result.isCompleted) result.complete(peer)
                    }
                }
                val peer = result.await()
                listener.cancel()
                peer
            }
        }
    }

    /** Listens on a topic for as long as the caller wants, reconnecting after network hiccups. */
    private suspend fun listen(topic: String, onMessage: suspend (String) -> Unit) = coroutineScope {
        while (isActive) {
            try {
                relay.stream(topic, since = "all", onOpen = {}, onEvent = { onMessage(it.message) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Network dropped; try again shortly.
            }
            delay(2_000)
        }
    }

    private suspend fun publishUntilSent(topic: String, body: String) {
        while (true) {
            when (val r = relay.publish(topic, body)) {
                is NtfyClient.PublishResult.Ok -> return
                is NtfyClient.PublishResult.RetryLater -> delay(r.seconds.coerceAtMost(15) * 1000)
            }
        }
    }

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray? =
        try { Base64.getDecoder().decode(text.trim()) } catch (e: IllegalArgumentException) { null }

    companion object {
        const val HOST_TIMEOUT_MS = 10 * 60_000L
        const val JOIN_TIMEOUT_MS = 90_000L
    }
}
