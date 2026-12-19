package com.app.lutiwallet

import com.app.lutiwallet.utils.RespaldoWallet
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RespaldoWalletTest {
    private val frase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private val claveB58 = "4yiSbDpss6NEjyCYXzAAGWXWuCNK51WXkUqnzaC1fMWU1daDdC3Yn3R5ptMq32bzyETNDHULGc2eQwKBHFijJgCQ"
    private val clave32 = "EPewuAkCvRz1oiFnqoATLL4eH9hz1iyNGVW3hL6PPBvu"
    private val claveJson = "[198,245,157,55,231,220,62,213,58,36,96,148,136,227,0,178,114,86,255,10,40,49,168,73,93,190,245,142,199,57,97,78,231,25,252,137,170,243,137,98,57,185,3,154,153,82,173,37,76,176,180,118,227,83,110,132,142,87,170,116,159,57,152,121]"
    private val pass = "Respaldo#2026".toCharArray()

    @Test fun exportarEImportar_recuperaTodasLasBilleteras() {
        val archivo = RespaldoWallet.exportar(listOf(frase, claveB58), pass.copyOf())
        assertFalse("el archivo no debe contener secretos en claro", archivo.contains("abandon") || archivo.contains(claveB58))
        val r = RespaldoWallet.importar(archivo, pass.copyOf())
        assertEquals(listOf(frase, claveB58), r.map { it.secreto })
        assertEquals(SolanaUtils.generateAddressFromMnemonic(frase), r[0].direccion)
        assertEquals(SolanaUtils.generateAddressFromMnemonic(claveB58), r[1].direccion)
    }

    @Test(expected = RespaldoWallet.PasswordIncorrecta::class)
    fun passwordIncorrecta() {
        val archivo = RespaldoWallet.exportar(listOf(frase), pass.copyOf())
        RespaldoWallet.importar(archivo, "Otra#Pass1".toCharArray())
    }

    @Test fun archivoAlteradoSeRechaza() {
        val obj = JSONObject(RespaldoWallet.exportar(listOf(frase), pass.copyOf()))
        val d = obj.getString("datos"); obj.put("datos", (if (d[0] == 'A') "B" else "A") + d.substring(1))
        try { RespaldoWallet.importar(obj.toString(), pass.copyOf()); fail() } catch (e: Exception) {
            assertTrue(e is RespaldoWallet.PasswordIncorrecta || e is RespaldoWallet.ArchivoInvalido)
        }
    }

    @Test(expected = RespaldoWallet.ArchivoInvalido::class)
    fun archivoQueNoEsRespaldo() { RespaldoWallet.importar("{\"hola\":1}", pass.copyOf()) }

    @Test fun clavePrivadaExportable_formatoPhantom() {
        assertEquals(claveB58, SolanaUtils.clavePrivadaExportable(clave32))
        assertEquals(claveB58, SolanaUtils.clavePrivadaExportable(claveJson))
        // Cuenta de frase: la clave exportada reimportada da la misma dirección
        val exportada = SolanaUtils.clavePrivadaExportable(frase)
        assertEquals(SolanaUtils.generateAddressFromMnemonic(frase), SolanaUtils.generateAddressFromMnemonic(exportada))
    }
}
