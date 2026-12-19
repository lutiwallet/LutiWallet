package com.app.lutiwallet.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/**
 * Tipos de cambio en vivo (cuántas unidades de cada moneda vale 1 USD).
 *  - ARS: dólar cripto (USDT) de CriptoYa — el relevante para quien compra/vende cripto en Argentina.
 *  - Resto: Coinbase (tasas de mercado que se actualizan minuto a minuto los días hábiles);
 *    si falla, open.er-api.com (una vez por día).
 * Se guardan en el teléfono: sin conexión se usa la última cotización conocida.
 * Los valores son estado de Compose: las pantallas se actualizan solas al llegar cotizaciones nuevas.
 */
object TipoCambio {
    /** Solo se usan si nunca se pudo descargar nada (primer arranque sin internet). */
    private val RESPALDO = mapOf(
        "USD" to 1.0, "USDT" to 1.0, "ARS" to 1745.0, "BRL" to 5.67, "PYG" to 6237.0,
        "EUR" to 0.935, "CNY" to 6.71, "INR" to 92.5, "AED" to 3.6725, "GBP" to 0.783, "MXN" to 20.06
    )
    /** Con la app abierta se refresca cada minuto (ver [mantenerActualizado]). */
    private const val TTL_MS = 60 * 1000L
    private const val PREFS = "LutiWalletPrefs"
    private const val KEY = "tipo_cambio_cache"

    val tasas = mutableStateMapOf<String, Double>().apply { putAll(RESPALDO) }
    /** Momento de la última cotización real (0 = usando valores de respaldo). */
    var actualizadoMs by mutableStateOf(0L)
        private set
    /** true si ARS es el dólar cripto en vivo; false si es el oficial de er-api o el respaldo. */
    var arsEsCripto by mutableStateOf(false)
        private set

    private var prefs: SharedPreferences? = null
    private val mutex = Mutex()

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        runCatching {
            val json = JSONObject(prefs?.getString(KEY, null) ?: return)
            val t = json.getJSONObject("tasas")
            t.keys().forEach { k -> t.optDouble(k).takeIf { it > 0 }?.let { tasas[k] = it } }
            actualizadoMs = json.optLong("ts")
            arsEsCripto = json.optBoolean("arsCripto")
        }
    }

    /** USD → moneda. */
    fun factor(moneda: String): Double = tasas[moneda] ?: RESPALDO[moneda] ?: 1.0

    /** Descarga cotizaciones si las guardadas tienen más de 15 minutos (o si [forzar]). */
    suspend fun actualizar(forzar: Boolean = false) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!forzar && actualizadoMs > 0 && System.currentTimeMillis() - actualizadoMs < TTL_MS) return@withLock
            val client = LutiHttpClient.apiClient
            val nuevas = mutableMapOf<String, Double>()

            // 1) Coinbase: cotizaciones intradiarias para todas las monedas
            runCatching {
                val body = client.newCall(Request.Builder().url("https://api.coinbase.com/v2/exchange-rates?currency=USD").build())
                    .execute().use { it.body?.string() } ?: return@runCatching
                val rates = JSONObject(body).getJSONObject("data").getJSONObject("rates")
                for (m in RESPALDO.keys) {
                    val r = rates.optString(if (m == "USDT") "USD" else m).toDoubleOrNull() ?: continue
                    if (r > 0) nuevas[m] = r
                }
            }

            // 2) Respaldo diario si Coinbase no respondió
            if (nuevas.size < RESPALDO.size - 1) runCatching {
                val body = client.newCall(Request.Builder().url("https://open.er-api.com/v6/latest/USD").build())
                    .execute().use { it.body?.string() } ?: return@runCatching
                val json = JSONObject(body)
                if (json.optString("result") == "success") {
                    val rates = json.getJSONObject("rates")
                    for (m in RESPALDO.keys) {
                        if (nuevas.containsKey(m)) continue
                        val r = rates.optDouble(if (m == "USDT") "USD" else m, -1.0)
                        if (r > 0) nuevas[m] = r
                    }
                }
            }

            val ars = runCatching { dolarCripto() }.getOrNull()
            if (ars != null) nuevas["ARS"] = ars

            if (nuevas.isEmpty()) return@withLock
            tasas.putAll(nuevas)
            actualizadoMs = System.currentTimeMillis()
            arsEsCripto = ars != null
            prefs?.edit()?.putString(KEY, JSONObject()
                .put("tasas", JSONObject(tasas.toMap()))
                .put("ts", actualizadoMs)
                .put("arsCripto", arsEsCripto)
                .toString())?.apply()
        }
    }

    /** Mientras la pantalla que lo llama esté visible, refresca las cotizaciones cada minuto. */
    suspend fun mantenerActualizado() {
        while (true) {
            runCatching { actualizar() }
            kotlinx.coroutines.delay(TTL_MS)
        }
    }

    /** Dólar cripto (USDT) promedio compra/venta de CriptoYa. Tolera el formato viejo (número) y el nuevo (objeto). */
    private fun dolarCripto(): Double? {
        val body = LutiHttpClient.apiClient.newCall(Request.Builder().url("https://criptoya.com/api/dolar").build())
            .execute().use { it.body?.string() } ?: return null
        return parsearDolarCripto(body)
    }

    internal fun parsearDolarCripto(body: String): Double? {
        val json = JSONObject(body)
        json.optDouble("cripto", Double.NaN).takeIf { !it.isNaN() && it > 0 }?.let { return it }
        val cripto = json.optJSONObject("cripto") ?: return null
        for (clave in listOf("usdt", "usdc", "ccb")) {
            val o = cripto.optJSONObject(clave) ?: continue
            val ask = o.optDouble("ask", Double.NaN)
            val bid = o.optDouble("bid", Double.NaN)
            val v = when {
                ask > 0 && bid > 0 -> (ask + bid) / 2
                ask > 0 -> ask
                bid > 0 -> bid
                else -> o.optDouble("price", Double.NaN)
            }
            if (v > 0 && !v.isNaN()) return v
        }
        return null
    }

    /** "hace 3 min" / "sin conexión" para mostrar junto a la cotización. */
    fun textoActualizado(): String {
        if (actualizadoMs == 0L) return "valores aproximados (sin conexión)"
        val min = (System.currentTimeMillis() - actualizadoMs) / 60_000
        return when {
            min < 1 -> "actualizado recién"
            min < 60 -> "actualizado hace $min min"
            min < 60 * 24 -> "actualizado hace ${min / 60} h"
            else -> "actualizado hace ${min / (60 * 24)} días"
        }
    }
}
