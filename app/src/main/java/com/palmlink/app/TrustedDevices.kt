package com.palmlink.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The host and viewer have independent grants even when their peer address is the same.
 * The caller supplies a separate reconnect credential, never the displayed pairing code. */
internal class TrustedDevices(context: Context, private val keys: Keys = AndroidKeys) {
    internal interface Keys {
        fun create(alias: String): SecretKey
        fun find(alias: String): SecretKey?
        fun delete(alias: String)
    }

    private object AndroidKeys : Keys {
        private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

        override fun create(alias: String): SecretKey {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(spec)
                generateKey()
            }
        }

        override fun find(alias: String) = store().getKey(alias, null) as? SecretKey
        override fun delete(alias: String) = store().deleteEntry(alias)
    }

    private companion object {
        // The service and activity can have distinct instances in the same process.
        val lock = Any()
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
        const val RECORD_BYTES = IV_BYTES + 32 + TAG_BYTES
        const val BASE64_LENGTH = (RECORD_BYTES + 2) / 3 * 4
    }

    private val prefs by lazy {
        context.applicationContext.getSharedPreferences("palmlink_trust_v1", Context.MODE_PRIVATE)
    }
    private fun prefix(host: Boolean) = if (host) "palmlink.v1.host." else "palmlink.v1.viewer."

    fun save(host: Boolean, ip: String, secret: String): Boolean = synchronized(lock) {
        if (!tailnetIp(ip) || !validCode(secret)) return false
        val id = prefix(host) + ip
        val plaintext = secret.toByteArray()
        try {
            // A new key per enrollment also invalidates older copies of this entry.
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, keys.create(id))
            cipher.updateAAD(id.toByteArray())
            val encrypted = cipher.doFinal(plaintext)
            require(cipher.iv.size == IV_BYTES)
            val record = Base64.getEncoder().encodeToString(cipher.iv + encrypted)
            // Only acknowledge persistence once the record is on disk.
            check(prefs.edit().putString(id, record).commit())
            true
        } catch (_: Exception) {
            remove(host, ip)
            false
        } finally {
            plaintext.fill(0)
        }
    }

    fun load(host: Boolean, ip: String): String? = synchronized(lock) {
        if (!tailnetIp(ip)) return null
        val id = prefix(host) + ip
        try {
            val encoded = prefs.getString(id, null) ?: return null
            if (encoded.length != BASE64_LENGTH) return null
            val record = Base64.getDecoder().decode(encoded)
            if (record.size != RECORD_BYTES) return null
            val key = keys.find(id) ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, record, 0, IV_BYTES))
            cipher.updateAAD(id.toByteArray())
            val plaintext = cipher.doFinal(record, IV_BYTES, record.size - IV_BYTES)
            try {
                plaintext.toString(Charsets.UTF_8).takeIf(::validCode)
            } finally {
                plaintext.fill(0)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun addresses(host: Boolean): Set<String> = synchronized(lock) {
        val prefix = prefix(host)
        try {
            prefs.all.keys.asSequence().filter { it.startsWith(prefix) }
                .map { it.removePrefix(prefix) }.filter { load(host, it) != null }.toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun remove(host: Boolean, ip: String): Boolean = synchronized(lock) {
        if (!tailnetIp(ip)) return false
        val id = prefix(host) + ip
        // Always attempt both. Restoring old preferences cannot restore a revoked key.
        val erased = runCatching { keys.delete(id) }.isSuccess
        val removed = runCatching { prefs.edit().remove(id).commit() }.getOrDefault(false)
        erased && removed
    }
}
