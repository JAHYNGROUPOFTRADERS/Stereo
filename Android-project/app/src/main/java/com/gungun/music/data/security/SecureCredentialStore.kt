package com.gungun.music.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Simple key-value storage abstraction so [SecureCredentialStore] is pure-JVM testable. */
interface KeyValueBackend {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    fun allEntries(): Map<String, Any?>
    fun clear()
    /** Synchronous durable write; used where losing the write would lose credentials. */
    fun putStringSync(key: String, value: String) = putString(key, value)
    fun removeSync(key: String) = remove(key)
    fun clearSync() = clear()
}

/** Encryption abstraction backed by Android Keystore in production. */
interface TextCipher {
    fun encrypt(plainText: String): String
    fun decrypt(encoded: String): String
    fun resetKey()
    /** Encrypt bound to [aad] (extension id + setting key) so ciphertexts cannot be swapped. */
    fun encrypt(plainText: String, aad: String): String = encrypt(plainText)
    fun decrypt(encoded: String, aad: String): String = decrypt(encoded)
}

sealed class MigrationResult {
    data object AlreadyMigrated : MigrationResult()
    data class Migrated(val migratedKeys: Int) : MigrationResult()
    data class Failed(val reason: String) : MigrationResult()
}

/**
 * Stores extension settings, session tokens, and login cookies encrypted with AES-256-GCM.
 *
 * Security properties:
 * - Never logs keys or credential values.
 * - One-time migration from legacy plaintext SharedPreferences: only deletes legacy values
 *   after encrypted write AND round-trip decryption verification succeed.
 * - Gracefully handles corrupted entries and Keystore key invalidation without crashing.
 */
