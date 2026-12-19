package com.app.lutiwallet

import com.app.lutiwallet.utils.GraficoManager
import com.app.lutiwallet.utils.Temporalidad
import com.app.lutiwallet.utils.TipoCambio
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PreciosYCambioTest {
    @Test fun dolarCripto_formatoNuevoDeCriptoYa() {
        val body = """{"oficial":{"price":1650},"cripto":{"ccb":{"ask":1750.5,"bid":1734.3},"usdt":{"ask":1751.6,"bid":1739.9}}}"""
        assertEquals((1751.6 + 1739.9) / 2, TipoCambio.parsearDolarCripto(body)!!, 1e-9)
    }

    @Test fun dolarCripto_formatoViejo() = assertEquals(1500.0, TipoCambio.parsearDolarCripto("""{"cripto":1500}""")!!, 0.0)

    @Test fun ohlcvGecko_seOrdenaAscendenteEnMs() {
        val body = """{"data":{"attributes":{"ohlcv_list":[[200,1,1,1,3.0,0],[100,1,1,1,2.0,0]]}}}"""
        val p = GraficoManager.parsearGecko(body)
        assertEquals(listOf(100_000L, 200_000L), p.map { it.tiempoMs })
        assertEquals(listOf(2.0, 3.0), p.map { it.precio })
    }

    /** En vivo: tipos de cambio y gráficos reales (SOL por Binance, $LWT de pump.fun por GeckoTerminal). */
    @Test fun enVivo_tiposDeCambioYGraficos() = runBlocking {
        TipoCambio.actualizar(forzar = true)
        assertTrue("debería haber cotización real", TipoCambio.actualizadoMs > 0)
        val ars = TipoCambio.factor("ARS"); val eur = TipoCambio.factor("EUR")
        println("ARS=$ars (cripto=${TipoCambio.arsEsCripto}) EUR=$eur BRL=${TipoCambio.factor("BRL")}")
        assertTrue(ars in 500.0..20000.0); assertTrue(eur in 0.5..1.5)

        val sol = GraficoManager.historial("So11111111111111111111111111111111111111112", Temporalidad.D1)
        assertNotNull(sol); assertTrue("SOL 24h: ${sol!!.size} puntos", sol.size > 50)
        val lwt = GraficoManager.historial(com.app.lutiwallet.utils.LWT_MINT_ADDRESS, Temporalidad.A1)
        assertNotNull("GeckoTerminal debería devolver historial de LWT", lwt)
        println("SOL 24h: ${sol.size} puntos, último ${sol.last().precio} · LWT 1A: ${lwt!!.size} puntos")
    }

    @Test fun tipoCambio_todasLasMonedasEnVivo() = kotlinx.coroutines.runBlocking {
        com.app.lutiwallet.utils.TipoCambio.actualizar(forzar = true)
        val t = com.app.lutiwallet.utils.TipoCambio
        println("EN VIVO: " + listOf("ARS","BRL","EUR","GBP","MXN","CNY","INR","AED","PYG").joinToString(" ") { "$it=" + t.factor(it) })
        org.junit.Assert.assertTrue(t.actualizadoMs > 0)
        org.junit.Assert.assertTrue(t.factor("EUR") in 0.5..1.5)
        org.junit.Assert.assertTrue(t.factor("BRL") in 2.0..15.0)
        org.junit.Assert.assertTrue(t.factor("MXN") in 8.0..40.0)
        org.junit.Assert.assertTrue(t.arsEsCripto)
    }
}
