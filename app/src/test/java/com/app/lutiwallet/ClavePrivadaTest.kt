package com.app.lutiwallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Importación por clave privada. Vectores generados con @solana/web3.js
 * (keypair descartable de prueba, sin fondos).
 */
class ClavePrivadaTest {
    private val pub = "GZ8AKmxxU73Cb89YyZyH57RNpxAAWQ6tq8y5iFvSSLn4"
    private val b58_64 = "4yiSbDpss6NEjyCYXzAAGWXWuCNK51WXkUqnzaC1fMWU1daDdC3Yn3R5ptMq32bzyETNDHULGc2eQwKBHFijJgCQ"
    private val b58_32 = "EPewuAkCvRz1oiFnqoATLL4eH9hz1iyNGVW3hL6PPBvu"
    private val json = "[198,245,157,55,231,220,62,213,58,36,96,148,136,227,0,178,114,86,255,10,40,49,168,73,93,190,245,142,199,57,97,78,231,25,252,137,170,243,137,98,57,185,3,154,153,82,173,37,76,176,180,118,227,83,110,132,142,87,170,116,159,57,152,121]"

    @Test fun clavePrivadaBase58_64bytes_formatoPhantom() {
        assertTrue(SolanaUtils.esClavePrivada(b58_64))
        assertEquals(pub, SolanaUtils.generateAddressFromMnemonic(b58_64))
        assertEquals(pub, SolanaUtils.generateAddressFromMnemonic("  $b58_64\n"))
    }

    @Test fun clavePrivadaBase58_32bytes() = assertEquals(pub, SolanaUtils.generateAddressFromMnemonic(b58_32))

    @Test fun keypairJsonSolanaCli() = assertEquals(pub, SolanaUtils.generateAddressFromMnemonic(json))

    @Test fun claveCorruptaSeRechaza() {
        assertFalse(SolanaUtils.esClavePrivada(b58_64.dropLast(1) + if (b58_64.last() == 'a') "b" else "a"))
        assertFalse(SolanaUtils.esClavePrivada("hola mundo"))
        assertFalse(SolanaUtils.esClavePrivada(""))
    }

    @Test fun fraseSemillaSigueDandoLaMismaDireccionQueAntes() {
        val frase = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        assertFalse(SolanaUtils.esClavePrivada(frase))
        assertEquals("EHqmfkN89RJ7Y33CXM6uCzhVeuywHoJXZZLszBHHZy7o", SolanaUtils.generateAddressFromMnemonic(frase))
    }
}
