package com.app.lutiwallet.utils

import com.app.lutiwallet.SolanaUtils
import org.bouncycastle.util.encoders.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Sello del historial remoto (Firebase). Cualquier usuario autenticado puede escribir en
 * historial/<dirección>, así que un atacante podría inyectar movimientos falsos ("Recibido 50 SOL").
 * Cada entrada que guarda la app lleva un HMAC con una clave derivada de la clave privada de la wallet;
 * al cargar se descartan las que no lo tienen o no coinciden.
 * El sello viaja dentro del campo `estado` ("Éxito#s=<sello>") para no cambiar el esquema de Firebase.
 */
object SelloHistorial {
    private const val SEP = "#s="
    private val claves = ConcurrentHashMap<String, ByteArray>()

    /** Deriva y guarda en memoria la clave de sello de la wallet activa. */
    fun registrar(direccion: String, secreto: String) {
        if (direccion.isEmpty() || secreto.isEmpty() || claves.containsKey(direccion)) return
        val priv = runCatching { SolanaUtils.clavePrivada(secreto) }.getOrNull() ?: return
        try {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(priv, "HmacSHA256"))
            claves[direccion] = mac.doFinal("LutiWallet-historial-v1".toByteArray())
        } finally { priv.fill(0) }
    }

    /** Estado con el sello agregado (o igual si no hay clave registrada para ese dueño). */
    fun sellarEstado(owner: String, estadoBase: String, campos: List<Any?>): String {
        val clave = claves[owner] ?: return estadoBase
        return estadoBase + SEP + calcular(clave, owner, estadoBase, campos)
    }

    /** Devuelve el estado sin sello si es válido; null si falta o no coincide (entrada descartada). */
    fun verificarEstado(owner: String, estadoGuardado: String, campos: List<Any?>): String? {
        val clave = claves[owner] ?: return null
        val i = estadoGuardado.lastIndexOf(SEP)
        if (i < 0) return null
        val base = estadoGuardado.substring(0, i)
        val sello = estadoGuardado.substring(i + SEP.length)
        val esperado = calcular(clave, owner, base, campos)
        return if (java.security.MessageDigest.isEqual(sello.toByteArray(), esperado.toByteArray())) base else null
    }

    private fun calcular(clave: ByteArray, owner: String, estado: String, campos: List<Any?>): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(clave, "HmacSHA256"))
        val canon = (listOf(owner, estado) + campos).joinToString("\u001F") { it?.toString() ?: "" }
        return Base64.toBase64String(mac.doFinal(canon.toByteArray(Charsets.UTF_8)).copyOf(16))
    }
}
