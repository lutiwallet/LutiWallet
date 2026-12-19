package com.app.lutiwallet.utils

import android.content.SharedPreferences
import com.app.lutiwallet.LutiCryptoManager
import com.app.lutiwallet.SolanaUtils
import org.bouncycastle.util.encoders.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Respaldo de billeteras en un archivo portable, cifrado con una contraseña elegida por el usuario.
 * No depende del Keystore del teléfono → se puede restaurar en otro dispositivo.
 *
 * Formato (JSON):
 *  { "app":"LutiWallet", "tipo":"respaldo", "version":1,
 *    "kdf":"PBKDF2WithHmacSHA256", "iter":N, "salt":b64, "iv":b64, "datos":b64(AES-256-GCM) }
 * Los datos descifrados: { "billeteras":[ {"secreto":"frase o clave privada", "direccion":"..."} ] }
 */
object RespaldoWallet {
    const val EXTENSION = "luti"
    private const val ITERACIONES = 310_000
    private const val VERSION = 1

    class PasswordIncorrecta : Exception("Contraseña de respaldo incorrecta")
    class ArchivoInvalido(msg: String) : Exception(msg)

    data class Billetera(val secreto: String, val direccion: String)

    fun exportar(secretos: List<String>, password: CharArray): String {
        val lista = JSONArray()
        for (s in secretos) {
            val dir = SolanaUtils.generateAddressFromMnemonic(s)
            if (dir == "Error al derivar") continue
            lista.put(JSONObject().put("secreto", s.trim()).put("direccion", dir))
        }
        val plano = JSONObject().put("billeteras", lista).toString().toByteArray(Charsets.UTF_8)

        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val clave = derivarClave(password, salt, ITERACIONES)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(AAD)
            val cifrado = cipher.doFinal(plano)
            return JSONObject()
                .put("app", "LutiWallet").put("tipo", "respaldo").put("version", VERSION)
                .put("kdf", "PBKDF2WithHmacSHA256").put("iter", ITERACIONES)
                .put("salt", Base64.toBase64String(salt))
                .put("iv", Base64.toBase64String(iv))
                .put("datos", Base64.toBase64String(cifrado))
                .toString(2)
        } finally {
            clave.fill(0)
            plano.fill(0)
        }
    }

    /** Descifra y valida el respaldo. Cada billetera se re-deriva para comprobar que su dirección coincide. */
    fun importar(contenido: String, password: CharArray): List<Billetera> {
        val obj = try { JSONObject(contenido.trim()) } catch (e: Exception) {
            throw ArchivoInvalido("El archivo no es un respaldo de LutiWallet")
        }
        if (obj.optString("app") != "LutiWallet" || obj.optString("tipo") != "respaldo") {
            throw ArchivoInvalido("El archivo no es un respaldo de LutiWallet")
        }
        if (obj.optInt("version") > VERSION) {
            throw ArchivoInvalido("Respaldo creado con una versión más nueva de la app. Actualizá LutiWallet.")
        }
        val iter = obj.optInt("iter", 0)
        if (iter < 100_000 || iter > 5_000_000) throw ArchivoInvalido("Respaldo dañado")

        val salt: ByteArray; val iv: ByteArray; val cifrado: ByteArray
        try {
            salt = Base64.decode(obj.getString("salt"))
            iv = Base64.decode(obj.getString("iv"))
            cifrado = Base64.decode(obj.getString("datos"))
        } catch (e: Exception) {
            throw ArchivoInvalido("Respaldo dañado")
        }

        val clave = derivarClave(password, salt, iter)
        val plano = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(clave, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(AAD)
            cipher.doFinal(cifrado)
        } catch (e: AEADBadTagException) {
            throw PasswordIncorrecta()
        } catch (e: Exception) {
            throw ArchivoInvalido("Respaldo dañado")
        } finally {
            clave.fill(0)
        }

        try {
            val lista = JSONObject(String(plano, Charsets.UTF_8)).getJSONArray("billeteras")
            val resultado = mutableListOf<Billetera>()
            for (i in 0 until lista.length()) {
                val b = lista.getJSONObject(i)
                val secreto = b.getString("secreto")
                val dir = SolanaUtils.generateAddressFromMnemonic(secreto)
                if (dir == "Error al derivar" || dir != b.optString("direccion")) {
                    throw ArchivoInvalido("Respaldo dañado: una billetera no coincide con su dirección")
                }
                resultado.add(Billetera(secreto, dir))
            }
            return resultado
        } finally {
            plano.fill(0)
        }
    }

    data class ResultadoAgregar(val agregadas: Int, val yaExistian: Int)

    /**
     * Agrega billeteras a la lista y al almacenamiento cifrado del teléfono, sin duplicar ni tocar las existentes.
     * Mismo formato que RegistroScreen: lista_frases (Keystore) + frase_segura_<direccion>.
     */
    fun agregarAlTelefono(
        nuevas: List<Billetera>,
        listaFrases: MutableList<String>,
        prefsSeguras: SharedPreferences
    ): ResultadoAgregar {
        val existentes = listaFrases.map { SolanaUtils.generateAddressFromMnemonic(it) }.toMutableSet()
        var agregadas = 0
        var repetidas = 0
        val editor = prefsSeguras.edit()
        for (b in nuevas) {
            if (!existentes.add(b.direccion)) { repetidas++; continue }
            listaFrases.add(b.secreto)
            editor.putString("frase_segura_${b.direccion}", LutiCryptoManager.encrypt(b.secreto))
            agregadas++
        }
        if (agregadas > 0) {
            editor.putStringSet("lista_frases", listaFrases.map { LutiCryptoManager.encrypt(it) }.toSet())
        }
        editor.apply()
        return ResultadoAgregar(agregadas, repetidas)
    }

    fun nombreArchivo(): String {
        val fecha = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        return "lutiwallet-respaldo-$fecha.$EXTENSION"
    }

    private val AAD = "LutiWallet-respaldo-v1".toByteArray(Charsets.UTF_8)

    private fun derivarClave(password: CharArray, salt: ByteArray, iter: Int): ByteArray {
        // BouncyCastle: PBKDF2-HMAC-SHA256 disponible en todas las versiones de Android (la del sistema requiere API 26)
        val pwBytes = org.bouncycastle.crypto.PBEParametersGenerator.PKCS5PasswordToUTF8Bytes(password)
        try {
            val gen = org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator(org.bouncycastle.crypto.digests.SHA256Digest())
            gen.init(pwBytes, salt, iter)
            return (gen.generateDerivedParameters(256) as org.bouncycastle.crypto.params.KeyParameter).key
        } finally {
            pwBytes.fill(0)
        }
    }
}
