package com.app.lutiwallet.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Temporalidades del gráfico: intervalo de vela y cantidad de velas para cada fuente. */
enum class Temporalidad(
    val etiqueta: String,
    val binanceIntervalo: String, val binanceLimite: Int,
    val geckoTf: String, val geckoAgregado: Int, val geckoLimite: Int
) {
    H1("1H", "1m", 60, "minute", 1, 60),
    D1("24H", "15m", 96, "minute", 15, 96),
    S1("7D", "1h", 168, "hour", 1, 168),
    M1("1M", "4h", 180, "hour", 4, 180),
    A1("1A", "1d", 365, "day", 1, 365)
}

data class PuntoPrecio(val tiempoMs: Long, val precio: Double)

/**
 * Historial de precios en USD para el gráfico de cada token.
 *  - SOL: Binance (SOLUSDT), con GeckoTerminal de respaldo.
 *  - Resto (incluye tokens de pump.fun en bonding curve): GeckoTerminal, pool con más liquidez del token.
 * Ambas APIs son gratuitas y sin key.
 */
object GraficoManager {
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val GECKO = "https://api.geckoterminal.com/api/v2/networks/solana"
    private val poolPorMint = ConcurrentHashMap<String, String>()
    private val cache = ConcurrentHashMap<String, Pair<Long, List<PuntoPrecio>>>()
    private const val CACHE_MS = 60_000L

    /** null = no se pudo obtener; lista vacía = el token no operó en ese período. */
    suspend fun historial(mint: String, temp: Temporalidad): List<PuntoPrecio>? = withContext(Dispatchers.IO) {
        val clave = "$mint:${temp.name}"
        cache[clave]?.let { (ts, puntos) -> if (System.currentTimeMillis() - ts < CACHE_MS) return@withContext puntos }

        val puntos = (if (mint == SOL_MINT) runCatching { binance("SOLUSDT", temp) }.getOrNull() else null)
            ?: runCatching { gecko(mint, temp) }.getOrNull()
        if (puntos != null) cache[clave] = System.currentTimeMillis() to puntos
        puntos
    }

    private fun get(url: String): String? =
        LutiHttpClient.apiClient.newCall(
            Request.Builder().url(url).header("Accept", "application/json").build()
        ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }

    private fun binance(simbolo: String, temp: Temporalidad): List<PuntoPrecio>? {
        val body = get("https://api.binance.com/api/v3/klines?symbol=$simbolo&interval=${temp.binanceIntervalo}&limit=${temp.binanceLimite}")
            ?: return null
        return parsearBinance(body).takeIf { it.isNotEmpty() }
    }

    private fun gecko(mint: String, temp: Temporalidad): List<PuntoPrecio>? {
        val pool = poolPorMint[mint] ?: buscarPool(mint)?.also { poolPorMint[mint] = it } ?: return null
        val body = get("$GECKO/pools/$pool/ohlcv/${temp.geckoTf}?aggregate=${temp.geckoAgregado}&limit=${temp.geckoLimite}&currency=usd&token=$mint")
            ?: return null
        return parsearGecko(body)
    }

    /** Pool con más liquidez del token (el token puede ser base o quote: el parámetro token= lo resuelve). */
    private fun buscarPool(mint: String): String? {
        val body = get("$GECKO/tokens/$mint/pools?page=1") ?: return null
        val data = JSONObject(body).optJSONArray("data") ?: return null
        var mejor: String? = null
        var mejorReserva = -1.0
        for (i in 0 until data.length()) {
            val attrs = data.getJSONObject(i).optJSONObject("attributes") ?: continue
            val reserva = attrs.optString("reserve_in_usd").toDoubleOrNull() ?: 0.0
            if (reserva > mejorReserva) {
                mejorReserva = reserva
                mejor = attrs.optString("address").takeIf { it.isNotEmpty() }
            }
        }
        return mejor
    }

    internal fun parsearBinance(body: String): List<PuntoPrecio> {
        val arr = JSONArray(body)
        return (0 until arr.length()).map {
            val k = arr.getJSONArray(it)
            PuntoPrecio(k.getLong(0), k.getString(4).toDouble())   // apertura, cierre
        }.filter { it.precio > 0 }.sortedBy { it.tiempoMs }
    }

    internal fun parsearGecko(body: String): List<PuntoPrecio> {
        val lista = JSONObject(body).optJSONObject("data")?.optJSONObject("attributes")
            ?.optJSONArray("ohlcv_list") ?: return emptyList()
        return (0 until lista.length()).map {
            val v = lista.getJSONArray(it)
            PuntoPrecio(v.getLong(0) * 1000, v.getDouble(4))        // [ts(s), o, h, l, c, vol]
        }.filter { it.precio > 0 }.sortedBy { it.tiempoMs }
    }
}
