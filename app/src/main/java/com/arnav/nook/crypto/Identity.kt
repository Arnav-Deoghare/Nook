package com.arnav.nook.crypto

import com.google.crypto.tink.subtle.X25519
import java.util.Base64

/** This phone's long-term X25519 key pair. The private half never leaves the encrypted database. */
class Identity(val privateKey: ByteArray, val publicKey: ByteArray) {

    /** Text encoded into the QR code that the other phone scans. */
    fun pairingCode(): String = PairingCode.encode(publicKey)

    companion object {
        fun generate(): Identity {
            val priv = X25519.generatePrivateKey()
            return Identity(priv, X25519.publicFromPrivate(priv))
        }
    }
}

/**
 * The QR payload: "nook1:" followed by the 32-byte public key in URL-safe base64, plus a 4-byte
 * checksum so a mistyped pasted code is rejected instead of pairing with a wrong key.
 */
object PairingCode {
    private const val PREFIX = "nook1:"

    fun encode(publicKey: ByteArray): String {
        require(publicKey.size == 32)
        val check = Primitives.sha256(publicKey).copyOf(4)
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(publicKey + check)
    }

    /** Returns the public key, or null if the text is not a valid Nook code. */
    fun decode(text: String): ByteArray? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(PREFIX)) return null
        val raw = try {
            Base64.getUrlDecoder().decode(trimmed.removePrefix(PREFIX))
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (raw.size != 36) return null
        val key = raw.copyOf(32)
        val check = raw.copyOfRange(32, 36)
        if (!Primitives.sha256(key).copyOf(4).contentEquals(check)) return null
        return key
    }
}
