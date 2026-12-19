package com.app.lutiwallet

import android.util.Base64
import android.util.Log
import io.github.novacrypto.base58.Base58
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bitcoinj.crypto.MnemonicCode
import java.nio.ByteBuffer
import java.nio.ByteOrder

object SolanaManager {
    // Cliente con certificate pinning — ALTA-7
    private val client = com.app.lutiwallet.utils.LutiHttpClient.rpcClient
    private const val RPC_URL = "https://api.mainnet-beta.solana.com"
    private const val SPL_TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    // FIX: el ID anterior ("...LJe8bv") no existe on-chain → crear la cuenta del receptor siempre fallaba
    private const val ASSOCIATED_TOKEN_PROGRAM = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val TOKEN_2022_PROGRAM = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"

    suspend fun getBalance(address: String): Double = withContext(Dispatchers.IO) {
        val json = """{"jsonrpc":"2.0","id":1,"method":"getBalance","params":["$address"]}"""
        val request = Request.Builder().url(RPC_URL).post(json.toRequestBody("application/json".toMediaType())).build()
        try {
            val res = client.newCall(request).execute()
            JSONObject(res.body?.string() ?: "").getJSONObject("result").getLong("value").toDouble() / 1_000_000_000.0
        } catch (e: Exception) { 0.0 }
    }

    // Obtener token account asociada a una wallet para un mint específico
    suspend fun getTokenAccount(walletAddress: String, mintAddress: String): String? = withContext(Dispatchers.IO) {
        try {
            val json = """
                {
                    "jsonrpc": "2.0",
                    "id": 1,
                    "method": "getTokenAccountsByOwner",
                    "params": [
                        "$walletAddress",
                        {"mint": "$mintAddress"},
                        {"encoding": "jsonParsed"}
                    ]
                }
            """.trimIndent()
            val request = Request.Builder().url(RPC_URL).post(json.toRequestBody("application/json".toMediaType())).build()
            val res = client.newCall(request).execute()
            val root = JSONObject(res.body?.string() ?: "")
            val accounts = root.getJSONObject("result").getJSONArray("value")
            if (accounts.length() > 0) {
                accounts.getJSONObject(0).getString("pubkey")
            } else null
        } catch (e: Exception) {
            Log.e("SolanaManager", "Error obteniendo token account: ${e.message}")
            null
        }
    }

    /** Programa dueño del mint: Token clásico o Token-2022 (pump.fun nuevos usan Token-2022). */
    suspend fun getTokenProgramDelMint(mintAddress: String): String? = withContext(Dispatchers.IO) {
        try {
            val json = """{"jsonrpc":"2.0","id":1,"method":"getAccountInfo","params":["$mintAddress",{"encoding":"base64"}]}"""
            val request = Request.Builder().url(RPC_URL).post(json.toRequestBody("application/json".toMediaType())).build()
            val res = client.newCall(request).execute()
            val owner = JSONObject(res.body?.string() ?: "")
                .getJSONObject("result").getJSONObject("value").getString("owner")
            if (owner == SPL_TOKEN_PROGRAM || owner == TOKEN_2022_PROGRAM) owner else null
        } catch (e: Exception) {
            Log.e("SolanaManager", "Error obteniendo programa del mint: ${e.message}")
            null
        }
    }

