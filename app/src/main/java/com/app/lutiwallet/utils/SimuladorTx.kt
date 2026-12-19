package com.app.lutiwallet.utils

import io.github.novacrypto.base58.Base58
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bouncycastle.util.encoders.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * Antes de firmar/enviar una transacción armada por un tercero (Jupiter), la simula en un nodo de Solana
 * y compara el estado de la wallet antes y después. Protege si la API de Jupiter fuera comprometida y
 * devolviera una transacción que vacía la wallet en vez de hacer el swap.
 *
 * Reglas:
 *  - El SOL que sale (SOL nativo + wSOL) no puede superar lo que se quiere vender + un margen para
 *    comisiones de red y alquiler de cuentas nuevas.
 *  - Ninguna cuenta de token puede bajar, salvo la del token que se vende, y como máximo ese monto.
 *  - Ninguna cuenta de token puede cambiar de dueño, cerrarse con saldo, ni quedar con un "delegate" nuevo.
 */
object SimuladorTx {
    private const val RPC_URL = "https://api.mainnet-beta.solana.com"
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private val PROGRAMAS_TOKEN = listOf(
        "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
        "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    )
    /** Comisiones de red + alquiler de algunas cuentas de token nuevas (~0.002 SOL c/u). */
    private const val MARGEN_LAMPORTS = 10_000_000L

    private data class CuentaToken(val direccion: String, val mint: String, val monto: Long, val delegate: String?)

    /** null = la transacción es segura; si no, el motivo del rechazo (para mostrar al usuario). */
    suspend fun verificarSwap(txBase64: String, wallet: String, inputMint: String, inAmount: Long): String? = withContext(Dispatchers.IO) {
        try {
            // Con saldo primero; el nodo acepta 12 cuentas por simulación → tandas de wallet + 11 cuentas
            val cuentas = cuentasDeToken(wallet).sortedByDescending { it.monto }.take(66)
            val lamportsAntes = rpc("getBalance", JSONArray().put(wallet).put(JSONObject().put("commitment", "processed")))
                .getJSONObject("result").getLong("value")

            var lamportsDespues: Long? = null
            val postCuentas = arrayOfNulls<Any>(cuentas.size)
            val tandas = if (cuentas.isEmpty()) listOf(emptyList()) else cuentas.indices.chunked(11)
            for (tanda in tandas) {
                val direcciones = JSONArray().put(wallet).also { a -> tanda.forEach { a.put(cuentas[it].direccion) } }
                val config = JSONObject()
                    .put("encoding", "base64")
                    .put("sigVerify", false)
                    .put("replaceRecentBlockhash", true)
                    .put("commitment", "processed")
                    .put("accounts", JSONObject().put("encoding", "base64").put("addresses", direcciones))
                val sim = rpc("simulateTransaction", JSONArray().put(txBase64).put(config))
                sim.optJSONObject("error")?.let { return@withContext "No se pudo verificar la transacción (${it.optString("message")})" }
                val valor = sim.getJSONObject("result").getJSONObject("value")
                if (!valor.isNull("err")) return@withContext "La transacción fallaría en la red: ${valor.get("err")}"
                val despues = valor.getJSONArray("accounts")
                if (lamportsDespues == null) lamportsDespues = despues.optJSONObject(0)?.getLong("lamports")
                tanda.forEachIndexed { k, idx -> postCuentas[idx] = despues.opt(k + 1) }
            }

            // ── SOL nativo ──
            var solSaliente = lamportsAntes - (lamportsDespues ?: return@withContext "Simulación incompleta")

            val pubWallet = Base58.base58Decode(wallet)
            var tokenSaliente = 0L
            for ((i, c) in cuentas.withIndex()) {
                val post = postCuentas[i]
                if (post == null || post == JSONObject.NULL) {
                    // Cuenta cerrada: solo aceptable si estaba vacía o era wSOL (se "desenvuelve" a SOL)
                    if (c.monto > 0 && c.mint != SOL_MINT) return@withContext "La transacción cierra tu cuenta de un token con saldo"
                    // wSOL cerrado: su saldo sale de la cuenta; si vuelve a tu wallet, el SOL nativo ya lo compensa
                    if (c.mint == SOL_MINT) solSaliente += c.monto
                    continue
                }
                val data = Base64.decode((post as JSONObject).getJSONArray("data").getString(0))
                if (data.size < 108) return@withContext "Cuenta de token con formato inesperado"
                if (!data.copyOfRange(32, 64).contentEquals(pubWallet)) return@withContext "La transacción cambia el dueño de una de tus cuentas"
                val montoDespues = leU64(data, 64)
                val tieneDelegate = leU32(data, 72) == 1L
                if (tieneDelegate && c.delegate == null) return@withContext "La transacción le da permiso a un tercero sobre tus tokens"

                val baja = c.monto - montoDespues
                if (baja > 0) {
                    when (c.mint) {
                        SOL_MINT -> solSaliente += baja
                        inputMint -> tokenSaliente += baja
                        else -> return@withContext "La transacción saca un token que no estás vendiendo"
                    }
                }
            }

            val maxSol = (if (inputMint == SOL_MINT) inAmount else 0L) + MARGEN_LAMPORTS
            if (solSaliente > maxSol) {
                return@withContext "La transacción sacaría ${"%.4f".format(solSaliente / 1e9)} SOL, más de lo pedido"
            }
            if (inputMint != SOL_MINT && tokenSaliente > inAmount) {
                return@withContext "La transacción vende más tokens de los pedidos"
            }
            null
        } catch (e: Exception) {
            "No se pudo verificar la transacción: ${e.message}"
        }
    }

    private fun cuentasDeToken(wallet: String): List<CuentaToken> = PROGRAMAS_TOKEN.flatMap { programa ->
        val params = JSONArray().put(wallet).put(JSONObject().put("programId", programa))
            .put(JSONObject().put("encoding", "jsonParsed").put("commitment", "processed"))
        val arr = rpc("getTokenAccountsByOwner", params).getJSONObject("result").getJSONArray("value")
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val info = o.getJSONObject("account").getJSONObject("data").getJSONObject("parsed").getJSONObject("info")
            CuentaToken(
                direccion = o.getString("pubkey"),
                mint = info.getString("mint"),
                monto = info.getJSONObject("tokenAmount").getString("amount").toLong(),
                delegate = info.optString("delegate").takeIf { it.isNotEmpty() }
            )
        }
    }

    private fun rpc(metodo: String, params: JSONArray): JSONObject {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", metodo).put("params", params).toString()
        val req = Request.Builder().url(RPC_URL).post(body.toRequestBody("application/json".toMediaType())).build()
        val resp = LutiHttpClient.rpcClient.newCall(req).execute().use { it.body?.string() } ?: throw IllegalStateException("RPC sin respuesta")
        return JSONObject(resp)
    }

    private fun leU64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }

    private fun leU32(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 3 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
}
