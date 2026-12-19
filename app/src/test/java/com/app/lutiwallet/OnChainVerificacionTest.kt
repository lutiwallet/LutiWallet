package com.app.lutiwallet

import com.app.lutiwallet.utils.JupiterManager
import io.github.novacrypto.base58.Base58
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Verificación contra mainnet (solo lectura: simulateTransaction con sigVerify=false, nada se firma
 * ni se envía). Llama por reflexión a las funciones privadas reales de SolanaManager / JupiterManager.
 * Requiere internet. Ejecutar: gradlew :app:testDebugUnitTest --tests "*OnChainVerificacionTest*"
 */
class OnChainVerificacionTest {

    private val http = OkHttpClient()
    private val rpc = "https://api.mainnet-beta.solana.com"

    private val LWT = "Hcv4etTrv2L6Rab1qUsLz2xWWVtoJyvSoyajCpsGpump"
    private val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

    // Holders reales de LWT (owner → ATA) tomados de transacciones on-chain
    private val holder = "ETn59CS3J3LE1G2Q7j9dotimMyBH77q9QXG34G1HwXtu"
    private val holderAta = "AmJLtswn7Kfx6XURoS38oJDnUtLCCSEEmWDVez9T7upc"
    private val curva = "ERb9ihBVFW3zNJVK9p8qE9q3cyhspdEbYC7ABw5yxBM"
    private val curvaAta = "HwTHCidP76jaGnY3Fqe1wAD9oNaE4vUkY8pYJ9BAnD4j"
    private val takerConFondos = "zmpMLRAH2Nt5ZDaax1jXH9QdmVRzw7rHm84sKpZa6wy"

    private fun b58(s: String) = Base58.base58Decode(s)

    private fun deriveATA(wallet: String, mint: String, programa: String): String {
        val m = SolanaManager::class.java.getDeclaredMethod(
            "deriveATA", ByteArray::class.java, ByteArray::class.java, ByteArray::class.java
        ).apply { isAccessible = true }
        return Base58.base58Encode(m.invoke(SolanaManager, b58(wallet), b58(mint), b58(programa)) as ByteArray)
    }

    private fun rpcCall(body: String): JSONObject {
        repeat(5) { intento ->
            val res = http.newCall(
                Request.Builder().url(rpc).post(body.toRequestBody("application/json".toMediaType())).build()
            ).execute().body!!.string()
            val json = JSONObject(res)
            if (json.optJSONObject("error")?.optInt("code") != 429) return json
            Thread.sleep(2000L * (intento + 1))
        }
        error("RPC rate limited")
    }

    private fun simular(message: ByteArray): JSONObject {
        val tx = ByteArray(1 + 64 + message.size)
        tx[0] = 1
        message.copyInto(tx, 65)
        val b64 = Base64.getEncoder().encodeToString(tx)
        val body = """{"jsonrpc":"2.0","id":1,"method":"simulateTransaction","params":["$b64",
            {"encoding":"base64","sigVerify":false,"replaceRecentBlockhash":true}]}"""
        return rpcCall(body).getJSONObject("result").getJSONObject("value")
    }

    private fun buildTransfer(
        sender: String, senderAta: String, receiverAta: ByteArray, receiverWallet: String,
        crearAta: Boolean, amount: Long,
        mint: String = LWT, programa: String = TOKEN_2022, decimales: Int = 6
    ): ByteArray {
        val m = SolanaManager::class.java.declaredMethods.first { it.name == "buildSplTransferChecked" }
            .apply { isAccessible = true }
        return m.invoke(
            SolanaManager, b58(sender), b58(senderAta), receiverAta, b58(receiverWallet), b58(mint), b58(programa),
            crearAta, ByteArray(32), amount, decimales
        ) as ByteArray
    }

    private fun walletNueva(semilla: String) =
        Base58.base58Encode(java.security.MessageDigest.getInstance("SHA-256").digest(semilla.toByteArray()))

    private fun simularCrearAtaYTransferir(owner: String, ownerCuenta: String, mint: String, programa: String, decimales: Int) {
        // Las cuentas de prueba son de terceros: si vendieron todo, el vector ya no sirve → se omite
        val saldo = rpcCall("""{"jsonrpc":"2.0","id":1,"method":"getTokenAccountBalance","params":["$ownerCuenta"]}""")
            .optJSONObject("result")?.optJSONObject("value")?.optString("amount")?.toLongOrNull() ?: 0L
        org.junit.Assume.assumeTrue("Cuenta de prueba $ownerCuenta sin saldo", saldo > 0)
        val nueva = walletNueva("lutiwallet-test-$mint")
        val ataNueva = deriveATA(nueva, mint, programa)
        val msg = buildTransfer(owner, ownerCuenta, b58(ataNueva), nueva, crearAta = true, amount = 1, mint = mint, programa = programa, decimales = decimales)
        val sim = simular(msg)
        println("Logs ($mint): ${sim.optJSONArray("logs")}")
        assertTrue("Simulación falló: ${sim.opt("err")}", sim.isNull("err"))
    }