    // Derivar Associated Token Account (ATA): PDA de [wallet, token_program, mint] bajo el ATA program.
    // FIX: antes se esperaba que validatePublicKeyPartial lanzara excepción, pero devuelve boolean,
    // así que la derivación nunca encontraba una PDA y enviar a una wallet nueva siempre fallaba.
    private fun deriveATA(walletPubkey: ByteArray, mintPubkey: ByteArray, tokenProgram: ByteArray): ByteArray {
        val ataProgram = Base58.base58Decode(ASSOCIATED_TOKEN_PROGRAM)
        for (bump in 255 downTo 0) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            digest.update(walletPubkey)
            digest.update(tokenProgram)
            digest.update(mintPubkey)
            digest.update(byteArrayOf(bump.toByte()))
            digest.update(ataProgram)
            digest.update("ProgramDerivedAddress".toByteArray())
            val hash = digest.digest()
            val estaEnCurva = org.bouncycastle.math.ec.rfc8032.Ed25519.validatePublicKeyPartial(hash, 0)
            if (!estaEnCurva) return hash
        }
        throw Exception("No se pudo derivar ATA")
    }

    suspend fun sendSplToken(
        frase: String,
        mintAddress: String,
        destino: String,
        cantidad: Double,
        decimals: Int
    ): String? = withContext(Dispatchers.IO) {
        var seed: ByteArray? = null
        var privKeyBytes: ByteArray? = null
        try {
            // Acepta frase semilla o clave privada importada
            privKeyBytes = com.app.lutiwallet.SolanaUtils.clavePrivada(frase)
            val privKeyParams = Ed25519PrivateKeyParameters(privKeyBytes, 0)
            val senderPubkey = privKeyParams.generatePublicKey().encoded
            val senderAddress = Base58.base58Encode(senderPubkey)

            val tokenProgram = getTokenProgramDelMint(mintAddress)
                ?: return@withContext null.also { Log.e("SolanaManager", "Mint inválido: $mintAddress") }
            val tokenProgramBytes = Base58.base58Decode(tokenProgram)

            val senderTokenAccount = getTokenAccount(senderAddress, mintAddress)
                ?: return@withContext null.also { Log.e("SolanaManager", "No tiene token account para $mintAddress") }

            val receiverPubkey = Base58.base58Decode(destino)
            val mintPubkey = Base58.base58Decode(mintAddress)

            // Si el receptor ya tiene una cuenta para el mint la usamos; si no, creamos su ATA
            // (CreateIdempotent: no falla si justo se creó en paralelo).
            val cuentaExistente = getTokenAccount(destino, mintAddress)
            val receiverTokenAccountBytes = cuentaExistente?.let { Base58.base58Decode(it) }
                ?: deriveATA(receiverPubkey, mintPubkey, tokenProgramBytes)

            val blockhashStr = getRecentBlockhash() ?: return@withContext null
            val blockhash = Base58.base58Decode(blockhashStr)

            val amount = java.math.BigDecimal(cantidad.toString())
                .movePointRight(decimals)
                .setScale(0, java.math.RoundingMode.DOWN)
                .toLong()
            if (amount <= 0) return@withContext null

            val message = buildSplTransferChecked(
                senderPubkey = senderPubkey,
                senderTokenAccount = Base58.base58Decode(senderTokenAccount),
                receiverTokenAccount = receiverTokenAccountBytes,
                receiverWallet = receiverPubkey,
                mint = mintPubkey,
                tokenProgram = tokenProgramBytes,
                crearAta = cuentaExistente == null,
                blockhash = blockhash,
                amount = amount,
                decimals = decimals
            )

            val signer = Ed25519Signer()
            signer.init(true, privKeyParams)
            signer.update(message, 0, message.size)
            val signature = signer.generateSignature()

            val transaction = ByteArray(1 + 64 + message.size)
            transaction[0] = 1
            signature.copyInto(transaction, 1)
            message.copyInto(transaction, 65)

            broadcastTransaction(Base64.encodeToString(transaction, Base64.NO_WRAP))

        } catch (e: Exception) {
            Log.e("SolanaManager", "Error en sendSplToken: ${e.message}")
            null
        } finally {
            // ALTA-1: zerizar material criptográfico sensible de memoria
            privKeyBytes?.fill(0)
            seed?.fill(0)
        }
    }

    /**
     * Mensaje legacy con [CreateAssociatedTokenAccountIdempotent] opcional + TransferChecked.
     * TransferChecked (instrucción 12) funciona tanto en Token clásico como en Token-2022;
     * el Transfer simple (3) es rechazado por Token-2022 en mints con extensiones.
     */
    private fun buildSplTransferChecked(
        senderPubkey: ByteArray,
        senderTokenAccount: ByteArray,
        receiverTokenAccount: ByteArray,
        receiverWallet: ByteArray,
        mint: ByteArray,
        tokenProgram: ByteArray,
        crearAta: Boolean,
        blockhash: ByteArray,
        amount: Long,
        decimals: Int
    ): ByteArray {
        val transferData = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(12)            // TransferChecked
            putLong(amount)
            put(decimals.toByte())
        }.array()

        val sysProgram = Base58.base58Decode("11111111111111111111111111111111")
        val ataProgram = Base58.base58Decode(ASSOCIATED_TOKEN_PROGRAM)

        // Orden: firmante escribible, escribibles sin firma, solo-lectura sin firma
        val keys = mutableListOf(
            senderPubkey,          // 0 signer, writable (payer)
            senderTokenAccount,    // 1 writable
            receiverTokenAccount,  // 2 writable
            mint,                  // 3 readonly
            tokenProgram           // 4 readonly
        )
        if (crearAta) {
            keys += receiverWallet // 5 readonly
            keys += sysProgram     // 6 readonly
            keys += ataProgram     // 7 readonly
        }
        val readonlyUnsigned = keys.size - 3

        val out = java.io.ByteArrayOutputStream()
        out.write(1); out.write(0); out.write(readonlyUnsigned)
        out.write(keys.size)
        keys.forEach { out.write(it) }
        out.write(blockhash)

        out.write(if (crearAta) 2 else 1)
        if (crearAta) {
            // CreateAssociatedTokenAccountIdempotent: payer, ata, owner, mint, system, token_program
            out.write(7)
            out.write(6); out.write(0); out.write(2); out.write(5); out.write(3); out.write(6); out.write(4)
            out.write(1); out.write(1) // data = [1]
        }
        // TransferChecked: source, mint, destination, authority
        out.write(4)
        out.write(4); out.write(1); out.write(3); out.write(2); out.write(0)
        out.write(transferData.size)
        out.write(transferData)
        return out.toByteArray()
    }

    suspend fun sendSolReal(frase: String, destino: String, monto: Double): String? = withContext(Dispatchers.IO) {
        var seed: ByteArray? = null
        var privKeyBytes: ByteArray? = null
        try {
            val blockhashStr = getRecentBlockhash() ?: return@withContext null
            val blockhash = Base58.base58Decode(blockhashStr)

            // Acepta frase semilla o clave privada importada
            privKeyBytes = com.app.lutiwallet.SolanaUtils.clavePrivada(frase)
            val privKeyParams = Ed25519PrivateKeyParameters(privKeyBytes!!, 0)
            val pubKeyBytes = privKeyParams.generatePublicKey().encoded

            // C-7: protección contra overflow con valores Double extremos
            val lamports = (monto * 1_000_000_000.0)
                .coerceIn(1.0, 9_000_000_000_000_000.0) // máx ~9M SOL
                .toLong()
            val destPubkey = Base58.base58Decode(destino)
            val sysProgId = Base58.base58Decode("11111111111111111111111111111111")

            val message = ByteBuffer.allocate(256).apply {
                order(ByteOrder.LITTLE_ENDIAN)
                put(1); put(0); put(1)
                put(3)
                put(pubKeyBytes)
                put(destPubkey)
                put(sysProgId)
                put(blockhash)
                put(1)
                put(2)
                put(2)
                put(0); put(1)
                put(12)
                putInt(2)
                putLong(lamports)
            }.run {
                val out = ByteArray(position()); flip(); get(out); out
            }

            val signer = Ed25519Signer()
            signer.init(true, privKeyParams)
            signer.update(message, 0, message.size)
            val signature = signer.generateSignature()

            val transaction = ByteBuffer.allocate(1 + 64 + message.size).apply {
                put(1); put(signature); put(message)
            }.run {
                flip(); val out = ByteArray(remaining()); get(out); out
            }

            val base64Tx = Base64.encodeToString(transaction, Base64.NO_WRAP)
            broadcastTransaction(base64Tx)

        } catch (e: Exception) {
            Log.e("LutiWallet", "Error en firma: ${e.message}")
            null
        } finally {
            // ALTA-1: zerizar material criptográfico sensible de memoria
            privKeyBytes?.fill(0)
            seed?.fill(0)
        }
    }

    private suspend fun getRecentBlockhash(): String? = withContext(Dispatchers.IO) {
        val json = """{"jsonrpc":"2.0","id":1,"method":"getLatestBlockhash","params":[{"commitment":"finalized"}]}"""
        val request = Request.Builder().url(RPC_URL).post(json.toRequestBody("application/json".toMediaType())).build()
        try {
            val res = client.newCall(request).execute()
            JSONObject(res.body?.string() ?: "").getJSONObject("result").getJSONObject("value").getString("blockhash")
        } catch (e: Exception) { null }
    }

    private suspend fun broadcastTransaction(base64Tx: String): String? = withContext(Dispatchers.IO) {
        val json = """{"jsonrpc":"2.0","id":1,"method":"sendTransaction","params":["$base64Tx", {"encoding":"base64","skipPreflight":false}]}"""
        val request = Request.Builder().url(RPC_URL).post(json.toRequestBody("application/json".toMediaType())).build()
        try {
            val res = client.newCall(request).execute()
            val jsonRes = JSONObject(res.body?.string() ?: "")
            if (jsonRes.has("result")) {
                jsonRes.getString("result")
            } else {
                Log.e("LutiWallet", "RPC Rechazó la TX: $jsonRes")
                null
            }
        } catch (e: Exception) { null }
    }
}