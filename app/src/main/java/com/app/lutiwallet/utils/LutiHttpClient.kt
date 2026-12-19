package com.app.lutiwallet.utils

import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Clientes HTTP centralizados para toda la app.
 *
 * [rpcClient]  — usado exclusivamente para llamadas al nodo RPC de Solana
 *               (api.mainnet-beta.solana.com). Tiene certificate pinning activo.
 *               Pines actuales (verificados 2026-12-18):
 *                 · Leaf cert               : vence 2027-02-20
 *                 · ZeroSSL ECC DV SSL CA 2 : vence 2035-09-23 (intermediario)
 *                 · Sectigo Root E46        : vence 2038-01-18 (raíz)
 *               Con intermediario + raíz pinneados, la renovación del leaf ya no
 *               rompe la app (antes solo se pinneaba leaf + un intermediario viejo,
 *               y cuando ZeroSSL rotó ambos en 2026 todas las llamadas RPC fallaron).
 *
 * [apiClient]  — para Jupiter API, DexScreener, CoinGecko, Binance, etc.
 *               Sin pinning (esos dominios rotan certificados con frecuencia).
 */
object LutiHttpClient {

    private const val RPC_HOST = "api.mainnet-beta.solana.com"

    // Leaf cert (vence 2027-02-20)
    private const val PIN_LEAF = "sha256/fN1r4pIO/af/mVFNemhy3eLOfTUw9/RBKT1mFOGfllU="

    // ZeroSSL ECC DV SSL CA 2 (intermediario, vence 2035)
    private const val PIN_INTERMEDIATE = "sha256/xwyjb5aN7tSRWj02XSZa2cKGLxXLdKHUBfLT/7twjhQ="

    // Sectigo Public Server Authentication Root E46 (raíz, vence 2038)
    private const val PIN_ROOT = "sha256/sLVjNUaFYfW7n6EtgBeEpjOlcnBdNPMrZDRF36iwBdE="

    private val certificatePinner = CertificatePinner.Builder()
        .add(RPC_HOST, PIN_LEAF)
        .add(RPC_HOST, PIN_INTERMEDIATE)
        .add(RPC_HOST, PIN_ROOT)
        .build()

    /** Cliente con certificate pinning — solo para api.mainnet-beta.solana.com */
    val rpcClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .certificatePinner(certificatePinner)
        .build()

    /** Cliente sin pinning — para APIs externas (Jupiter, DexScreener, etc.) */
    val apiClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .addHeader("Accept", "application/json")
                .addHeader("Content-Type", "application/json")
                .addHeader("User-Agent", "LutiWallet/2.6 Android")
                .build()
            chain.proceed(request)
        }
        .build()
}
