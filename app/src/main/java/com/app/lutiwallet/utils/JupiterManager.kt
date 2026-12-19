package com.app.lutiwallet.utils

import android.util.Base64
import android.util.Log
import com.app.lutiwallet.modelo.Token
import io.github.novacrypto.base58.Base58
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.bitcoinj.crypto.MnemonicCode
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Integración con Jupiter (precios, metadata, búsqueda y swaps).
 *
 * Cambios 2026-12:
 *  - Swaps via Jupiter **Ultra** (/ultra/v1/order + /ultra/v1/execute). El endpoint viejo
 *    /swap/v1/quote responde TOKEN_NOT_TRADABLE para tokens en bonding curve de pump.fun
 *    (incluido $LWT); Ultra sí los enruta (router "Pump.fun").
 *  - Precios/metadata via /tokens/v2/search y /price/v3 (price/v2 y token.jup.ag ya no existen).
 *  - Tokens sin precio indexado (bonding curve) → precio derivado de una cotización Ultra.
 */
object JupiterManager {
    private const val TAG = "JupiterManager"

    // Para APIs externas (Jupiter, DexScreener, CoinGecko) — sin pinning
    private val client = LutiHttpClient.apiClient

    // Para llamadas al nodo RPC de Solana — con certificate pinning (ALTA-7)
    private val rpcClient = LutiHttpClient.rpcClient

    private const val RPC_URL = "https://api.mainnet-beta.solana.com"
    private const val SOL_MINT = "So11111111111111111111111111111111111111112"
    private const val USDC_MINT = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"

    // api.jup.ag como principal, lite-api como respaldo (ambos funcionan sin API key)
    private val JUP_HOSTS = listOf("https://api.jup.ag", "https://lite-api.jup.ag")

    // S-3: solo pares contra tokens de referencia confiables en DexScreener.
    private val QUOTE_TOKENS_CONFIABLES = setOf(
        SOL_MINT, USDC_MINT,
        "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",  // USDT
        "USDH1SM1ojwWUga67PGrgFWUHibbjqMvuMaDkRJTgkX"   // USDH
    )

    /** Último error legible de un swap, para mostrar en la UI. */
    @Volatile var ultimoErrorSwap: String? = null
        private set

    // ─────────────────────────── HTTP helpers ───────────────────────────

    private fun jupGet(pathYQuery: String): String? {
        for (host in JUP_HOSTS) {
            try {
                val res = client.newCall(Request.Builder().url(host + pathYQuery).get().build()).execute()
                val body = res.body?.string()
                // 4xx con cuerpo JSON (ej: "Insufficient funds") es una respuesta válida → no reintentar
                if (res.code < 500 && !body.isNullOrEmpty() && res.code != 429 && res.code != 404) return body
                Log.w(TAG, "$host$pathYQuery → HTTP ${res.code}")
            } catch (e: Exception) {
                Log.w(TAG, "$host: ${e.message}")
            }
        }
        return null
    }

    private fun jupPost(path: String, json: String): String? {
        for (host in JUP_HOSTS) {
            try {
                val res = client.newCall(
                    Request.Builder().url(host + path)
                        .post(json.toRequestBody("application/json".toMediaType())).build()
                ).execute()
                val body = res.body?.string()
                if (res.code < 500 && !body.isNullOrEmpty() && res.code != 429) return body
                Log.w(TAG, "$host$path → HTTP ${res.code}")
            } catch (e: Exception) {
                Log.w(TAG, "$host: ${e.message}")
            }
        }
        return null
    }

    // ─────────────────────────── Tokens v2 (metadata + precio) ───────────────────────────

    private data class InfoJup(
        val mint: String,
        val symbol: String,
        val name: String,
        val icon: String,
        val decimals: Int,
        val usdPrice: Double,
        val cambio24h: Double?,
        val liquidez: Double,
        val verificado: Boolean
    )

    private val infoCache = mutableMapOf<String, Pair<Long, InfoJup>>()
    private const val INFO_TTL_MS = 60_000L

