package com.app.lutiwallet.utils

import io.github.novacrypto.base58.Base58
import org.bouncycastle.math.ec.rfc7748.X25519
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.bouncycastle.util.encoders.Base64
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seguridad del chat (v3):
 *  - FIRMA: cada mensaje va firmado con la clave Ed25519 de la wallet del emisor. Al recibirlo se verifica
 *    contra la dirección `emisor`, así nadie puede escribir haciéndose pasar por otra dirección.
 *  - CIFRADO (privados): extremo a extremo. Las claves Ed25519 de ambas wallets se convierten a X25519,
 *    se hace un intercambio Diffie-Hellman y de ahí sale la clave AES-256-GCM. Solo los dueños de esas
 *    dos wallets pueden descifrar; ni el servidor ni quien descompile la app.
 *
 * Formato de `textoCifrado`:  "v3.<firma b64>.<payload b64>"
 *  - privados: payload = iv(12) || AES-GCM(texto), AAD = emisor|receptor|timestamp
 *  - salas públicas: payload = texto UTF-8 (sin cifrar, pero firmado)
 * Se guarda todo en el campo existente, así no cambia el esquema de Firebase.
 */
object ChatCrypto {
    private const val PREFIJO = "v3."
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))

    fun esV3(textoCifrado: String) = textoCifrado.startsWith(PREFIJO)

    /** Arma el contenido firmado (y cifrado si no es sala pública). [clavePriv] = 32 bytes Ed25519. */
    fun sellar(texto: String, clavePriv: ByteArray, emisor: String, receptor: String, timestamp: Long): String {
        val esSala = receptor.startsWith("GLOBAL_")
        val payload: ByteArray = if (esSala) {
            texto.toByteArray(Charsets.UTF_8)
        } else {
            val clave = claveCompartida(clavePriv, receptor, emisor, receptor)
            try {
                val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
                val c = Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(128, iv))
                c.updateAAD(aad(emisor, receptor, timestamp))
                iv + c.doFinal(texto.toByteArray(Charsets.UTF_8))
            } finally { clave.fill(0) }
        }
        val payloadB64 = Base64.toBase64String(payload)
        val firma = ByteArray(64)
        val datos = datosFirmados(emisor, receptor, timestamp, payloadB64)
        Ed25519.sign(clavePriv, 0, datos, 0, datos.size, firma, 0)
        return PREFIJO + Base64.toBase64String(firma) + "." + payloadB64
    }

    /** true si la firma corresponde a la dirección del emisor (no necesita claves privadas). */
    fun firmaValida(textoCifrado: String, emisor: String, receptor: String, timestamp: Long): Boolean {
        val partes = partes(textoCifrado) ?: return false
        val pub = runCatching { Base58.base58Decode(emisor) }.getOrNull()?.takeIf { it.size == 32 } ?: return false
        val datos = datosFirmados(emisor, receptor, timestamp, partes.second)
        return runCatching { Ed25519.verify(partes.first, 0, pub, 0, datos, 0, datos.size) }.getOrDefault(false)
    }

    /**
     * Verifica y abre un mensaje. Devuelve el texto, o null si la firma no es válida, es un mensaje
     * en formato viejo (sin firma) o no se puede descifrar.
     */
    fun abrir(textoCifrado: String, emisor: String, receptor: String, timestamp: Long, miClavePriv: ByteArray, miDireccion: String): String? {
        if (!firmaValida(textoCifrado, emisor, receptor, timestamp)) return null
        val payload = runCatching { Base64.decode(partes(textoCifrado)!!.second) }.getOrNull() ?: return null
        if (receptor.startsWith("GLOBAL_")) return String(payload, Charsets.UTF_8)
        if (payload.size < 13 + 16) return null
        val par = if (emisor == miDireccion) receptor else emisor
        val clave = runCatching { claveCompartida(miClavePriv, par, emisor, receptor) }.getOrNull() ?: return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(128, payload, 0, 12))
            c.updateAAD(aad(emisor, receptor, timestamp))
            String(c.doFinal(payload, 12, payload.size - 12), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        } finally { clave.fill(0) }
    }

    // ── internos ──

    private fun partes(t: String): Pair<ByteArray, String>? {
        if (!t.startsWith(PREFIJO)) return null
        val resto = t.removePrefix(PREFIJO)
        val punto = resto.indexOf('.')
        if (punto <= 0) return null
        val firma = runCatching { Base64.decode(resto.substring(0, punto)) }.getOrNull()?.takeIf { it.size == 64 } ?: return null
        return firma to resto.substring(punto + 1)
    }

    private fun datosFirmados(emisor: String, receptor: String, ts: Long, payloadB64: String) =
        "LWCHAT3|$emisor|$receptor|$ts|$payloadB64".toByteArray(Charsets.UTF_8)

    private fun aad(emisor: String, receptor: String, ts: Long) = "$emisor|$receptor|$ts".toByteArray(Charsets.UTF_8)

    /** AES-256 a partir de X25519(mi clave, clave del otro) + HKDF-SHA256 ligada al par de direcciones. */
    private fun claveCompartida(miClavePriv: ByteArray, direccionOtro: String, a: String, b: String): ByteArray {
        val escalar = escalarX25519(miClavePriv)
        val uOtro = edAMontgomery(Base58.base58Decode(direccionOtro))
        val compartido = ByteArray(32)
        try {
            X25519.scalarMult(escalar, 0, uOtro, 0, compartido, 0)
            if (compartido.all { it == 0.toByte() }) throw IllegalArgumentException("Clave pública inválida")
            val info = (if (a <= b) "$a|$b" else "$b|$a").toByteArray(Charsets.UTF_8)
            return hkdf(compartido, "LutiChat-v3".toByteArray(), info)
        } finally {
            escalar.fill(0)
            compartido.fill(0)
        }
    }

    /** Escalar X25519 de una clave Ed25519 (RFC 8032: primeros 32 bytes de SHA-512(seed); X25519 lo clampea). */
    internal fun escalarX25519(clavePrivEd: ByteArray): ByteArray {
        val h = MessageDigest.getInstance("SHA-512").digest(clavePrivEd)
        return h.copyOfRange(0, 32).also { h.fill(0) }
    }

    /** Pública Ed25519 (y de Edwards) → coordenada u de Montgomery: u = (1+y)/(1−y) mod p. */
    internal fun edAMontgomery(pubEd: ByteArray): ByteArray {
        require(pubEd.size == 32) { "Clave pública inválida" }
        val le = pubEd.copyOf().also { it[31] = (it[31].toInt() and 0x7F).toByte() }
        val y = BigInteger(1, le.reversedArray())
        val den = BigInteger.ONE.subtract(y).mod(P)
        require(den.signum() != 0) { "Clave pública inválida" }
        val u = BigInteger.ONE.add(y).multiply(den.modInverse(P)).mod(P)
        val be = u.toByteArray().let { if (it.size > 32) it.copyOfRange(it.size - 32, it.size) else it }
        val out = ByteArray(32)
        val beRelleno = ByteArray(32 - be.size) + be
        for (i in 0 until 32) out[i] = beRelleno[31 - i]
        return out
    }

    private fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(salt), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info)
        mac.update(1)
        return mac.doFinal().also { prk.fill(0) }
    }
}
