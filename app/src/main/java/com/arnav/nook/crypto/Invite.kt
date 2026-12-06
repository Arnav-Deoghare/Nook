package com.arnav.nook.crypto

/**
 * One-code pairing.
 *
 * The inviting phone makes a random 12-character code (60 bits). Both phones turn the code into
 * a key and a one-time relay topic. Each phone posts its public key on that topic, sealed with
 * the key, so only someone who knows the code can take part: a stranger, or the relay itself,
 * can neither read nor fake either side. The code is never sent anywhere.
 *
 * A short code is enough because it only has to hold for the few minutes the invite is open.
 * After that the phones use their own X25519 keys, which the code has no part in.
 */
object Invite {

    /** Crockford base32: no I, L, O or U, so the code can't be misread. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LENGTH = 12

    /** Which side sealed a message, so one side's message can't be bounced back as the other's. */
    const val HOST: Byte = 'H'.code.toByte()
    const val JOINER: Byte = 'J'.code.toByte()

    class Keys(val key: ByteArray, val topic: String)

    fun newCode(): String {
        val sb = StringBuilder(LENGTH)
        repeat(LENGTH) { sb.append(ALPHABET[Primitives.random.nextInt(32)]) }
        return sb.toString()
    }

    /** "K7QF29XMTRB4" → "K7QF-29XM-TRB4" for display. */
    fun pretty(code: String): String = code.chunked(4).joinToString("-")

    /**
     * Cleans up what a person typed: case, spaces, dashes, and look-alike letters (O→0, I/L→1).
     * Returns null unless it is exactly a valid 12-character code.
     */
    fun normalize(input: String): String? {
        val out = StringBuilder()
        for (ch in input.uppercase()) {
            when (ch) {
                ' ', '-', '_', '.' -> continue
                'O' -> out.append('0')
                'I', 'L' -> out.append('1')
                else -> {
                    if (ch !in ALPHABET) return null
                    out.append(ch)
                }
            }
        }
        return if (out.length == LENGTH) out.toString() else null
    }

    fun derive(code: String): Keys {
        val ikm = code.toByteArray()
        val salt = "nook/v1/invite".toByteArray()
        val key = Primitives.hkdf(ikm, salt, "key".toByteArray(), 32)
        val topic = "nook_inv_" + Primitives.hex(Primitives.hkdf(ikm, salt, "topic".toByteArray(), 16))
        return Keys(key, topic)
    }

    /** nonce (12) | AES-256-GCM(public key), with the role as associated data. */
    fun seal(keys: Keys, role: Byte, publicKey: ByteArray): ByteArray {
        val nonce = Primitives.randomBytes(Primitives.GCM_NONCE)
        return nonce + Primitives.aesGcmEncrypt(keys.key, nonce, publicKey, aad(role))
    }

    /** The other side's public key, or null for anything not sealed with this code by [role]. */
    fun open(keys: Keys, role: Byte, sealed: ByteArray): ByteArray? {
        if (sealed.size != Primitives.GCM_NONCE + 32 + 16) return null
        val nonce = sealed.copyOfRange(0, Primitives.GCM_NONCE)
        val ct = sealed.copyOfRange(Primitives.GCM_NONCE, sealed.size)
        val key = Primitives.aesGcmDecrypt(keys.key, nonce, ct, aad(role)) ?: return null
        return if (key.size == 32) key else null
    }

    private fun aad(role: Byte) = "nook/v1/invite/".toByteArray() + byteArrayOf(role)
}

/**
 * Encryption for photo files. Each file gets its own random key, which travels only inside an
 * encrypted chat message and is kept in the encrypted database. The same sealed bytes are what
 * the relay stores and what sits on disk, so a photo is never stored unencrypted.
 */
object MediaCrypto {
    private val AAD = "nook/v1/media".toByteArray()

    fun newKey(): ByteArray = Primitives.randomBytes(32)

    fun seal(key: ByteArray, data: ByteArray): ByteArray {
        val nonce = Primitives.randomBytes(Primitives.GCM_NONCE)
        return nonce + Primitives.aesGcmEncrypt(key, nonce, data, AAD)
    }

    fun open(key: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < Primitives.GCM_NONCE + 16) return null
        val nonce = sealed.copyOfRange(0, Primitives.GCM_NONCE)
        return Primitives.aesGcmDecrypt(key, nonce, sealed.copyOfRange(Primitives.GCM_NONCE, sealed.size), AAD)
    }

    fun digest(sealed: ByteArray): String = Primitives.hex(Primitives.sha256(sealed))
}
