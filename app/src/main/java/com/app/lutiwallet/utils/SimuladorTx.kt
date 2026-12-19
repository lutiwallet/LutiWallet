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
import java.math.BigInteger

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
            val txBytes = Base64.decode(txBase64)
            val idxWallet = indiceCuenta(txBytes, Base58.base58Decode(wallet))
                ?: return@withContext "Tu billetera no firma esta transacción"

            // Cuentas de token actuales (solo para revisar dueño/delegado; los montos salen de la simulación)
            val cuentas = cuentasDeToken(wallet).sortedByDescending { it.monto }.take(66)
            var primera: JSONObject? = null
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
                if (primera == null) primera = valor
                val despues = valor.getJSONArray("accounts")
                tanda.forEachIndexed { k, idx -> postCuentas[idx] = despues.opt(k + 1) }
            }
            val v = primera ?: return@withContext "Simulación incompleta"

            // ── Movimiento de fondos: antes y después de LA MISMA simulación (atómico, sin carreras) ──
            val pre = v.optJSONArray("preBalances"); val post = v.optJSONArray("postBalances")
            if (pre == null || post == null || idxWallet >= pre.length() || idxWallet >= post.length())
                return@withContext "El nodo no devolvió los saldos de la simulación"
            var solSaliente = pre.getLong(idxWallet) - post.getLong(idxWallet)

            val preTok = saldosTokenPorCuenta(v.optJSONArray("preTokenBalances"))
            val postTok = saldosTokenPorCuenta(v.optJSONArray("postTokenBalances"))
            // Ninguna cuenta tuya puede pasar a otro dueño
            for ((idx, p) in preTok) {
                if (p.owner == wallet && postTok[idx]?.owner?.let { it != wallet } == true)
                    return@withContext "La transacción cambia el dueño de una de tus cuentas"
            }
            fun totales(m: Map<Int, SaldoTok>) = m.values.filter { it.owner == wallet }
                .groupBy { it.mint }.mapValues { (_, l) -> l.fold(BigInteger.ZERO) { a, s -> a + s.monto } }
            val antes = totales(preTok); val despues = totales(postTok)
            var tokenSaliente = BigInteger.ZERO
            for (mint in antes.keys + despues.keys) {
                val baja = (antes[mint] ?: BigInteger.ZERO) - (despues[mint] ?: BigInteger.ZERO)
                when {
                    mint == SOL_MINT -> solSaliente += baja.toLong()   // wSOL cuenta como SOL (puede ser negativo al envolver)
                    baja.signum() <= 0 -> {}
                    mint == inputMint -> tokenSaliente += baja
                    else -> return@withContext "La transacción saca un token que no estás vendiendo"
                }
            }

            // ── Permisos: ningún delegado nuevo sobre tus cuentas ──
            for ((i, c) in cuentas.withIndex()) {
                val p = postCuentas[i]
                if (p == null || p == JSONObject.NULL) continue   // cerrada: su saldo ya se contó arriba
                val data = Base64.decode((p as JSONObject).getJSONArray("data").getString(0))
                if (data.size < 108) return@withContext "Cuenta de token con formato inesperado"
                if (!data.copyOfRange(32, 64).contentEquals(Base58.base58Decode(wallet))) return@withContext "La transacción cambia el dueño de una de tus cuentas"
                if (leU32(data, 72) == 1L && c.delegate == null) return@withContext "La transacción le da permiso a un tercero sobre tus tokens"
            }

            val maxSol = (if (inputMint == SOL_MINT) inAmount else 0L) + MARGEN_LAMPORTS
            if (solSaliente > maxSol) {
                return@withContext "La transacción sacaría ${"%.4f".format(solSaliente / 1e9)} SOL, más de lo pedido"
            }
            if (inputMint != SOL_MINT && tokenSaliente > BigInteger.valueOf(inAmount)) {
                return@withContext "La transacción vende más tokens de los pedidos"
            }
            null
        } catch (e: Exception) {
            "No se pudo verificar la transacción: ${e.message}"
        }
    }

    private data class SaldoTok(val mint: String, val owner: String, val monto: BigInteger)

    private fun saldosTokenPorCuenta(arr: JSONArray?): Map<Int, SaldoTok> {
        if (arr == null) throw IllegalStateException("el nodo no devolvió saldos de tokens")
        return (0 until arr.length()).associate { i ->
            val o = arr.getJSONObject(i)
            o.getInt("accountIndex") to SaldoTok(
                o.getString("mint"), o.optString("owner"),
                o.getJSONObject("uiTokenAmount").getString("amount").toBigInteger()
            )
        }
    }

    /** Posición de [pub] entre las cuentas fijas del mensaje (los firmantes siempre están ahí). */
    internal fun indiceCuenta(tx: ByteArray, pub: ByteArray): Int? {
        var p = 0
        fun compactU16(): Int {
            var v = 0; var shift = 0
            while (true) { val b = tx[p++].toInt() and 0xFF; v = v or ((b and 0x7F) shl shift); if (b and 0x80 == 0) break; shift += 7 }
            return v
        }
        val nFirmas = compactU16(); p += nFirmas * 64
        if (tx[p].toInt() and 0x80 != 0) p++   // mensaje versionado (v0)
        p += 3                                   // encabezado
        val nCuentas = compactU16()
        for (i in 0 until nCuentas) {
            if (tx.copyOfRange(p + i * 32, p + i * 32 + 32).contentEquals(pub)) return i
        }
        return null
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


    private fun leU32(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 3 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
}
