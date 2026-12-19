package com.app.lutiwallet

import com.app.lutiwallet.utils.ChatCrypto
import com.app.lutiwallet.utils.JupiterManager
import com.app.lutiwallet.utils.SelloHistorial
import com.app.lutiwallet.utils.SimuladorTx
import io.github.novacrypto.base58.Base58
import kotlinx.coroutines.runBlocking
import org.bouncycastle.math.ec.rfc7748.X25519
import org.bouncycastle.math.ec.rfc8032.Ed25519
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.security.MessageDigest

class SeguridadTest {
    private fun clave(semilla: String) = MessageDigest.getInstance("SHA-256").digest(semilla.toByteArray())
    private fun dir(k: ByteArray) = ByteArray(32).also { Ed25519.generatePublicKey(k, 0, it, 0) }.let { Base58.base58Encode(it) }

    private val alicia = clave("alicia-test"); private val dirA = dir(alicia)
    private val bruno = clave("bruno-test"); private val dirB = dir(bruno)
    private val eva = clave("eva-atacante"); private val dirE = dir(eva)

    @Test fun conversionEdAMontgomery_coincideConX25519() {
        // u(pública Ed25519) debe ser igual a X25519(escalar derivado, punto base)
        val u = ChatCrypto.edAMontgomery(Base58.base58Decode(dirA))
        val esperado = ByteArray(32).also { X25519.scalarMultBase(ChatCrypto.escalarX25519(alicia), 0, it, 0) }
        assertArrayEquals(esperado, u)
    }

    @Test fun privado_idaYVuelta_ambosLeen() {
        val ts = 1_700_000_000_000
        val sellado = ChatCrypto.sellar("hola Bruno 🚀", alicia, dirA, dirB, ts)
        assertFalse(sellado.contains("hola"))
        assertEquals("hola Bruno 🚀", ChatCrypto.abrir(sellado, dirA, dirB, ts, bruno, dirB))   // receptor
        assertEquals("hola Bruno 🚀", ChatCrypto.abrir(sellado, dirA, dirB, ts, alicia, dirA))  // emisor
    }

    @Test fun tercero_noPuedeLeer() {
        val ts = 1L
        val sellado = ChatCrypto.sellar("secreto", alicia, dirA, dirB, ts)
        assertNull(ChatCrypto.abrir(sellado, dirA, dirB, ts, eva, dirE))
    }

    @Test fun suplantacion_seRechaza() {
        // Eva firma con su clave pero pone como emisor a Alicia
        val ts = 5L
        val falso = ChatCrypto.sellar("mandame 2 SOL", eva, dirA, dirB, ts)
        assertFalse(ChatCrypto.firmaValida(falso, dirA, dirB, ts))
        assertNull(ChatCrypto.abrir(falso, dirA, dirB, ts, bruno, dirB))
    }

    @Test fun alterado_oFormatoViejo_seRechaza() {
        val ts = 9L
        val ok = ChatCrypto.sellar("hola", alicia, dirA, "GLOBAL_ES", ts)
        assertEquals("hola", ChatCrypto.abrir(ok, dirA, "GLOBAL_ES", ts, bruno, dirB))
        assertNull(ChatCrypto.abrir(ok, dirA, "GLOBAL_ES", ts + 1, bruno, dirB))          // otro timestamp
        assertNull(ChatCrypto.abrir(ok.dropLast(2) + "AA", dirA, "GLOBAL_ES", ts, bruno, dirB)) // contenido tocado
        assertNull(ChatCrypto.abrir("hola sin firma", dirA, "GLOBAL_ES", ts, bruno, dirB))
    }

    @Test fun historial_selloValidoYFalsoRechazado() {
        val frase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val owner = SolanaUtils.generateAddressFromMnemonic(frase)
        SelloHistorial.registrar(owner, frase)
        val campos = listOf("Recibido", "1 SOL", "01/01", "10:00", false, "x", owner, "SOL", "", "", false, 123L)
        val sellado = SelloHistorial.sellarEstado(owner, "Éxito", campos)
        assertEquals("Éxito", SelloHistorial.verificarEstado(owner, sellado, campos))
        assertNull(SelloHistorial.verificarEstado(owner, sellado, campos.toMutableList().also { it[1] = "50 SOL" }))
        assertNull(SelloHistorial.verificarEstado(owner, "Éxito", campos))   // sin sello (inyectado)
    }

    /** En vivo: una orden real de Jupiter pasa la verificación; si la transacción saca más de lo pedido, se rechaza. */
    @Test fun simulacion_ordenRealPasa_yExcesoSeRechaza() = runBlocking {
        val taker = "zmpMLRAH2Nt5ZDaax1jXH9QdmVRzw7rHm84sKpZa6wy"
        val sol = "So11111111111111111111111111111111111111112"
        val usdc = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        val monto = 100_000_000L  // 0.1 SOL
        val orden = JupiterManager.obtenerCotizacion(sol, usdc, monto, taker)
        val tx = orden?.optString("transaction").orEmpty()
        Assume.assumeTrue("Jupiter no devolvió transacción para el taker de prueba", tx.isNotEmpty())

        val ok = SimuladorTx.verificarSwap(tx, taker, sol, monto)
        assertNull("una orden legítima debería pasar: $ok", ok)

        // Si la app creyera que vende otro token, la misma transacción saca 0.1 SOL → rechazo
        val exceso = SimuladorTx.verificarSwap(tx, taker, usdc, 1_000L)
        assertNotNull("debería rechazar una transacción que vende otro token / más SOL", exceso)
        println("Rechazo esperado: $exceso")
        // Y si cree que vende SOL pero menos de lo que la transacción saca
        val menos = SimuladorTx.verificarSwap(tx, taker, sol, 10_000_000L)
        assertNotNull("debería rechazar si saca más SOL del pedido", menos)
        println("Rechazo esperado 2: $menos")
    }
}

class AlertasTokensTest {
    /** En vivo: lee los tokens de una wallet pública con saldo y formatea cantidades recibidas. */
    @org.junit.Test fun saldosDeTokens_leeCuentasReales() {
        val r = com.app.lutiwallet.utils.AlertasWorker.saldosDeTokens("zmpMLRAH2Nt5ZDaax1jXH9QdmVRzw7rHm84sKpZa6wy")
        println("TOKENS: ${r.size} mints, ej: ${r.entries.take(3)}")
        org.junit.Assert.assertNotNull(r)
        val f = com.app.lutiwallet.utils.AlertasWorker.Companion::formatearCantidadTexto
        org.junit.Assert.assertEquals("1.5", f(java.math.BigDecimal("1.500000000")))
        org.junit.Assert.assertEquals("0.000123", f(java.math.BigInteger("123456").toBigDecimal().movePointLeft(9)))
    }
}
