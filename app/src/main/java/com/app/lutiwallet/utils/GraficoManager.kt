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
    val geckoTf: String, val geckoAgregado: Int, val geckoLimite: Int,
    /** Duración de cada vela (para rellenar huecos sin operaciones). */
    val pasoMs: Long
) {
    H1("1H", "1m", 60, "minute", 1, 60, 60_000L),
    D1("24H", "15m", 96, "minute", 15, 96, 15 * 60_000L),
    S1("7D", "1h", 168, "hour", 1, 168, 3_600_000L),
    M1("1M", "4h", 180, "hour", 4, 180, 4 * 3_600_000L),
    A1("1A", "1d", 365, "day", 1, 365, 86_400_000L);

    val ventanaMs: Long get() = pasoMs * geckoLimite
}

data class PuntoPrecio(val tiempoMs: Long, val precio: Double)

/**
 * Historial de precios en USD para el gráfico de cada token.
 *  - Tokens que cotizan en Binance (SOL, BONK, JUP, WIF…): Binance, rápido y sin límite práctico.
 *  - Resto (LWT, pump.fun, etc.): GeckoTerminal, pool con más liquidez del token. Su plan gratuito corta
 *    tras pocas consultas por minuto (HTTP 429): se reintenta con espera y se guarda en caché más tiempo.
 *  - Los períodos sin operaciones se rellenan con línea plana (si nadie operó, el precio no cambió).
 * Ambas APIs son gratuitas y sin key.
 */
object GraficoManager {
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val GECKO = "https://api.geckoterminal.com/api/v2/networks/solana"
    private val poolPorMint = ConcurrentHashMap<String, String>()
    private val cache = ConcurrentHashMap<String, Pair<Long, List<PuntoPrecio>>>()
    private const val CACHE_MS = 60_000L
    /** GeckoTerminal tiene poco cupo: sus datos se reutilizan por 3 minutos. */
    private const val CACHE_GECKO_MS = 180_000L
    private val BINANCE = mapOf(
        SOL_MINT to "SOLUSDT",
        "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263" to "BONKUSDT",
        "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN" to "JUPUSDT",
        "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm" to "WIFUSDT",
        "jtojtomepa8bdya6NkBeinmnwyclTDRevqkPoj17iKz" to "JTOUSDT",
        "HZ1JovNiVvGrCNiiYWY1ZZcnCxcD4UETQ5FJ3EzKP8S" to "PYTHUSDT",
        "4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R" to "RAYUSDT",
        "orcaEKTdK7LKz57vaAYr9QeNsVEPfiu6QeMU1kektZE" to "ORCAUSDT",
        "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v" to "USDCUSDT",
        "EchesyfXePKdLtoiZSL8ppeVEq2oRFpFnoD5hYKBmT9N" to "FIDAUSDT"
    )

    /** null = no se pudo obtener; lista vacía = el token no operó en ese período. */
    suspend fun historial(mint: String, temp: Temporalidad): List<PuntoPrecio>? = withContext(Dispatchers.IO) {
        val clave = "$mint:${temp.name}"
        val simbolo = BINANCE[mint]
        val vigencia = if (simbolo != null) CACHE_MS else CACHE_GECKO_MS
        cache[clave]?.let { (ts, puntos) -> if (System.currentTimeMillis() - ts < vigencia) return@withContext puntos }

        val puntos = (simbolo?.let { runCatching { binance(it, temp) }.getOrNull() })
            ?: runCatching { gecko(mint, temp) }.getOrNull()
        if (puntos != null) cache[clave] = System.currentTimeMillis() to puntos
        puntos
    }

    /** GET con reintentos si el servidor responde 429 (límite de consultas): espera 2 s y luego 5 s. */
    private fun get(url: String): String? {
        for (espera in listOf(0L, 2_000L, 5_000L)) {
            if (espera > 0) Thread.sleep(espera)
            val (codigo, cuerpo) = LutiHttpClient.apiClient.newCall(
                Request.Builder().url(url).header("Accept", "application/json").build()
            ).execute().use { r -> r.code to (if (r.isSuccessful) r.body?.string() else null) }
            if (cuerpo != null) return cuerpo
            if (codigo != 429) return null
        }
        return null
    }

    private fun binance(simbolo: String, temp: Temporalidad): List<PuntoPrecio>? {
        val body = get("https://api.binance.com/api/v3/klines?symbol=$simbolo&interval=${temp.binanceIntervalo}&limit=${temp.binanceLimite}")
            ?: return null
        return parsearBinance(body).takeIf { it.isNotEmpty() }
    }

    private fun gecko(mint: String, temp: Temporalidad): List<PuntoPrecio>? {
        val pool = poolPorMint[mint] ?: buscarPool(mint)?.also { poolPorMint[mint] = it } ?: return null
        val body = get("$GECKO/pools/$pool/ohlcv/${temp.geckoTf}?aggregate=${temp.geckoAgregado}&limit=${temp.geckoLimite}&currency=usd&token=$mint")
            ?: return null
        return completarHuecos(parsearGeckoVelas(body), temp, System.currentTimeMillis())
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

    /** Vela de GeckoTerminal: tiempo (ms), apertura, cierre. */
    internal data class Vela(val tiempoMs: Long, val apertura: Double, val cierre: Double)

    internal fun parsearGeckoVelas(body: String): List<Vela> {
        val lista = JSONObject(body).optJSONObject("data")?.optJSONObject("attributes")
            ?.optJSONArray("ohlcv_list") ?: return emptyList()
        return (0 until lista.length()).map {
            val v = lista.getJSONArray(it)
            Vela(v.getLong(0) * 1000, v.getDouble(1), v.getDouble(4))
        }.filter { it.cierre > 0 }.sortedBy { it.tiempoMs }
    }

    /**
     * GeckoTerminal omite las velas sin operaciones: un token con poco volumen puede traer 1 o 2 velas
     * y el gráfico quedaba vacío. Se arma la serie completa del período: antes de la primera operación
     * el precio es la apertura de esa vela, y en cada hueco se repite el último cierre.
     */
    internal fun completarHuecos(velas: List<Vela>, temp: Temporalidad, ahoraMs: Long): List<PuntoPrecio> {
        if (velas.isEmpty()) return emptyList()
        val paso = temp.pasoMs
        val inicio = ((ahoraMs - temp.ventanaMs) / paso) * paso
        val previas = velas.filter { it.tiempoMs < inicio }
        val enVentana = velas.filter { it.tiempoMs >= inicio }
        var precio = previas.lastOrNull()?.cierre ?: enVentana.first().apertura.takeIf { it > 0 } ?: enVentana.first().cierre
        val porTiempo = enVentana.associateBy { (it.tiempoMs / paso) * paso }
        val res = ArrayList<PuntoPrecio>()
        var t = inicio
        while (t <= ahoraMs) {
            porTiempo[t]?.let { precio = it.cierre }
            res.add(PuntoPrecio(t, precio))
            t += paso
        }
        return res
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
