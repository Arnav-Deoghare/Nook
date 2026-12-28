package com.arnav.nook.crypto

import java.nio.ByteBuffer

/**
 * Ratchet state for one paired conversation. Immutable: every operation returns a new state, and
 * the caller saves it in the same database transaction as the message, so a crash can never
 * leave a key reused or a message lost.
 */
class SessionState(
    val sendChain: ByteArray,
    val sendCounter: Long,
    val recvChain: ByteArray,
    val recvCounter: Long,
    /** Keys for messages that were skipped (arrived out of order), by counter. */
    val skipped: Map<Long, ByteArray>,
)

class Encrypted(val state: SessionState, val envelope: ByteArray)

class Decrypted(val state: SessionState, val plaintext: ByteArray)

/**
 * Symmetric hash ratchet (the "chain" half of Signal's Double Ratchet).
 *
 * Each direction has a chain key. For every message the chain moves one step:
 *   messageKey = HMAC(chain, 0x01), nextChain = HMAC(chain, 0x02)
 * and the old chain key is forgotten. Someone who steals the phone later cannot decrypt messages
 * that were captured earlier (forward secrecy). Each message key encrypts exactly one message with
 * AES-256-GCM. Plaintext is padded to 256-byte blocks so the relay cannot tell message lengths.
 *
 * Envelope layout: version (1) | counter (8, big endian) | nonce (12) | ciphertext+tag.
 * The first 9 bytes are authenticated as associated data.
 */
object Session {

    const val VERSION: Byte = 1
    private const val HEADER = 9
    private const val PAD_BLOCK = 256

    /** Largest plaintext that still fits in one 4 KB relay message after padding and base64. */
    const val MAX_PLAINTEXT = 2800

    /** Refuse to fast-forward the chain further than this in one go (guards against junk). */
    const val MAX_SKIP = 2000

    /** How many out-of-order keys to keep at most. */
    const val MAX_STORED_SKIPPED = 500

    private val MSG = byteArrayOf(1)
    private val NEXT = byteArrayOf(2)

    private fun messageKey(chain: ByteArray) = Primitives.hmac(chain, MSG)
    private fun nextChain(chain: ByteArray) = Primitives.hmac(chain, NEXT)

    fun encrypt(state: SessionState, plaintext: ByteArray): Encrypted {
        require(plaintext.size <= MAX_PLAINTEXT) { "Message too long" }
        val counter = state.sendCounter
        val key = messageKey(state.sendChain)
        val header = ByteBuffer.allocate(HEADER).put(VERSION).putLong(counter).array()
        val nonce = Primitives.randomBytes(Primitives.GCM_NONCE)
        val ciphertext = Primitives.aesGcmEncrypt(key, nonce, pad(plaintext), header)
        val next = SessionState(
            sendChain = nextChain(state.sendChain),
            sendCounter = counter + 1,
            recvChain = state.recvChain,
            recvCounter = state.recvCounter,
            skipped = state.skipped,
        )
        return Encrypted(next, header + nonce + ciphertext)
    }

