package com.arnav.nook.crypto

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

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

/**
 * Seals a whole backup file with a passphrase the person chooses.
 *
 * Key: PBKDF2-HMAC-SHA256 over the passphrase with a random 16-byte salt (600,000 rounds, stored
 * in the header so it can be raised later). The data is cut into 1 MiB chunks, each sealed with
 * AES-256-GCM under its own random nonce. Every chunk's associated data is the header, the chunk
 * number and a "last chunk" flag, so chunks can't be reordered, swapped between backups, dropped
 * or cut off at the end without the file being rejected.
 *
 * Layout: "NOOKBAK1" | rounds (4) | salt (16), then per chunk: last (1) | length (4) | nonce (12) | ciphertext+tag.
 * Streams in both directions, so backups with lots of media never have to fit in memory.
 */
object BackupCrypto {
    private val MAGIC = "NOOKBAK1".toByteArray()
    const val ROUNDS = 600_000
    const val MIN_PASSPHRASE = 10
    private const val CHUNK = 1 shl 20
    private const val TAG = 16

    class WrongPassphraseException : IOException("Wrong passphrase, or not a Nook backup")
    class DamagedException(why: String) : IOException("The backup file is damaged ($why)")

    internal fun deriveKey(passphrase: CharArray, salt: ByteArray, rounds: Int): ByteArray {
        val spec = PBEKeySpec(passphrase, salt, rounds, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun aad(header: ByteArray, index: Long, last: Boolean): ByteArray =
        header + ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array()

    /** Everything written to the returned stream is sealed into [out]. Closing it finishes the file and closes [out]. */
    fun sealing(out: OutputStream, passphrase: CharArray, rounds: Int = ROUNDS): OutputStream {
        val salt = Primitives.randomBytes(16)
        val header = MAGIC + ByteBuffer.allocate(4).putInt(rounds).array() + salt
        val key = deriveKey(passphrase, salt, rounds)
        out.write(header)
        return object : OutputStream() {
            private val buf = ByteArray(CHUNK)
            private var used = 0
            private var index = 0L
            private var closed = false

            private fun emit(last: Boolean) {
                val nonce = Primitives.randomBytes(Primitives.GCM_NONCE)
                val ct = Primitives.aesGcmEncrypt(key, nonce, buf.copyOf(used), aad(header, index, last))
                out.write(if (last) 1 else 0)
                out.write(ByteBuffer.allocate(4).putInt(ct.size).array())
                out.write(nonce)
                out.write(ct)
                index++
                used = 0
            }

            override fun write(b: Int) {
                write(byteArrayOf(b.toByte()), 0, 1)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                check(!closed)
                var o = off
                var left = len
                while (left > 0) {
                    if (used == CHUNK) emit(last = false)
                    val take = minOf(left, CHUNK - used)
                    System.arraycopy(b, o, buf, used, take)
                    used += take
                    o += take
                    left -= take
                }
            }

            override fun flush() = out.flush()

            override fun close() {
                if (closed) return
                closed = true
                emit(last = true)
                key.fill(0)
                out.close()
            }
        }
    }

    /**
     * Opens a sealed backup. Throws [WrongPassphraseException] straight away if the passphrase
     * doesn't fit, and [DamagedException] while reading if anything was changed or cut off.
     */
    fun opening(input: InputStream, passphrase: CharArray): InputStream {
        val din = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        try {
            din.readFully(magic)
        } catch (e: EOFException) {
            throw WrongPassphraseException()
        }
        if (!magic.contentEquals(MAGIC)) throw WrongPassphraseException()
        val rounds = din.readInt()
        if (rounds !in 100_000..10_000_000) throw DamagedException("bad header")
        val salt = ByteArray(16).also { din.readFully(it) }
        val header = magic + ByteBuffer.allocate(4).putInt(rounds).array() + salt
        val key = deriveKey(passphrase, salt, rounds)

        return object : InputStream() {
            private var chunk = ByteArray(0)
            private var pos = 0
            private var index = 0L
            private var done = false

            /** Reads and opens the next chunk. Returns false at the proper end of the file. */
            private fun next(): Boolean {
                if (done) return false
                val flag: Int
                val nonce = ByteArray(Primitives.GCM_NONCE)
                val ct: ByteArray
                try {
                    flag = din.readUnsignedByte()
                    if (flag > 1) throw DamagedException("bad chunk")
                    val len = din.readInt()
                    if (len < TAG || len > CHUNK + TAG) throw DamagedException("bad chunk")
                    din.readFully(nonce)
                    ct = ByteArray(len).also { din.readFully(it) }
                } catch (e: EOFException) {
                    throw DamagedException("cut off")
                }
                val last = flag == 1
                val plain = Primitives.aesGcmDecrypt(key, nonce, ct, aad(header, index, last))
                    ?: throw if (index == 0L) WrongPassphraseException() else DamagedException("chunk $index")
                index++
                chunk = plain
                pos = 0
                if (last) {
                    done = true
                    if (din.read() != -1) throw DamagedException("extra data at the end")
                }
                return true
            }

            /** Opens the first chunk at once so a wrong passphrase shows up before anything else happens. */
            init {
                next()
            }

            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos == chunk.size) {
                    if (!next()) return -1
                }
                val take = minOf(len, chunk.size - pos)
                System.arraycopy(chunk, pos, b, off, take)
                pos += take
                return take
            }

            override fun close() {
                key.fill(0)
                din.close()
            }
        }
    }
}
