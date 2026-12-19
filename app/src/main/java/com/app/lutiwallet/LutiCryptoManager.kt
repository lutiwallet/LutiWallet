package com.app.lutiwallet

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object LutiCryptoManager {
    // v3: sin setUserAuthenticationRequired — la clave siempre es accesible.
    // La seguridad viene del AndroidKeyStore (hardware) + contraseña de la app.
    // v2 tenía setUserAuthenticationRequired(true) lo cual causaba UserNotAuthenticatedException
    // cuando el dispositivo llevaba >5 min sin autenticación biométrica, corrompiendo listaFrases.
    private const val KEY_ALIAS        = "lutiwallet_master_key_v3"
    private const val KEY_ALIAS_LEGACY = "lutiwallet_master_key_v2"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val TRANSFORMATION   = "AES/GCM/NoPadding"

    init {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).also { it.load(null) }
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            keyGenerator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            keyGenerator.generateKey()
        }
    }

    private fun getKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).also { it.load(null) }
        return try {
            (keyStore.getEntry(alias, null) as KeyStore.SecretKeyEntry).secretKey
        } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
            // H-4: clave invalidada por cambio biométrico
            keyStore.deleteEntry(alias)
            throw KeyInvalidatedException("La clave fue invalidada por cambio de biometría. Reingresá tu frase semilla.")
        }
    }

    /** Lanzada cuando la clave de AndroidKeyStore fue invalidada por cambio biométrico */
    class KeyInvalidatedException(message: String) : Exception(message)

    fun encrypt(data: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getKey(KEY_ALIAS))
        val combined = cipher.iv + cipher.doFinal(data.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(combined, Base64.DEFAULT)
    }

    private fun decryptWith(encryptedData: String, alias: String): String {
        val combined = Base64.decode(encryptedData, Base64.DEFAULT)
        val iv   = combined.copyOfRange(0, 12)
        val data = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getKey(alias), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data), Charsets.UTF_8)
    }

    fun decrypt(encryptedData: String): String {
        // Intentar con clave actual (v3) primero
        return try {
            decryptWith(encryptedData, KEY_ALIAS)
        } catch (e: Exception) {
            // Fallback a clave legacy (v2) para datos cifrados antes de la migración.
            // Si v2 también falla (p.ej. auth expirada), la excepción se propaga al caller.
            decryptWith(encryptedData, KEY_ALIAS_LEGACY)
        }
    }

    /**
     * Intenta migrar un dato cifrado con la clave legacy v2 a la nueva clave v3.
     * - Si ya está en v3: devuelve null (sin cambios).
     * - Si está en v2 y la auth del dispositivo es válida: re-cifra con v3, devuelve el nuevo string.
     * - Si está en v2 y la auth expiró: devuelve null (no se pudo migrar ahora).
     */
    fun tryMigrateFromLegacy(encryptedData: String): String? {
        // Si v3 lo descifra, ya está migrado
        if (runCatching { decryptWith(encryptedData, KEY_ALIAS) }.isSuccess) return null
        // Intentar v2 y re-cifrar con v3
        return runCatching {
            val plaintext = decryptWith(encryptedData, KEY_ALIAS_LEGACY)
            encrypt(plaintext)
        }.getOrNull()
    }
}