    @Test
    fun deriveATA_coincideConCuentasRealesOnChain() {
        assertEquals(holderAta, deriveATA(holder, LWT, TOKEN_2022))
        assertEquals(curvaAta, deriveATA(curva, LWT, TOKEN_2022))
        assertEquals(
            "4LV5YYnhvHeKSyPdWBq7LtDdatUBzmXoKgF32KZ9Y4ge",
            deriveATA("ChpkaVpw39p8W6RW2XoaBgzuc3rLATtie1wWcLw8jka9", LWT, TOKEN_2022)
        )
        // SPL clásico: cuenta USDC real del mismo holder
        assertEquals(
            "8zTWM8JULV2uzcFB6njux1YNPTir1N2eRkxfkyQ2hBbN",
            deriveATA(holder, "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA")
        )
    }

    @Test
    fun transferCheckedLWT_aCuentaExistente_simulaOk() {
        val msg = buildTransfer(holder, holderAta, b58(curvaAta), curva, crearAta = false, amount = 1_000_000)
        val sim = simular(msg)
        println("Logs: ${sim.optJSONArray("logs")}")
        assertTrue("Simulación falló: ${sim.opt("err")}", sim.isNull("err"))
    }

    // Holders con SOL suficiente para pagar el rent de la ATA nueva (el holder de LWT no alcanza)
    @Test
    fun token2022Pump_aWalletNueva_creaAtaIdempotenteYTransfiere_simulaOk() = simularCrearAtaYTransferir(
        owner = "zmpMLRAH2Nt5ZDaax1jXH9QdmVRzw7rHm84sKpZa6wy",
        ownerCuenta = "CAiGu98FkrywFUhpVhLLgw5yhenR1hYMSeMoXwiUMG3w",
        mint = "9cRCn9rGT8V2imeM2BaKs13yhMEais3ruM3rPvTGpump", programa = TOKEN_2022, decimales = 6
    )

    @Test
    fun splClasicoUSDC_aWalletNueva_creaAtaIdempotenteYTransfiere_simulaOk() = simularCrearAtaYTransferir(
        owner = "Ayi1CHJY2GHBvWcFB4PX7zSUtLrPFkHgY86EbGRcDFNB",
        ownerCuenta = "B7P83vSUrT6jnmCLMcvcqtgaFvfhPPGyptGTLXXqBuWt",
        mint = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
        programa = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA", decimales = 6
    )

    @Test
    fun ultra_ubicaElSlotDeFirmaDelTaker() {
        val res = http.newCall(
            Request.Builder().url(
                "https://lite-api.jup.ag/ultra/v1/order?inputMint=So11111111111111111111111111111111111111112" +
                        "&outputMint=$LWT&amount=10000000&taker=$takerConFondos"
            ).build()
        ).execute().body!!.string()
        val orden = JSONObject(res)
        val txB64 = orden.optString("transaction", "")
        if (txB64.isEmpty()) {
            println("Ultra no devolvió tx (taker sin fondos?): ${orden.optString("errorMessage")} — se omite")
            return
        }
        val tx = Base64.getDecoder().decode(txB64)
        val leer = JupiterManager::class.java.getDeclaredMethod("leerCompactU16", ByteArray::class.java, Int::class.javaPrimitiveType)
            .apply { isAccessible = true }

        val par = leer.invoke(JupiterManager, tx, 0) as Pair<*, *>
        val numFirmas = par.first as Int
        val offset = par.second as Int
        val message = tx.copyOfRange(offset + numFirmas * 64, tx.size)
        val indice = JupiterManager::class.java.getDeclaredMethod(
            "indiceFirmante", ByteArray::class.java, ByteArray::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }.invoke(JupiterManager, message, b58(takerConFondos), numFirmas) as Int
        println("Ultra: router=${orden.optString("router")} gasless=${orden.optBoolean("gasless")} firmas=$numFirmas índice=$indice")
        assertTrue("No se encontró el slot del taker", indice in 0 until numFirmas)
    }
}
