package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed interface DecryptStatus {
    data object Empty : DecryptStatus
    data class Success(val value: String) : DecryptStatus
    data class KeyInvalidated(val reason: String) : DecryptStatus
    data class Corrupted(val reason: String) : DecryptStatus
}

interface SecretCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(encodedPayload: String): String
    fun decryptDetailed(encodedPayload: String): DecryptStatus {
        if (encodedPayload.isEmpty()) return DecryptStatus.Empty
        val plain = decrypt(encodedPayload)
        return if (plain.isNotEmpty()) DecryptStatus.Success(plain)
        else DecryptStatus.Corrupted("Schlüssel konnte nicht entschlüsselt werden.")
    }
}

class AndroidKeystoreCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SecretCipher {

    override fun encrypt(plaintext: String): String {
        if (plaintext.isEmpty()) return ""
        val secretKey = getOrCreateKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val buffer = ByteBuffer.allocate(4 + iv.size + encrypted.size)
        buffer.putInt(iv.size)
        buffer.put(iv)
        buffer.put(encrypted)
        return Base64.encodeToString(buffer.array(), Base64.NO_WRAP)
    }

    override fun decrypt(encodedPayload: String): String {
        return when (val status = decryptDetailed(encodedPayload)) {
            is DecryptStatus.Success -> status.value
            else -> ""
        }
    }

    override fun decryptDetailed(encodedPayload: String): DecryptStatus {
        if (encodedPayload.isEmpty()) return DecryptStatus.Empty
        return try {
            val raw = Base64.decode(encodedPayload, Base64.NO_WRAP)
            val buffer = ByteBuffer.wrap(raw)
            if (raw.size < 8) return DecryptStatus.Corrupted("Ungültige Keystore-Nutzlast.")
            val ivSize = buffer.int
            if (ivSize !in 12..16 || ivSize >= raw.size - 4) {
                return DecryptStatus.Corrupted("Beschädigter Initialisierungsvektor.")
            }
            val iv = ByteArray(ivSize)
            buffer.get(iv)
            val ciphertext = ByteArray(buffer.remaining())
            buffer.get(ciphertext)

            val secretKey = getOrCreateKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            val plainBytes = cipher.doFinal(ciphertext)
            DecryptStatus.Success(String(plainBytes, StandardCharsets.UTF_8))
        } catch (_: KeyPermanentlyInvalidatedException) {
            DecryptStatus.KeyInvalidated(
                "Android-Keystore-Schlüssel wurde invalidiert (z. B. nach Änderung der Gerätesperre). Bitte API-Schlüssel neu speichern."
            )
        } catch (err: Exception) {
            DecryptStatus.Corrupted(err.localizedMessage ?: "Keystore-Entschlüsselung fehlgeschlagen.")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) {
            return existing.secretKey
        }
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "nexus_relay_vault_master_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_LENGTH_BITS = 128
    }
}
