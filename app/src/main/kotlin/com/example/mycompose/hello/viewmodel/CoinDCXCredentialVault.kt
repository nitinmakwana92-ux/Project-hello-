package com.example.mycompose.hello.viewmodel

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * New CoinDCX credential storage. Legacy credentials are deliberately NOT decrypted.
 * Customers must re-enter/rotate previously stored keys after installing this patch.
 * No exchange request or order is made here.
 */
internal object CoinDCXCredentialVault {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "HELLO_CoinDCX_Credentials_GCM_V2"
    private const val PREFIX = "gcm2:"
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        if (store.containsAlias(ALIAS)) {
            return store.getKey(ALIAS, null) as SecretKey
        }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    fun isLegacyOrUnreadable(value: String): Boolean =
        value.isNotBlank() && !value.startsWith(PREFIX)

    /** Throws on Keystore failure so the caller never stores an empty ciphertext. */
    fun encrypt(value: String): String {
        require(value.isNotBlank()) { "Empty credential" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv.size == IV_SIZE) { "Unexpected GCM IV" }
        val sealed = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return PREFIX + Base64.encodeToString(iv + sealed, Base64.NO_WRAP)
    }

    /** Unknown / legacy / corrupt values always fail closed. No plaintext fallback. */
    fun decrypt(value: String): String {
        if (!value.startsWith(PREFIX)) return ""
        return try {
            val all = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
            if (all.size <= IV_SIZE + 16) return ""
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, all.copyOfRange(0, IV_SIZE)))
            val plain = String(cipher.doFinal(all.copyOfRange(IV_SIZE, all.size)), Charsets.UTF_8)
            plain.takeIf { it.isNotBlank() } ?: ""
        } catch (_: Exception) {
            ""
        }
    }
}