    private fun parseInfo(t: JSONObject): InfoJup? {
        val mint = t.optString("id", "")
        if (mint.isEmpty()) return null
        return InfoJup(
            mint = mint,
            symbol = t.optString("symbol", ""),
            name = t.optString("name", ""),
            icon = t.optString("icon", ""),
            decimals = t.optInt("decimals", -1),
            usdPrice = t.optDouble("usdPrice", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            cambio24h = t.optJSONObject("stats24h")?.optDouble("priceChange", Double.NaN)?.takeIf { !it.isNaN() },
            liquidez = t.optDouble("liquidity", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            verificado = t.optBoolean("isVerified", false)
        )
    }

    /** Info de Jupiter para una lista de mints (consultas de hasta 100 mints, con caché de 1 min). */
    private fun infoTokens(mints: List<String>): Map<String, InfoJup> {
        val ahora = System.currentTimeMillis()
        val resultado = mutableMapOf<String, InfoJup>()
        val faltan = mutableListOf<String>()
        synchronized(infoCache) {
            for (m in mints.distinct()) {
                val c = infoCache[m]
                if (c != null && ahora - c.first < INFO_TTL_MS) resultado[m] = c.second else faltan += m
            }
        }
        for (chunk in faltan.chunked(100)) {
            try {
                val body = jupGet("/tokens/v2/search?query=${chunk.joinToString(",")}") ?: continue
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val info = parseInfo(arr.getJSONObject(i)) ?: continue
                    if (info.mint !in chunk) continue
                    resultado[info.mint] = info
                    synchronized(infoCache) { infoCache[info.mint] = ahora to info }
                }
            } catch (e: Exception) {
                Log.w(TAG, "tokens v2: ${e.message}")
            }
        }
        return resultado
    }

    // ─────────────────────────── Precios ───────────────────────────

    suspend fun obtenerPrecios(mintAddresses: List<String>): Map<String, Double> = withContext(Dispatchers.IO) {
        if (mintAddresses.isEmpty()) return@withContext emptyMap()
        val precios = mutableMapOf<String, Double>()

        val stablecoins = mapOf(
            USDC_MINT to 1.0,
            "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB" to 1.0,
            "USDH1SM1ojwWUga67PGrgFWUHibbjqMvuMaDkRJTgkX" to 1.0,
            "7kbnvuGBxxj8AG9qp8Scn56muWGaRaFqxg1FsRp3PaFT" to 1.0
        )
        for ((mint, precio) in stablecoins) if (mint in mintAddresses) precios[mint] = precio

        // 1. Jupiter price v3
        for (chunk in mintAddresses.filter { it !in precios }.chunked(50)) {
            try {
                val body = jupGet("/price/v3?ids=${chunk.joinToString(",")}") ?: continue
                val data = JSONObject(body)
                for (mint in chunk) {
                    val p = data.optJSONObject(mint)?.optDouble("usdPrice", 0.0) ?: 0.0
                    if (p > 0 && !p.isNaN()) precios[mint] = p
                }
            } catch (e: Exception) {
                Log.w(TAG, "price v3: ${e.message}")
            }
        }

        // 2. Jupiter tokens v2 (incluye tokens nuevos de pump.fun ya indexados)
        val faltanJup = mintAddresses.filter { it !in precios }
        if (faltanJup.isNotEmpty()) {
            infoTokens(faltanJup).forEach { (mint, info) -> if (info.usdPrice > 0) precios[mint] = info.usdPrice }
        }

        // 3. DexScreener (pools migrados a PumpSwap/Raydium con liquidez > $1000)
        for (mint in mintAddresses.filter { it !in precios }) {
            try {
                val body = client.newCall(
                    Request.Builder().url("https://api.dexscreener.com/latest/dex/tokens/$mint").get().build()
                ).execute().body?.string() ?: continue
                val pairs = JSONObject(body).optJSONArray("pairs") ?: continue
                var mejorPrecio = 0.0
                var mejorLiquidez = 0.0
                for (i in 0 until pairs.length()) {
                    val pair = pairs.getJSONObject(i)
                    if (pair.optString("chainId") != "solana") continue
                    val liquidez = pair.optJSONObject("liquidity")?.optDouble("usd", 0.0) ?: 0.0
                    if (liquidez < 1_000.0) continue
                    val baseAddr = pair.optJSONObject("baseToken")?.optString("address", "") ?: ""
                    if (!baseAddr.equals(mint, ignoreCase = true)) continue
                    val quoteAddr = pair.optJSONObject("quoteToken")?.optString("address", "") ?: ""
                    if (quoteAddr !in QUOTE_TOKENS_CONFIABLES) continue
                    val priceUsd = pair.optString("priceUsd", "").toDoubleOrNull() ?: 0.0
                    if (priceUsd > 0 && liquidez > mejorLiquidez) {
                        mejorLiquidez = liquidez
                        mejorPrecio = priceUsd
                    }
                }
                if (mejorPrecio > 0) precios[mint] = mejorPrecio
            } catch (e: Exception) {
                Log.w(TAG, "DexScreener $mint: ${e.message}")
            }
        }

        // 4. Tokens en bonding curve (pump.fun) sin precio indexado: precio ejecutable via cotización
        val solUsd = precios[SOL_MINT]
        for (mint in mintAddresses.filter { it !in precios }) {
            val p = precioViaCotizacion(mint, solUsd)
            if (p > 0) {
                precios[mint] = p
                Log.d(TAG, "✓ Cotización Ultra $mint = ${"%.10f".format(p)}")
            }
        }

        precios
    }

    /**
     * Precio en USD de un token vendiendo una cantidad chica a SOL con Ultra.
     * Arranca con 1 unidad del token y sube ×1000 si el resultado es demasiado chico
     * para tener precisión (tokens de pump.fun suelen valer fracciones de centavo).
     */
    private fun precioViaCotizacion(mint: String, solUsdConocido: Double?): Double {
        try {
            val solUsd = solUsdConocido?.takeIf { it > 0 } ?: run {
                val body = jupGet("/price/v3?ids=$SOL_MINT") ?: return 0.0
                JSONObject(body).optJSONObject(SOL_MINT)?.optDouble("usdPrice", 0.0) ?: 0.0
            }
            if (solUsd <= 0) return 0.0
            val decimales = fetchDecimales(mint)
            var unidades = 1.0
            repeat(3) {
                val raw = java.math.BigDecimal(unidades).movePointRight(decimales).toLong()
                val body = jupGet("/ultra/v1/order?inputMint=$mint&outputMint=$SOL_MINT&amount=$raw") ?: return 0.0
                val json = JSONObject(body)
                val out = json.optString("outAmount", "0").toLongOrNull() ?: 0L
                if (out <= 0) return 0.0
                if (out >= 100_000L) { // ≥ 0.0001 SOL → suficiente precisión
                    return (out / 1e9) * solUsd / unidades
                }
                unidades *= 1000.0
            }
        } catch (e: Exception) {
            Log.w(TAG, "precioViaCotizacion $mint: ${e.message}")
        }
        return 0.0
    }

    suspend fun obtenerCambios24h(mints: List<String>): Map<String, Double> = withContext(Dispatchers.IO) {
        val cambios = mutableMapOf<String, Double>()
        if (mints.isEmpty()) return@withContext cambios

        // 1. Jupiter price v3 (priceChange24h)
        for (chunk in mints.chunked(50)) {
            try {
                val body = jupGet("/price/v3?ids=${chunk.joinToString(",")}") ?: continue
                val data = JSONObject(body)
                for (mint in chunk) {
                    val pct = data.optJSONObject(mint)?.optDouble("priceChange24h", Double.NaN) ?: Double.NaN
                    if (!pct.isNaN()) cambios[mint] = pct
                }
            } catch (e: Exception) {
                Log.w(TAG, "cambios v3: ${e.message}")
            }
        }

        // 2. Jupiter tokens v2
        val faltan = mints.filter { it !in cambios }
        if (faltan.isNotEmpty()) {
            infoTokens(faltan).forEach { (mint, info) -> info.cambio24h?.let { cambios[mint] = it } }
        }

        // 3. DexScreener
        for (chunk in mints.filter { it !in cambios }.chunked(30)) {
            try {
                val body = client.newCall(
                    Request.Builder().url("https://api.dexscreener.com/latest/dex/tokens/${chunk.joinToString(",")}").get().build()
                ).execute().body?.string()
                if (body.isNullOrEmpty()) continue
                val pairs = JSONObject(body).optJSONArray("pairs") ?: continue
                val mejorLiquidez = mutableMapOf<String, Double>()
                for (i in 0 until pairs.length()) {
                    val pair = pairs.getJSONObject(i)
                    if (pair.optString("chainId") != "solana") continue
                    val baseAddr = pair.optJSONObject("baseToken")?.optString("address", "") ?: ""
                    val mintMatch = chunk.firstOrNull { it.equals(baseAddr, ignoreCase = true) } ?: continue
                    val liquidez = pair.optJSONObject("liquidity")?.optDouble("usd", 0.0) ?: 0.0
                    if (liquidez < 1_000.0) continue
                    val quoteAddr = pair.optJSONObject("quoteToken")?.optString("address", "") ?: ""
                    if (quoteAddr !in QUOTE_TOKENS_CONFIABLES) continue
                    val h24 = pair.optJSONObject("priceChange")?.optDouble("h24", Double.NaN) ?: Double.NaN
                    if (!h24.isNaN() && liquidez > (mejorLiquidez[mintMatch] ?: 0.0)) {
                        mejorLiquidez[mintMatch] = liquidez
                        cambios[mintMatch] = h24
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "DexScreener cambios: ${e.message}")
            }
        }
        cambios
    }

    // ─────────────────────────── Decimales / metadata / búsqueda ───────────────────────────

    private val decimalesCache = mutableMapOf<String, Int>()

    private fun fetchDecimales(mint: String): Int {
        synchronized(decimalesCache) { decimalesCache[mint]?.let { return it } }

        val dec = try {
            val rpcJson = """{"jsonrpc":"2.0","id":1,"method":"getAccountInfo","params":["$mint",{"encoding":"jsonParsed"}]}"""
            val body = rpcClient.newCall(
                Request.Builder().url(RPC_URL)
                    .post(rpcJson.toRequestBody("application/json".toMediaType())).build()
            ).execute().body?.string()
            val parsed = body?.let { JSONObject(it) }
                ?.optJSONObject("result")?.optJSONObject("value")?.optJSONObject("data")
                ?.optJSONObject("parsed")?.optJSONObject("info")?.optInt("decimals", -1) ?: -1
            if (parsed >= 0) parsed else null
        } catch (e: Exception) {
            Log.w(TAG, "RPC decimales $mint: ${e.message}")
            null
        }
            ?: infoTokens(listOf(mint))[mint]?.decimals?.takeIf { it >= 0 }
            ?: 6

        synchronized(decimalesCache) { decimalesCache[mint] = dec }
        return dec
    }

    private fun InfoJup.aToken(): Token = Token(
        symbol = symbol.ifEmpty { mint.take(4) },
        name = name.ifEmpty { symbol },
        mintAddress = mint,
        balance = 0.0,
        decimals = if (decimals >= 0) decimals else fetchDecimales(mint),
        precioUsd = usdPrice,
        logoUrl = icon,
        cambio24h = cambio24h ?: 0.0
    )

    suspend fun buscarTokensPorNombre(query: String): List<Token> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val esMint = q.length in 32..44 && q.none { it == ' ' }

        // 1. Jupiter tokens v2 — cubre tokens de pump.fun en bonding curve (DexScreener no)
        try {
            val body = jupGet("/tokens/v2/search?query=${URLEncoder.encode(q, "UTF-8")}")
            if (body != null) {
                val arr = JSONArray(body)
                val lista = (0 until arr.length()).mapNotNull { parseInfo(arr.getJSONObject(it)) }
                    .filter { !esMint || it.mint == q }
                    // verificados primero, luego por liquidez
                    .sortedWith(compareByDescending<InfoJup> { it.verificado }.thenByDescending { it.liquidez })
                    .take(20)
                if (lista.isNotEmpty()) return@withContext lista.map { it.aToken() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "búsqueda Jupiter: ${e.message}")
        }

        // 2. Mint pegado que nadie indexó todavía: leer directo de la cadena
        if (esMint) {
            val token = SolanaTokenManager.buscarTokenPorMint(q) ?: return@withContext emptyList()
            val precio = precioViaCotizacion(q, null)
            return@withContext listOf(token.copy(symbol = q.take(4).uppercase(), name = "Token ${q.take(4)}…", precioUsd = precio))
        }

        // 3. Fallback DexScreener por nombre
        try {
            val body = client.newCall(
                Request.Builder().url("https://api.dexscreener.com/latest/dex/search?q=${URLEncoder.encode(q, "UTF-8")}").get().build()
            ).execute().body?.string() ?: return@withContext emptyList()
            val pairs = JSONObject(body).optJSONArray("pairs") ?: return@withContext emptyList()
            val resultados = mutableListOf<Token>()
            val vistos = mutableSetOf<String>()
            for (i in 0 until pairs.length()) {
                val pair = pairs.getJSONObject(i)
                if (pair.optString("chainId") != "solana") continue
                val base = pair.optJSONObject("baseToken") ?: continue
                val mint = base.optString("address", "")
                if (mint.isEmpty() || !vistos.add(mint)) continue
                val symbol = base.optString("symbol", "")
                val name = base.optString("name", symbol)
                if (!symbol.contains(q, true) && !name.contains(q, true)) continue
                resultados += Token(
                    symbol = symbol, name = name, mintAddress = mint, balance = 0.0,
                    decimals = fetchDecimales(mint),
                    precioUsd = pair.optString("priceUsd", "0").toDoubleOrNull() ?: 0.0,
                    logoUrl = pair.optJSONObject("info")?.optString("imageUrl", "") ?: ""
                )
                if (resultados.size >= 20) break
            }
            resultados
        } catch (e: Exception) {
            Log.e(TAG, "Error buscando tokens: ${e.message}")
            emptyList()
        }
    }

    suspend fun obtenerMetadataTokens(mintAddresses: List<String>): Map<String, Pair<String, String>> = withContext(Dispatchers.IO) {
        val resultado = mutableMapOf<String, Pair<String, String>>()
        for (mint in mintAddresses) TOKEN_METADATA_FALLBACK[mint]?.let { resultado[mint] = it }

        val faltan = mintAddresses.filter { it !in resultado }
        if (faltan.isNotEmpty()) {
            infoTokens(faltan).forEach { (mint, info) ->
                if (info.symbol.isNotEmpty()) resultado[mint] = Pair(info.symbol, info.icon)
            }
        }

        // Fallback DexScreener para lo que Jupiter no conoce
        for (mint in mintAddresses.filter { it !in resultado }) {
            try {
                val body = client.newCall(
                    Request.Builder().url("https://api.dexscreener.com/latest/dex/tokens/$mint").get().build()
                ).execute().body?.string() ?: continue
                val pairs = JSONObject(body).optJSONArray("pairs") ?: continue
                var mejorLiquidez = -1.0
                var symbol = ""
                var imageUrl = ""
                for (i in 0 until pairs.length()) {
                    val pair = pairs.getJSONObject(i)
                    if (pair.optString("chainId") != "solana") continue
                    val liquidez = pair.optJSONObject("liquidity")?.optDouble("usd", 0.0) ?: 0.0
                    if (liquidez <= mejorLiquidez) continue
                    val base = pair.optJSONObject("baseToken") ?: continue
                    val quote = pair.optJSONObject("quoteToken")
                    val info = when {
                        base.optString("address").equals(mint, true) -> base
                        quote?.optString("address").equals(mint, true) -> quote
                        else -> null
                    } ?: continue
                    mejorLiquidez = liquidez
                    symbol = info.optString("symbol", "")
                    imageUrl = pair.optJSONObject("info")?.optString("imageUrl", "") ?: ""
                }
                if (symbol.isNotEmpty()) resultado[mint] = Pair(symbol, imageUrl)
            } catch (e: Exception) {
                Log.w(TAG, "metadata DexScreener $mint: ${e.message}")
            }
        }
        resultado
    }

    suspend fun obtenerImagenToken(mintAddress: String): String = withContext(Dispatchers.IO) {
        infoTokens(listOf(mintAddress))[mintAddress]?.icon ?: ""
    }

    // ─────────────────────────── Swap (Jupiter Ultra) ───────────────────────────

    /**
     * Cotización Ultra. Sin [taker] devuelve solo precio (para mostrar en pantalla);
     * [ejecutarSwap] pide una orden fresca con taker justo antes de firmar.
     * El JSON devuelto tiene inputMint, outputMint, inAmount, outAmount, priceImpactPct, feeBps, etc.
     */
    suspend fun obtenerCotizacion(
        mintOrigen: String,
        mintDestino: String,
        monto: Long,
        taker: String? = null
    ): JSONObject? = withContext(Dispatchers.IO) {
        ultimoErrorSwap = null
        try {
            val url = "/ultra/v1/order?inputMint=$mintOrigen&outputMint=$mintDestino&amount=$monto" +
                    (taker?.let { "&taker=$it" } ?: "")
            val body = jupGet(url) ?: run { ultimoErrorSwap = "Jupiter no responde"; return@withContext null }
            val json = JSONObject(body)
            val out = json.optString("outAmount", "0").toLongOrNull() ?: 0L
            val err = json.optString("errorMessage", json.optString("error", ""))
            if (out <= 0) {
                ultimoErrorSwap = traducirError(err.ifEmpty { "No se encontró ruta para este swap" })
                Log.e(TAG, "Cotización sin ruta: $body")
                return@withContext null
            }
            json
        } catch (e: Exception) {
            Log.e(TAG, "Error obteniendo cotización: ${e.message}")
            ultimoErrorSwap = "Error de conexión al cotizar"
            null
        }
    }

    private fun traducirError(msg: String): String = when {
        msg.contains("Insufficient funds", true) -> "Saldo insuficiente (incluí SOL para la red)"
        msg.contains("not tradable", true) -> "Este token no se puede intercambiar todavía"
        msg.contains("route", true) -> "No se encontró ruta para este swap"
        else -> msg
    }

    suspend fun ejecutarSwap(
        frase: String,
        direccionWallet: String,
        cotizacion: JSONObject
    ): String? = withContext(Dispatchers.IO) {
        ultimoErrorSwap = null
        var seed: ByteArray? = null
        var privKeyBytes: ByteArray? = null
        try {
            // Orden fresca con taker (las órdenes Ultra expiran rápido)
            val inMint = cotizacion.getString("inputMint")
            val outMint = cotizacion.getString("outputMint")
            val inAmount = cotizacion.getString("inAmount")
            val orden = obtenerCotizacion(inMint, outMint, inAmount.toLong(), direccionWallet)
                ?: return@withContext null
            val txBase64 = orden.optString("transaction", "")
            val requestId = orden.optString("requestId", "")
            if (txBase64.isEmpty() || requestId.isEmpty()) {
                ultimoErrorSwap = traducirError(orden.optString("errorMessage", "Jupiter no devolvió la transacción"))
                return@withContext null
            }

            // SEGURIDAD: el precio no puede haber empeorado más de 10% desde lo que vio el usuario
            val outEsperado = cotizacion.optString("outAmount", "0").toLongOrNull() ?: 0L
            val outReal = orden.optString("outAmount", "0").toLongOrNull() ?: 0L
            if (outEsperado > 0 && outReal < outEsperado * 0.90) {
                ultimoErrorSwap = "El precio cambió más de 10%. Volvé a cotizar."
                return@withContext null
            }

            val txBytes = Base64.decode(txBase64, Base64.DEFAULT)

            // Acepta frase semilla o clave privada importada
            privKeyBytes = com.app.lutiwallet.SolanaUtils.clavePrivada(frase)
            val pubKeyBytes = ByteArray(32)
            org.bouncycastle.math.ec.rfc8032.Ed25519.generatePublicKey(privKeyBytes, 0, pubKeyBytes, 0)

            // SEGURIDAD: la frase activa corresponde a la wallet que pidió la orden
            if (!pubKeyBytes.contentEquals(Base58.base58Decode(direccionWallet))) {
                ultimoErrorSwap = "La transacción no pertenece a tu wallet"
                return@withContext null
            }

            // Ubicar nuestro slot de firma (en swaps gasless Jupiter es el fee payer y firmamos en otro índice)
            val (numFirmas, offsetFirmas) = leerCompactU16(txBytes, 0)
            val messageOffset = offsetFirmas + numFirmas * 64
            val message = txBytes.copyOfRange(messageOffset, txBytes.size)
            val indice = indiceFirmante(message, pubKeyBytes, numFirmas)
            if (indice < 0) {
                ultimoErrorSwap = "La transacción no requiere tu firma — rechazada"
                return@withContext null
            }

            val signer = Ed25519Signer()
            signer.init(true, Ed25519PrivateKeyParameters(privKeyBytes, 0))
            signer.update(message, 0, message.size)
            val signature = signer.generateSignature()

            val signedTx = txBytes.copyOf()
            signature.copyInto(signedTx, destinationOffset = offsetFirmas + indice * 64)

            // SEGURIDAD: simular y comprobar que la transacción solo hace el swap pedido
            val motivo = SimuladorTx.verificarSwap(
                Base64.encodeToString(signedTx, Base64.NO_WRAP), direccionWallet, inMint, inAmount.toLong()
            )
            if (motivo != null) {
                Log.e(TAG, "Swap rechazado por la verificación: $motivo")
                ultimoErrorSwap = "Swap rechazado por seguridad: $motivo"
                return@withContext null
            }

            val execBody = JSONObject().apply {
                put("signedTransaction", Base64.encodeToString(signedTx, Base64.NO_WRAP))
                put("requestId", requestId)
            }.toString()
            val resp = jupPost("/ultra/v1/execute", execBody)
                ?: run { ultimoErrorSwap = "Jupiter no respondió al ejecutar"; return@withContext null }
            val json = JSONObject(resp)
            val firma = json.optString("signature", "")
            if (json.optString("status") == "Success" && firma.isNotEmpty()) {
                firma
            } else {
                Log.e(TAG, "Execute falló: $resp")
                ultimoErrorSwap = traducirError(json.optString("error", "El swap falló en la red"))
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error ejecutando swap: ${e.message}")
            ultimoErrorSwap = "Error: ${e.message}"
            null
        } finally {
            // ALTA-1: zerizar material criptográfico sensible de memoria
            privKeyBytes?.fill(0)
            seed?.fill(0)
        }
    }

    /** Lee un compact-u16 de Solana. Devuelve (valor, offset siguiente). */
    private fun leerCompactU16(bytes: ByteArray, offset: Int): Pair<Int, Int> {
        var valor = 0
        var shift = 0
        var i = offset
        while (true) {
            val b = bytes[i].toInt() and 0xFF
            valor = valor or ((b and 0x7F) shl shift)
            i++
            if (b and 0x80 == 0) break
            shift += 7
        }
        return valor to i
    }

    /** Índice de [pubKey] entre las cuentas firmantes del mensaje (legacy o v0), o -1. */
    private fun indiceFirmante(message: ByteArray, pubKey: ByteArray, numFirmas: Int): Int {
        var i = 0
        if (message[0].toInt() and 0x80 != 0) i++   // prefijo de versión (v0)
        val requeridas = message[i].toInt() and 0xFF
        i += 3                                       // header
        val (numCuentas, inicio) = leerCompactU16(message, i)
        val limite = minOf(requeridas, numFirmas, numCuentas)
        for (k in 0 until limite) {
            val desde = inicio + k * 32
            if (message.copyOfRange(desde, desde + 32).contentEquals(pubKey)) return k
        }
        return -1
    }
}
