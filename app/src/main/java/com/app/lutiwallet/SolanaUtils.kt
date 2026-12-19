package com.app.lutiwallet

import org.bitcoinj.crypto.MnemonicCode
import org.bouncycastle.math.ec.rfc8032.Ed25519
import io.github.novacrypto.base58.Base58

object SolanaUtils {

    /**
     * Clave privada Ed25519 (32 bytes) a partir del secreto guardado de la cuenta, que puede ser:
     *  - Frase semilla de 12 palabras (derivación propia de LutiWallet: primeros 32 bytes del seed BIP-39)
     *  - Clave privada en base58 de 64 bytes (formato que exportan Phantom / Solflare / Backpack)
     *  - Clave privada en base58 de 32 bytes
     *  - Array JSON de 64 números (keypair de Solana CLI: "[12,34,...]")
     * El llamador es responsable de zerizar el array devuelto.
     */
    fun clavePrivada(secreto: String): ByteArray {
        val s = secreto.trim()
        val bytesClave = bytesDeClavePrivada(s)
        if (bytesClave != null) return bytesClave
        val words = s.split("\\s+".toRegex())
        val seed = MnemonicCode.toSeed(words, "")
        try {
            return seed.copyOfRange(0, 32)
        } finally {
            seed.fill(0)
        }
    }

    /** true si el texto es una clave privada válida (no una frase). */
    fun esClavePrivada(secreto: String): Boolean = bytesDeClavePrivada(secreto.trim())?.also { it.fill(0) } != null

    private fun bytesDeClavePrivada(s: String): ByteArray? {
        if (s.contains(' ') && !s.startsWith("[")) return null
        val raw: ByteArray = try {
            if (s.startsWith("[") && s.endsWith("]")) {
                val nums = s.removePrefix("[").removeSuffix("]").split(",").map { it.trim().toInt() }
                if (nums.any { it !in 0..255 }) return null
                ByteArray(nums.size) { nums[it].toByte() }
            } else {
                Base58.base58Decode(s)
            }
        } catch (e: Exception) {
            return null
        }
        return when (raw.size) {
            32 -> raw
            64 -> {
                // Formato keypair: [32 bytes privada | 32 bytes pública] → verificar que coincidan
                val priv = raw.copyOfRange(0, 32)
                val pubDerivada = ByteArray(32)
                Ed25519.generatePublicKey(priv, 0, pubDerivada, 0)
                val coincide = pubDerivada.contentEquals(raw.copyOfRange(32, 64))
                raw.fill(0)
                if (coincide) priv else { priv.fill(0); null }
            }
            else -> { raw.fill(0); null }
        }
    }

    /**
     * Clave privada en el formato que importan Phantom / Solflare / Backpack:
     * base58 de 64 bytes [privada | pública]. Funciona para cuentas de frase y de clave privada.
     */
    fun clavePrivadaExportable(secreto: String): String {
        val priv = clavePrivada(secreto)
        val keypair = ByteArray(64)
        try {
            System.arraycopy(priv, 0, keypair, 0, 32)
            Ed25519.generatePublicKey(priv, 0, keypair, 32)
            return Base58.base58Encode(keypair)
        } finally {
            priv.fill(0)
            keypair.fill(0)
        }
    }

    /** Dirección pública de la cuenta. Acepta frase o clave privada (ver [clavePrivada]). */
    fun generateAddressFromMnemonic(mnemonic: String): String {
        var privateKey: ByteArray? = null
        return try {
            privateKey = clavePrivada(mnemonic)
            val publicKey = ByteArray(32)
            Ed25519.generatePublicKey(privateKey, 0, publicKey, 0)
            Base58.base58Encode(publicKey)
        } catch (e: Exception) {
            "Error al derivar"
        } finally {
            privateKey?.fill(0)
        }
    }

    fun isValidAddress(address: String): Boolean {
        return try {
            val decoded = Base58.base58Decode(address)
            decoded.size == 32
        } catch (e: Exception) {
            false
        }
    }
}
