package com.arnav.nook.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Gives the 32-byte passphrase for the SQLCipher database.
 *
 * The passphrase is random, and stored only in wrapped form (encrypted with an AES key that lives
 * inside the Android Keystore, in secure hardware where available). Copying the app's files off the
 * phone gets you an encrypted database and an encrypted passphrase, but not the key to either.
 */
object KeyVault {
    private const val ALIAS = "nook_db_wrap"
    private const val FILE = "db.key"

    fun databasePassphrase(context: Context): ByteArray {
        val file = File(context.noBackupFilesDir, FILE)
        val wrapKey = wrappingKey()
        if (file.exists()) {
            val bytes = file.readBytes()
            val iv = bytes.copyOfRange(0, 12)
            val ct = bytes.copyOfRange(12, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(128, iv))
            return cipher.doFinal(ct)
        }
        val passphrase = Primitives.randomBytes(32)
        store(context, passphrase)
        return passphrase
    }

    /**
     * Restoring a backup: the restored database comes with its own passphrase. It is wrapped with
     * this phone's Keystore key, like a fresh one would be, and the old one is overwritten.
     */
    fun replacePassphrase(context: Context, passphrase: ByteArray) = store(context, passphrase)

    private fun store(context: Context, passphrase: ByteArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val out = cipher.iv + cipher.doFinal(passphrase)
        val tmp = File(context.noBackupFilesDir, "$FILE.tmp")
        tmp.writeBytes(out)
        tmp.renameTo(File(context.noBackupFilesDir, FILE))
    }

    /** Used by "delete everything": the database becomes unreadable even if a copy survived. */
    fun destroy(context: Context) {
        File(context.noBackupFilesDir, FILE).delete()
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }
}