class SecureCredentialStore(
    private val secureBackend: KeyValueBackend,
    private val legacyBackend: KeyValueBackend? = null,
    private val cipher: TextCipher,
    private val namespace: String = "default",
    /** Pre-2.8 shared-key cipher, used read-only to migrate existing credentials. */
    private val legacyCipher: TextCipher? = null
) {
    private fun aad(key: String) = "$namespace:$key"
    /**
     * Migrates legacy plaintext values into encrypted storage once.
     * Preserves legacy data intact if encryption or verification fails.
     */
    fun migrateFromLegacyIfNeeded(): MigrationResult {
        if (secureBackend.getString(KEY_MIGRATION_DONE) == "1") {
            return MigrationResult.AlreadyMigrated
        }
        val legacy = legacyBackend ?: run {
            secureBackend.putString(KEY_MIGRATION_DONE, "1")
            return MigrationResult.Migrated(0)
        }
        val legacyEntries = legacy.allEntries()
        if (legacyEntries.isEmpty()) {
            secureBackend.putString(KEY_MIGRATION_DONE, "1")
            return MigrationResult.Migrated(0)
        }

        val stagedKeys = mutableListOf<String>()
        return try {
            for ((key, raw) in legacyEntries) {
                if (key == KEY_MIGRATION_DONE || raw == null) continue
                val serialized = serializeLegacyValue(raw)
                val encrypted = cipher.encrypt(serialized, aad(key))
                secureBackend.putStringSync(key, encrypted)
                // Verify round-trip before scheduling deletion of plaintext.
                val readBack = secureBackend.getString(key)
                    ?: error("Encrypted write verification failed.")
                if (cipher.decrypt(readBack, aad(key)) != serialized) {
                    error("Round-trip decrypt verification failed.")
                }
                stagedKeys += key
            }
            // Only remove legacy plaintext after ALL keys verified cleanly.
            for (key in stagedKeys) {
                legacy.removeSync(key)
            }
            secureBackend.putStringSync(KEY_MIGRATION_DONE, "1")
            MigrationResult.Migrated(stagedKeys.size)
        } catch (t: Throwable) {
            // Roll back partial encrypted entries and keep legacy plaintext recoverable.
            for (key in stagedKeys) {
                secureBackend.removeSync(key)
            }
            MigrationResult.Failed(t.javaClass.simpleName)
        }
    }

    fun putString(key: String, value: String?): Boolean {
        if (value == null) {
            secureBackend.remove(key)
            return true
        }
        return try {
            val encrypted = cipher.encrypt(value, aad(key))
            secureBackend.putStringSync(key, encrypted)
            true
        } catch (_: Throwable) {
            // Handle potential Keystore invalidation once by resetting ONLY this
            // extension's key (per-extension alias) and retrying.
            runCatching {
                cipher.resetKey()
                val encrypted = cipher.encrypt(value, aad(key))
                secureBackend.putStringSync(key, encrypted)
                true
            }.getOrDefault(false)
        }
    }

    fun getString(key: String): String? {
        val encoded = secureBackend.getString(key) ?: return null
        runCatching { return cipher.decrypt(encoded, aad(key)) }
        // Pre-2.8 credentials were encrypted with one shared key and no AAD.
        // Decrypt once with the legacy cipher, then re-encrypt under this
        // extension's own key so the shared key can be retired.
        val legacy = legacyCipher ?: return null
        val plain = runCatching { legacy.decrypt(encoded) }.getOrNull() ?: return null
        runCatching { secureBackend.putStringSync(key, cipher.encrypt(plain, aad(key))) }
        return plain
    }

    fun putStringSet(key: String, value: Set<String>?): Boolean {
        if (value == null) return putString(key, null)
        val arr = JsonArray()
        value.forEach { arr.add(it) }
        return putString(key, "$PREFIX_SET${arr}")
    }

    fun getStringSet(key: String): Set<String>? {
        val raw = getString(key) ?: return null
        if (!raw.startsWith(PREFIX_SET)) return null
        return runCatching {
            val arr = JsonParser.parseString(raw.removePrefix(PREFIX_SET)).asJsonArray
            val out = LinkedHashSet<String>()
            for (element in arr) out += element.asString
            out
        }.getOrNull()
    }

    fun putInt(key: String, value: Int?): Boolean {
        return putString(key, value?.let { "$PREFIX_INT$it" })
    }

    fun getInt(key: String): Int? {
        val raw = getString(key) ?: return null
        return raw.removePrefix(PREFIX_INT).toIntOrNull()
    }

    fun putBoolean(key: String, value: Boolean?): Boolean {
        return putString(key, value?.let { "$PREFIX_BOOL$it" })
    }

    fun getBoolean(key: String): Boolean? {
        val raw = getString(key) ?: return null
        return when (raw.removePrefix(PREFIX_BOOL)) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    fun remove(key: String) {
        secureBackend.remove(key)
    }

    /** Clears all stored credentials and preserves the migration marker. */
    fun clearCredentials() {
        secureBackend.clearSync()
        secureBackend.putStringSync(KEY_MIGRATION_DONE, "1")
        legacyBackend?.clearSync()
    }

    private fun serializeLegacyValue(raw: Any): String = when (raw) {
        is String -> raw
        is Int -> "$PREFIX_INT$raw"
        is Boolean -> "$PREFIX_BOOL$raw"
        is Set<*> -> {
            val arr = JsonArray()
            raw.filterIsInstance<String>().forEach { arr.add(it) }
            "$PREFIX_SET$arr"
        }
        else -> raw.toString()
    }

    companion object {
        const val KEY_MIGRATION_DONE = "__gungun_migrated_v1__"
        private const val PREFIX_SET = "__set__:"
        private const val PREFIX_INT = "__int__:"
        private const val PREFIX_BOOL = "__bool__:"

        /** Per-extension Keystore alias; resetting one source never breaks another. */
        fun keyAliasFor(extensionId: String): String =
            "stereo_ext_key_v2_" + extensionId.lowercase().replace(Regex("[^a-z0-9._-]"), "_")

        /** Creates a production store backed by Android Keystore AES-256-GCM. */
        fun forExtension(context: Context, extensionId: String): SecureCredentialStore {
            val securePrefs = context.getSharedPreferences("echo_secure_$extensionId", Context.MODE_PRIVATE)
            val legacyPrefs = context.getSharedPreferences("echo_ext_$extensionId", Context.MODE_PRIVATE)
            return SecureCredentialStore(
                secureBackend = SharedPreferencesBackend(securePrefs),
                legacyBackend = SharedPreferencesBackend(legacyPrefs),
                cipher = AndroidKeystoreCipher(keyAliasFor(extensionId)),
                namespace = extensionId,
                legacyCipher = AndroidKeystoreCipher(LEGACY_SHARED_ALIAS)
            ).also { it.migrateFromLegacyIfNeeded() }
        }

        /** Deletes every stored credential and the Keystore key for [extensionId]. */
        fun clearForExtension(context: Context, extensionId: String) {
            context.getSharedPreferences("echo_secure_$extensionId", Context.MODE_PRIVATE)
                .edit().clear().commit()
            context.getSharedPreferences("echo_ext_$extensionId", Context.MODE_PRIVATE)
                .edit().clear().commit()
            AndroidKeystoreCipher(keyAliasFor(extensionId)).resetKey()
        }

        private const val LEGACY_SHARED_ALIAS = "gungun_ext_key_v1"
    }
}

class SharedPreferencesBackend(private val prefs: SharedPreferences) : KeyValueBackend {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun allEntries(): Map<String, Any?> = prefs.all

    override fun clear() {
        prefs.edit().clear().apply()
    }

    override fun putStringSync(key: String, value: String) {
        check(prefs.edit().putString(key, value).commit()) { "Secure preference write failed." }
    }

    override fun removeSync(key: String) {
        check(prefs.edit().remove(key).commit()) { "Secure preference delete failed." }
    }

    override fun clearSync() {
        check(prefs.edit().clear().commit()) { "Secure preference clear failed." }
    }
}

/**
 * Hardware-backed (where available) Android Keystore AES-256-GCM cipher.
 * Replaces deprecated androidx.security.crypto EncryptedSharedPreferences.
 */
class AndroidKeystoreCipher(private val alias: String) : TextCipher {
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateKey(): SecretKey {
        val existing = runCatching { keyStore.getKey(alias, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plainText: String): String = encryptInternal(plainText, aad = null)

    override fun encrypt(plainText: String, aad: String): String =
        "v2:" + encryptInternal(plainText, aad)

    private fun encryptInternal(plainText: String, aad: String?): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        if (aad != null) cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$ivB64:$ctB64"
    }

    override fun decrypt(encoded: String): String = decryptInternal(encoded, aad = null)

    override fun decrypt(encoded: String, aad: String): String {
        // v2 payloads are AAD-bound; older payloads decrypt without AAD so
        // existing logins survive the upgrade, then get re-encrypted as v2.
        return if (encoded.startsWith("v2:")) {
            decryptInternal(encoded.removePrefix("v2:"), aad)
        } else {
            decryptInternal(encoded, aad = null)
        }
    }

    private fun decryptInternal(encoded: String, aad: String?): String {
        val parts = encoded.split(":", limit = 2)
        require(parts.size == 2) { "Invalid encrypted payload format." }
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null) cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    override fun resetKey() {
        runCatching {
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
