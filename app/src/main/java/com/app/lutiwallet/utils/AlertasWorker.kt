package com.app.lutiwallet.utils

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.app.lutiwallet.MainActivity
import com.app.lutiwallet.SolanaManager
import com.app.lutiwallet.modelo.TOKENS_POPULARES
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Avisos que funcionan con la app cerrada (Android lo ejecuta cada ~15 minutos, el mínimo que permite):
 *  1. Cambio de precio de tus tokens favoritos (cuando se mueve más que el umbral elegido).
 *  2. SOL recibido en cualquiera de tus cuentas.
 *  3. Cualquier otro token recibido (LWT, USDC, memecoins de pump.fun…), con o sin la app abierta.
 * Solo usa datos públicos (direcciones y precios): nunca toca frases ni claves.
 */
class AlertasWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        runCatching { if (prefs.getBoolean(KEY_ACTIVAS, true)) revisarPrecios(prefs) }
        runCatching { revisarSaldos(prefs) }
        runCatching { revisarTokens(prefs) }
        return Result.success()
    }

    private suspend fun revisarPrecios(prefs: android.content.SharedPreferences) {
        val favoritos = obtenerFavoritos(applicationContext)
        if (favoritos.isEmpty()) return
        val umbral = prefs.getInt(KEY_UMBRAL, 5).coerceIn(1, 50)
        val simbolos = (TOKENS_POPULARES + obtenerTokensFavoritos(applicationContext))
            .associate { it.mintAddress to it.symbol }
        val precios = JupiterManager.obtenerPrecios(favoritos.toList())
        val editor = prefs.edit()
        for ((mint, precio) in precios) {
            if (precio <= 0) continue
            val ref = prefs.getFloat("alerta_ref_$mint", 0f).toDouble()
            if (ref <= 0) { editor.putFloat("alerta_ref_$mint", precio.toFloat()); continue }   // primera vez: solo guardar
            val cambio = (precio - ref) / ref * 100
            if (abs(cambio) >= umbral) {
                val sym = simbolos[mint] ?: (mint.take(4) + "…")
                val sube = cambio > 0
                notificar(
                    applicationContext, CANAL_PRECIOS, "Alertas de precio", mint.hashCode(),
                    "${if (sube) "📈" else "📉"} $sym ${if (sube) "subió" else "bajó"} ${"%.1f".format(abs(cambio))}%",
                    "Ahora vale u\$ ${formatearPrecioUsd(precio)} (antes u\$ ${formatearPrecioUsd(ref)})"
                )
                editor.putFloat("alerta_ref_$mint", precio.toFloat())   // nueva referencia: avisa el próximo movimiento
            }
        }
        editor.apply()
    }

    private suspend fun revisarSaldos(prefs: android.content.SharedPreferences) {
        val direcciones = prefs.getStringSet(KEY_DIRECCIONES, emptySet()).orEmpty()
        val editor = prefs.edit()
        for ((i, dir) in direcciones.withIndex()) {
            val saldo = runCatching { SolanaManager.getBalance(dir) }.getOrNull() ?: continue
            if (saldo <= 0.0) continue   // getBalance devuelve 0 ante errores de red: no confundirlo con un saldo real
            val clave = "bg_saldo_$dir"
            val antes = if (prefs.contains(clave)) prefs.getFloat(clave, 0f).toDouble() else null
            editor.putFloat(clave, saldo.toFloat())
            // Con la app en pantalla ya avisa la propia billetera
            if (antes != null && saldo > antes + 0.000001 && !appVisible) {
                notificar(
                    applicationContext, CANAL_FONDOS, "Fondos recibidos", 9000 + i,
                    "💰 Recibiste ${"%.4f".format(saldo - antes)} SOL",
                    "Cuenta ${dir.take(4)}…${dir.takeLast(4)} · saldo ${"%.4f".format(saldo)} SOL"
                )
            }
        }
        editor.apply()
    }

    /** Compara los saldos de tokens con la última foto y avisa de los que subieron. */
    private suspend fun revisarTokens(prefs: android.content.SharedPreferences) {
        val direcciones = prefs.getStringSet(KEY_DIRECCIONES, emptySet()).orEmpty()
        val conocidos = (TOKENS_POPULARES + obtenerTokensFavoritos(applicationContext)).associate { it.mintAddress to it.symbol }
        val editor = prefs.edit()
        for ((i, dir) in direcciones.withIndex()) {
            // Si la consulta falla se saltea: nunca comparar contra una lista vacía por error de red
            val ahora = runCatching { saldosDeTokens(dir) }.getOrNull() ?: continue
            val clave = "bg_tokens_$dir"
            val guardado = prefs.getString(clave, null)
            editor.putString(clave, JSONObject().apply {
                ahora.forEach { (mint, s) -> put(mint, JSONArray().put(s.first.toString()).put(s.second)) }
            }.toString())
            if (guardado == null) continue   // primera foto: solo guardar
            val antes = runCatching { JSONObject(guardado) }.getOrNull() ?: continue
            for ((mint, s) in ahora) {
                val (crudo, decimales) = s
                val previo = antes.optJSONArray(mint)?.optString(0)?.toBigIntegerOrNull() ?: BigInteger.ZERO
                if (crudo <= previo) continue
                val recibido = BigDecimal(crudo - previo).movePointLeft(decimales)
                val sym = conocidos[mint] ?: simboloDe(prefs, mint)
                notificar(
                    applicationContext, CANAL_FONDOS, "Fondos recibidos", (dir + mint).hashCode() + i,
                    "💰 Recibiste ${formatearCantidadTexto(recibido)} $sym",
                    "Cuenta ${dir.take(4)}…${dir.takeLast(4)} · abrí la app para ver el detalle"
                )
            }
        }
        editor.apply()
    }

    /** Símbolo de un token desconocido (DexScreener), guardado para no volver a consultarlo. */
    private suspend fun simboloDe(prefs: android.content.SharedPreferences, mint: String): String {
        prefs.getString("sym_$mint", null)?.let { return it }
        val sym = runCatching { com.app.lutiwallet.TokenManager.getTokenMetadata(mint).second }.getOrNull()
            ?.takeIf { it.isNotBlank() && it != "???" } ?: return mint.take(4) + "…"
        prefs.edit().putString("sym_$mint", sym).apply()
        return sym
    }

    companion object {
        /** mint → (cantidad cruda, decimales). Lanza excepción si el nodo falla (para no confundirlo con "sin tokens"). */
        fun saldosDeTokens(dir: String): Map<String, Pair<BigInteger, Int>> {
            val res = mutableMapOf<String, Pair<BigInteger, Int>>()
            for (programa in listOf("TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA", "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb")) {
                val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "getTokenAccountsByOwner")
                    .put("params", JSONArray().put(dir).put(JSONObject().put("programId", programa))
                        .put(JSONObject().put("encoding", "jsonParsed"))).toString()
                val req = Request.Builder().url("https://api.mainnet-beta.solana.com")
                    .post(body.toRequestBody("application/json".toMediaType())).build()
                val txt = LutiHttpClient.rpcClient.newCall(req).execute().use { it.body?.string() } ?: error("sin respuesta")
                val arr = JSONObject(txt).getJSONObject("result").getJSONArray("value")
                for (k in 0 until arr.length()) {
                    val info = arr.getJSONObject(k).getJSONObject("account").getJSONObject("data")
                        .getJSONObject("parsed").getJSONObject("info")
                    val ta = info.getJSONObject("tokenAmount")
                    val mint = info.getString("mint")
                    val prev = res[mint]?.first ?: BigInteger.ZERO
                    res[mint] = (prev + ta.getString("amount").toBigInteger()) to ta.getInt("decimals")
                }
            }
            return res
        }

        internal fun formatearCantidadTexto(v: BigDecimal): String =
            if (v >= BigDecimal(1000)) "%,.2f".format(v.toDouble())
            else v.setScale(6, RoundingMode.DOWN).stripTrailingZeros().toPlainString()

        const val PREFS = "LutiWalletPrefs"
        const val KEY_ACTIVAS = "alertas_precio_activas"
        const val KEY_UMBRAL = "alertas_precio_umbral"
        private const val KEY_DIRECCIONES = "direcciones_publicas"
        private const val CANAL_PRECIOS = "luti_alertas_precio"
        private const val CANAL_FONDOS = "lutiwallet_notifications"
        private const val TRABAJO = "luti_alertas"

        /** Lo actualiza MainActivity: evita avisos duplicados mientras la app está abierta. */
        @Volatile var appVisible = false

        /** Programa la revisión periódica (idempotente) y guarda las direcciones públicas a vigilar. */
        fun programar(context: Context, direcciones: Collection<String>) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putStringSet(KEY_DIRECCIONES, direcciones.filter { it.length in 32..44 }.toSet()).apply()
            val req = PeriodicWorkRequestBuilder<AlertasWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(TRABAJO, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        /** Crea los canales de notificación al abrir la app (así también los usan los push del chat). */
        fun crearCanales(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CANAL_PRECIOS, "Alertas de precio", NotificationManager.IMPORTANCE_DEFAULT))
            nm.createNotificationChannel(NotificationChannel(CANAL_FONDOS, "Transacciones", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel("luti_chat_channel", "LutiChat", NotificationManager.IMPORTANCE_HIGH))
        }

        private fun notificar(context: Context, canal: String, nombreCanal: String, id: Int, titulo: String, texto: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            crearCanales(context)
            val abrir = PendingIntent.getActivity(
                context, id, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(context, canal)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(titulo)
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
                .setContentIntent(abrir)
                .build()
            context.getSystemService(NotificationManager::class.java).notify(id, n)
        }

        private fun formatearPrecioUsd(p: Double): String = when {
            p >= 1 -> "%.2f".format(p)
            p >= 0.01 -> "%.4f".format(p)
            else -> "%.8f".format(p).trimEnd('0')
        }
    }
}