    /**
     * Returns null for anything that is not a fresh, authentic message from the peer: tampered
     * data, junk posted by a stranger, or a duplicate of a message already read. The state is
     * only advanced when decryption succeeds.
     */
    fun decrypt(state: SessionState, envelope: ByteArray): Decrypted? {
        if (envelope.size < HEADER + Primitives.GCM_NONCE + 16) return null
        val buf = ByteBuffer.wrap(envelope)
        if (buf.get() != VERSION) return null
        val counter = buf.getLong()
        if (counter < 0) return null
        val header = envelope.copyOfRange(0, HEADER)
        val nonce = envelope.copyOfRange(HEADER, HEADER + Primitives.GCM_NONCE)
        val ciphertext = envelope.copyOfRange(HEADER + Primitives.GCM_NONCE, envelope.size)

        if (counter < state.recvCounter) {
            // Either a late out-of-order message or a duplicate.
            val key = state.skipped[counter] ?: return null
            val padded = Primitives.aesGcmDecrypt(key, nonce, ciphertext, header) ?: return null
            val plain = unpad(padded) ?: return null
            val next = SessionState(
                state.sendChain, state.sendCounter, state.recvChain, state.recvCounter,
                state.skipped - counter,
            )
            return Decrypted(next, plain)
        }

        if (counter - state.recvCounter > MAX_SKIP) return null

        var chain = state.recvChain
        val newSkipped = LinkedHashMap(state.skipped)
        var i = state.recvCounter
        while (i < counter) {
            newSkipped[i] = messageKey(chain)
            chain = nextChain(chain)
            i++
        }
        val key = messageKey(chain)
        val padded = Primitives.aesGcmDecrypt(key, nonce, ciphertext, header) ?: return null
        val plain = unpad(padded) ?: return null

        while (newSkipped.size > MAX_STORED_SKIPPED) {
            newSkipped.remove(newSkipped.keys.minOrNull())
        }
        val next = SessionState(
            sendChain = state.sendChain,
            sendCounter = state.sendCounter,
            recvChain = nextChain(chain),
            recvCounter = counter + 1,
            skipped = newSkipped,
        )
        return Decrypted(next, plain)
    }

    /**
     * True if [envelope] carries a number that was already used up, so [decrypt] refuses it: a copy
     * of a message read before (or junk made to look like one, so don't trust it with anything).
     */
    fun isRepeat(state: SessionState, envelope: ByteArray): Boolean {
        if (envelope.size < HEADER + Primitives.GCM_NONCE + 16) return false
        val buf = ByteBuffer.wrap(envelope)
        if (buf.get() != VERSION) return false
        val counter = buf.getLong()
        return counter >= 0 && counter < state.recvCounter && counter !in state.skipped
    }

    /** How far a restored phone jumps its sending chain. Well inside the other side's [MAX_SKIP]. */
    const val RESTORE_JUMP = 1000L

    /**
     * Moves the sending chain [steps] ahead without sending anything. Used after restoring a
     * backup: the old install may have sent messages after the backup was made, and reusing their
     * numbers would make the other phone drop ours as duplicates.
     */
    fun skipAhead(state: SessionState, steps: Long = RESTORE_JUMP): SessionState {
        var chain = state.sendChain
        repeat(steps.toInt()) { chain = nextChain(chain) }
        return SessionState(chain, state.sendCounter + steps, state.recvChain, state.recvCounter, state.skipped)
    }

    internal fun pad(plain: ByteArray): ByteArray {
        val total = ((plain.size + 2 + PAD_BLOCK - 1) / PAD_BLOCK) * PAD_BLOCK
        val out = ByteArray(total)
        out[0] = (plain.size shr 8).toByte()
        out[1] = plain.size.toByte()
        System.arraycopy(plain, 0, out, 2, plain.size)
        return out
    }

    internal fun unpad(padded: ByteArray): ByteArray? {
        if (padded.size < 2) return null
        val len = ((padded[0].toInt() and 0xff) shl 8) or (padded[1].toInt() and 0xff)
        if (len > padded.size - 2) return null
        return padded.copyOfRange(2, 2 + len)
    }

    // ---- Serialization of the skipped-key map for storage ----

    fun encodeSkipped(map: Map<Long, ByteArray>): ByteArray {
        val buf = ByteBuffer.allocate(4 + map.size * 40)
        buf.putInt(map.size)
        for ((k, v) in map) {
            buf.putLong(k)
            buf.put(v)
        }
        return buf.array()
    }

    fun decodeSkipped(bytes: ByteArray?): Map<Long, ByteArray> {
        if (bytes == null || bytes.size < 4) return emptyMap()
        val buf = ByteBuffer.wrap(bytes)
        val n = buf.getInt()
        val out = LinkedHashMap<Long, ByteArray>()
        repeat(n) {
            val k = buf.getLong()
            val v = ByteArray(32)
            buf.get(v)
            out[k] = v
        }
        return out
    }
}
