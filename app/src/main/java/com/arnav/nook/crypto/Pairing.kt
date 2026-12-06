package com.arnav.nook.crypto

import com.google.crypto.tink.subtle.X25519

/**
 * Everything both phones derive from one X25519 key agreement. Both sides compute exactly the same
 * values (with send/receive swapped), so nothing secret ever travels over the network.
 */
class PairingResult(
    /** Initial ratchet state for this phone. */
    val session: SessionState,
    /** Relay topic this phone listens on (the other phone sends here). */
    val inboxTopic: String,
    /** Relay topic this phone sends to. */
    val outboxTopic: String,
    /** 24 digits shown on both phones; if they match, nobody swapped keys in between. */
    val safetyCode: String,
)

object Pairing {

    class SamePhoneException : IllegalArgumentException("That is this phone's own code.")

    fun derive(me: Identity, peerPublicKey: ByteArray): PairingResult {
        require(peerPublicKey.size == 32) { "Bad public key" }
        if (peerPublicKey.contentEquals(me.publicKey)) throw SamePhoneException()

        val shared = X25519.computeSharedSecret(me.privateKey, peerPublicKey)
        val (lo, hi) = if (Primitives.compare(me.publicKey, peerPublicKey) < 0) {
            me.publicKey to peerPublicKey
        } else {
            peerPublicKey to me.publicKey
        }
        val salt = lo + hi
        val root = Primitives.hkdf(shared, salt, "nook/v1/root".toByteArray(), 32)

        fun chainFor(sender: ByteArray) = Primitives.hkdf(root, salt, "nook/v1/chain".toByteArray() + sender, 32)
        fun topicFor(sender: ByteArray) =
            "nook_" + Primitives.hex(Primitives.hkdf(root, salt, "nook/v1/topic".toByteArray() + sender, 20))

        val session = SessionState(
            sendChain = chainFor(me.publicKey),
            sendCounter = 0,
            recvChain = chainFor(peerPublicKey),
            recvCounter = 0,
            skipped = emptyMap(),
        )
        return PairingResult(
            session = session,
            inboxTopic = topicFor(peerPublicKey),
            outboxTopic = topicFor(me.publicKey),
            safetyCode = safetyCode(lo, hi),
        )
    }

    /** Six groups of four digits from SHA-256 of both public keys in sorted order. */
    fun safetyCode(lo: ByteArray, hi: ByteArray): String {
        val digest = Primitives.sha256("nook/v1/safety".toByteArray() + lo + hi)
        return (0 until 6).joinToString(" ") { i ->
            val v = ((digest[i * 3].toInt() and 0xff) shl 16) or
                ((digest[i * 3 + 1].toInt() and 0xff) shl 8) or
                (digest[i * 3 + 2].toInt() and 0xff)
            "%04d".format(v % 10000)
        }
    }
}
