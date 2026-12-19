package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import android.util.Log
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.modelo.Transaccion
import com.app.lutiwallet.modelo.agregarTransaccionFirebase
import com.app.lutiwallet.utils.TipoOperacion
import com.app.lutiwallet.utils.comisionPara
import com.app.lutiwallet.utils.DIRECCION_TESORERIA
import com.app.lutiwallet.utils.ImagenToken
import com.app.lutiwallet.utils.JupiterManager
import com.app.lutiwallet.utils.format
import com.app.lutiwallet.utils.formatearCantidad
import com.app.lutiwallet.utils.obtenerFactorFiat
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import com.app.lutiwallet.viewmodel.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.app.lutiwallet.utils.LutiHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/** Opción de staking líquido: se cambia SOL por un token (LST) que se revaloriza con las recompensas. */
private data class ProtocoloStaking(
    val nombre: String,
    val subtitulo: String,
    val mint: String,
    val symbol: String,
    val decimals: Int = 9,
    val colorAccent: Color,
    val logoUrl: String = "",
    /** API propia con el APY actual (si el protocolo la tiene). */
    val urlApy: String? = null,
    val apyFallback: Double,
    val destacado: String? = null
)

private const val ICONOS = "https://static.datapi.jup.ag/token-icons/"

private val PROTOCOLOS_STAKING = listOf(
    ProtocoloStaking("Jito", "Recompensas de staking + MEV", "J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn", "JitoSOL",
        colorAccent = Color(0xFF5CE0A0), apyFallback = 6.8, destacado = "Más usado"),
    ProtocoloStaking("Marinade", "Reparte tu stake entre cientos de validadores", "mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So", "mSOL",
        colorAccent = Color(0xFF2EE6FF), urlApy = "https://api.marinade.finance/msol/apy/1y", apyFallback = 6.0),
    ProtocoloStaking("Jupiter", "Staking oficial de Jupiter, sin comisión de pool", "jupSoLaHXQiZZTSfEWMTRRgpnyFm8f6sZdosWBjx93v", "JupSOL",
        colorAccent = Color(0xFFC7F284), logoUrl = ICONOS + "f65f73e25b3eadcdd65ac25be847bf9d2766822164fb118b37bb3824ee3cb69b.webp", apyFallback = 7.0),
    ProtocoloStaking("Sanctum Infinity", "Canasta de LSTs + comisiones de trading", "5oVNBeEEQvYi1cX3ir8Dx5n1P7pdxydbGF2X4TxVusJm", "INF",
        colorAccent = Color(0xFFB57BFF), logoUrl = ICONOS + "2edf428f8e86f7039a20f1d865c4650871b90b25a5be695444ea817d7aed1c46.webp", apyFallback = 7.2),
    ProtocoloStaking("Drift", "Staking de Drift, usable como garantía", "Dso1bDeDjCQxTrWHqUUi63oBvV7Mdm6WaobLbQ7gnPQ", "dSOL",
        colorAccent = Color(0xFF8A9BFF), logoUrl = ICONOS + "1ce19df9a911d57687ff7ebb29deb8614ace8bb6fe16718e422ca4b0b9420d8d.webp", apyFallback = 6.9),
    ProtocoloStaking("BlazeStake", "Staking descentralizado de la comunidad", "bSo13r4TkiE4KumL71LsHTPpL2euBYLFx6h9HP3piy1", "bSOL",
        colorAccent = Color(0xFFFFA94D), logoUrl = ICONOS + "53d12a01031e6a967a309bead982697a1b6f97099e8abd02c0f6cb2da31d522c.webp",
        urlApy = "https://stake.solblaze.org/api/v1/apy", apyFallback = 6.0),
    ProtocoloStaking("Helius", "Validador de Helius, 0% comisión", "he1iusmfkpAdwvxLNGV8Y1iSbj4rUy6yMhEA3fotn9A", "hSOL",
        colorAccent = Color(0xFFFF7A59), logoUrl = ICONOS + "fee768d5c21a3a7f13ac6af3fe900ed1a253b25fc5a9f4b93ff97157505a1caa.webp", apyFallback = 6.5)
)

private fun normalizarApy(raw: Double): Double? = when {
    raw.isNaN() || raw <= 0 -> null
    raw < 1.0 -> raw * 100.0
    raw < 40.0 -> raw
    else -> null
}

/**
 * APY de todos los protocolos: primero el promedio histórico de Sanctum (una sola llamada para todos),
 * después la API propia del protocolo si la tiene (APY actual, tiene prioridad). Si nada responde, el estimado fijo.
 */
private suspend fun fetchApys(): Map<String, Double> = withContext(Dispatchers.IO) {
    val resultado = mutableMapOf<String, Double>()
    runCatching {
        val query = PROTOCOLOS_STAKING.joinToString("&") { "lst=${it.mint}" }
        val body = LutiHttpClient.apiClient.newCall(
            Request.Builder().url("https://extra-api.sanctum.so/v1/apy/inception?$query").build()
        ).execute().use { it.body?.string() } ?: return@runCatching
        val apys = JSONObject(body).optJSONObject("apys") ?: return@runCatching
        PROTOCOLOS_STAKING.forEach { p -> normalizarApy(apys.optDouble(p.mint, Double.NaN))?.let { resultado[p.mint] = it } }
    }.onFailure { Log.w("StakingScreen", "Sanctum APY: ${it.message}") }

    PROTOCOLOS_STAKING.filter { it.urlApy != null }.forEach { p ->
        runCatching {
            val body = LutiHttpClient.apiClient.newCall(Request.Builder().url(p.urlApy!!).build())
                .execute().use { it.body?.string() } ?: return@runCatching
            val json = JSONObject(body)
            val raw = listOf("apy", "value", "total").map { json.optDouble(it, Double.NaN) }.firstOrNull { !it.isNaN() }
            raw?.let { normalizarApy(it) }?.let { resultado[p.mint] = it }
        }.onFailure { Log.w("StakingScreen", "APY ${p.nombre}: ${it.message}") }
    }
    resultado
}

/** Ganancia estimada con capitalización mensual. */
private fun gananciaEstimada(monto: Double, apyPct: Double, meses: Int): Double {
    if (monto <= 0 || apyPct <= 0) return 0.0
    val tasaMensual = Math.pow(1 + apyPct / 100.0, 1.0 / 12) - 1
    return monto * (Math.pow(1 + tasaMensual, meses.toDouble()) - 1)
}

@Composable
fun StakingScreen(
    viewModel: WalletViewModel,
    direccionActiva: String,
    fraseActiva: String,
    textos: Map<String, String> = emptyMap()
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val tokens by viewModel.tokens.collectAsStateWithLifecycle()
    val saldo by viewModel.saldo.collectAsStateWithLifecycle()
    val precioSolUsd by viewModel.precioUsd.collectAsStateWithLifecycle()
    val fiat = remember { obtenerPrefsSeguras(context).getString("fiat_pref", "ARS") ?: "ARS" }
    val factorFiat = obtenerFactorFiat(fiat)

    val apys = remember { mutableStateMapOf<String, Double>() }
    var cargandoApys by remember { mutableStateOf(true) }
    var protocoloActivo by remember { mutableStateOf<ProtocoloStaking?>(null) }
    var modoDialog by remember { mutableStateOf("stakear") }
    var pestana by remember { mutableStateOf(0) }       // 0 = opciones, 1 = mis posiciones
    var expandido by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        apys.putAll(fetchApys())
        cargandoApys = false
    }
    fun apyDe(p: ProtocoloStaking) = apys[p.mint] ?: p.apyFallback

    val tokensPorProtocolo = remember(tokens) {
        PROTOCOLOS_STAKING.associateWith { p -> tokens.firstOrNull { it.mintAddress == p.mint } }
    }
    // Posición que vale la pena mostrar (≥ $0.50: menos no cubre el gas de salir)
    fun tieneStake(t: Token?) = (t?.balance ?: 0.0) > 0.001 && (t?.valorUsd ?: 0.0) >= 0.50
    val posiciones = PROTOCOLOS_STAKING.filter { tieneStake(tokensPorProtocolo[it]) }
    val totalStakeadoUsd = posiciones.sumOf { tokensPorProtocolo[it]?.valorUsd ?: 0.0 }
    val gananciaAnualUsd = posiciones.sumOf { (tokensPorProtocolo[it]?.valorUsd ?: 0.0) * apyDe(it) / 100.0 }
    val ordenados = PROTOCOLOS_STAKING.sortedByDescending { apyDe(it) }
    val mejor = ordenados.first()

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp)
    ) {
        item {
            TituloSeccion(textos["staking"] ?: "STAKING LÍQUIDO")
            Text("Tus SOL generan rendimiento y los retirás cuando quieras", fontSize = 13.sp, color = LutiColors.TextoSec)
        }

        // ── Resumen ──
        item {
            GlassCard(Modifier.fillMaxWidth(), glow = LutiColors.Verde, padding = 20.dp) {
                if (totalStakeadoUsd > 0.01) {
                    Text("TOTAL EN STAKING", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Text(
                        "${formatearPrecioFiat(totalStakeadoUsd * factorFiat)} $fiat",
                        color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold
                    )
                    Text("≈ u$ ${totalStakeadoUsd.format(2)} en ${posiciones.size} protocolo(s)", color = LutiColors.TextoSec, fontSize = 12.sp)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DatoResumen("Por mes", "+${formatearPrecioFiat(gananciaAnualUsd / 12 * factorFiat)}", Modifier.weight(1f))
                        DatoResumen("Por año", "+${formatearPrecioFiat(gananciaAnualUsd * factorFiat)}", Modifier.weight(1f))
                        DatoResumen("APY prom.", "${"%.2f".format(if (totalStakeadoUsd > 0) gananciaAnualUsd / totalStakeadoUsd * 100 else 0.0)}%", Modifier.weight(1f))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(46.dp).background(LutiColors.Verde.copy(0.15f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Savings, null, tint = LutiColors.Verde, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Todavía no tenés SOL en staking", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "Hasta ${"%.2f".format(apyDe(mejor))}% anual con ${mejor.nombre}",
                                color = LutiColors.Verde, fontSize = 12.sp, fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // ── Calculadora ──
        item { CalculadoraRendimiento(saldoSol = saldo, precioSolUsd = precioSolUsd, factorFiat = factorFiat, fiat = fiat, apy = apyDe(mejor), nombreMejor = mejor.nombre) }

        // ── Pestañas ──
        item {
            Row(
                Modifier.fillMaxWidth().flotante(RoundedCornerShape(16.dp), elevation = 6.dp).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("Opciones (${PROTOCOLOS_STAKING.size})", "Mis posiciones (${posiciones.size})").forEachIndexed { i, txt ->
                    val sel = i == pestana
                    Box(
                        Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(12.dp))
                            .then(if (sel) Modifier.background(LutiColors.Acento) else Modifier)
                            .clickable { pestana = i },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(txt, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (sel) Color(0xFF05060B) else LutiColors.TextoSec)
                    }
                }
            }
            if (cargandoApys) {
                LinearProgressIndicator(
                    Modifier.fillMaxWidth().padding(top = 6.dp).height(2.dp).clip(RoundedCornerShape(2.dp)),
                    color = LutiColors.Verde, trackColor = Color.Transparent
                )
            }
        }

        val lista = if (pestana == 0) ordenados else ordenados.filter { it in posiciones }
        if (lista.isEmpty()) {
            item {
                Text(
                    "No tenés posiciones abiertas. Elegí una opción y stakeá tus SOL.",
                    color = LutiColors.TextoSec, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().padding(24.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        items(lista, key = { it.mint }) { protocolo ->
            ProtocoloCard(
                protocolo = protocolo,
                apy = apyDe(protocolo),
                esMejor = protocolo == mejor && !cargandoApys,
                tokenStakeado = tokensPorProtocolo[protocolo]?.takeIf { tieneStake(it) },
                saldoSol = saldo,
                precioSolUsd = precioSolUsd,
                factorFiat = factorFiat,
                fiat = fiat,
                expandido = expandido == protocolo.mint,
                onClick = { expandido = if (expandido == protocolo.mint) null else protocolo.mint },
                onStakear = { protocoloActivo = protocolo; modoDialog = "stakear" },
                onDesestakear = { protocoloActivo = protocolo; modoDialog = "desestakear" }
            )
        }

        // ── Cómo funciona ──
        item {
            Spacer(Modifier.height(4.dp))
            GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                Text("CÓMO FUNCIONA", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.height(10.dp))
                PasoInfo(Icons.Rounded.SwapHoriz, "Cambiás SOL por un token de staking (JitoSOL, mSOL…) al precio de mercado.")
                PasoInfo(Icons.Rounded.TrendingUp, "Ese token se revaloriza frente al SOL con cada época (~2 días) gracias a las recompensas.")
                PasoInfo(Icons.Rounded.Bolt, "Para retirar, lo volvés a cambiar por SOL al instante. No hay período de bloqueo.")
                PasoInfo(Icons.Rounded.Info, "Los APY son estimados (promedio histórico) y pueden variar. El valor en dólares sigue al precio del SOL.")
            }
        }
    }

    if (protocoloActivo != null) {
        StakingDialog(
            protocolo = protocoloActivo!!,
            modo = modoDialog,
            saldoSol = saldo,
            precioSolUsd = precioSolUsd,
            tokenStakeado = tokensPorProtocolo[protocoloActivo!!],
            fraseActiva = fraseActiva,
            direccionActiva = direccionActiva,
            apy = apyDe(protocoloActivo!!),
            tokens = tokens,
            onDismiss = { protocoloActivo = null },
            onExito = {
                protocoloActivo = null
                viewModel.refreshTokens(direccionActiva)
            }
        )
    }
}

@Composable
private fun DatoResumen(etiqueta: String, valor: String, modifier: Modifier) {
    Column(modifier.background(Color.White.copy(0.05f), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text(etiqueta, color = LutiColors.TextoSec, fontSize = 10.sp)
        Text(valor, color = LutiColors.Verde, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun PasoInfo(icono: androidx.compose.ui.graphics.vector.ImageVector, texto: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Icon(icono, null, tint = LutiColors.Cyan, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(texto, color = Color.White.copy(0.8f), fontSize = 12.sp)
    }
}

/** Simulador: cuánto ganarías stakeando X SOL durante un plazo, con el mejor APY disponible. */
@Composable
private fun CalculadoraRendimiento(saldoSol: Double, precioSolUsd: Double, factorFiat: Double, fiat: String, apy: Double, nombreMejor: String) {
    var input by remember { mutableStateOf("") }
    var meses by remember { mutableStateOf(12) }
    val monto = input.replace(',', '.').toDoubleOrNull() ?: saldoSol.coerceAtLeast(0.0).takeIf { input.isEmpty() && it > 0 } ?: 0.0
    val ganancia = gananciaEstimada(monto, apy, meses)

    GlassCard(Modifier.fillMaxWidth(), glow = LutiColors.Cyan, padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Calculate, null, tint = LutiColors.Cyan, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("CALCULADORA DE RENDIMIENTO", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.text.BasicTextField(
                value = input,
                onValueChange = { v -> if (v.length <= 12 && v.all { it.isDigit() || it == '.' || it == ',' }) input = v },
                textStyle = TextStyle(color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(LutiColors.Cyan),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (input.isEmpty()) Text(if (saldoSol > 0) formatearCantidad(saldoSol) else "0", color = LutiColors.TextoSec, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    inner()
                }
            )
            Text("SOL", color = LutiColors.TextoSec, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1 to "1 mes", 6 to "6 meses", 12 to "1 año", 36 to "3 años").forEach { (m, etq) ->
                val sel = m == meses
                Box(
                    Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) LutiColors.Cyan.copy(0.18f) else Color.White.copy(0.05f))
                        .clickable { meses = m },
                    contentAlignment = Alignment.Center
                ) { Text(etq, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (sel) LutiColors.Cyan else LutiColors.TextoSec) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("Ganarías aprox.", color = LutiColors.TextoSec, fontSize = 11.sp)
                Text("+${formatearCantidad(ganancia)} SOL", color = LutiColors.Verde, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (precioSolUsd > 0) {
                Text("≈ ${formatearPrecioFiat(ganancia * precioSolUsd * factorFiat)} $fiat", color = LutiColors.Verde.copy(0.8f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text("Con $nombreMejor al ${"%.2f".format(apy)}% anual, reinvirtiendo. A precio de SOL actual.", color = LutiColors.TextoSec, fontSize = 10.sp)
    }
}

@Composable
private fun ProtocoloCard(
    protocolo: ProtocoloStaking,
    apy: Double,
    esMejor: Boolean,
    tokenStakeado: Token?,
    saldoSol: Double,
    precioSolUsd: Double,
    factorFiat: Double,
    fiat: String,
    expandido: Boolean,
    onClick: () -> Unit,
    onStakear: () -> Unit,
    onDesestakear: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth()
            .flotante(RoundedCornerShape(22.dp), elevation = if (expandido) 20.dp else 10.dp, glow = if (expandido || tokenStakeado != null) protocolo.colorAccent else LutiColors.Violeta)
            .clickable(onClick = onClick)
            .animateContentSize()
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ImagenToken(symbol = protocolo.symbol, mintAddress = protocolo.mint, logoUrl = protocolo.logoUrl, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(protocolo.nombre, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    val etiqueta = if (esMejor) "MEJOR APY" else protocolo.destacado?.uppercase()
                    if (etiqueta != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            etiqueta, fontSize = 8.sp, fontWeight = FontWeight.Black, color = Color(0xFF05060B),
                            modifier = Modifier.background(if (esMejor) LutiColors.Verde else protocolo.colorAccent, RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    if (tokenStakeado != null) "${formatearCantidad(tokenStakeado.balance)} ${protocolo.symbol} · en staking"
                    else protocolo.symbol,
                    color = if (tokenStakeado != null) protocolo.colorAccent else LutiColors.TextoSec, fontSize = 11.sp, maxLines = 1
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${"%.2f".format(apy)}%", color = LutiColors.Verde, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                Text("APY", color = LutiColors.TextoSec, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (expandido) {
            Spacer(Modifier.height(10.dp))
            Text(protocolo.subtitulo, color = Color.White.copy(0.75f), fontSize = 12.sp)
            if (tokenStakeado != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().background(protocolo.colorAccent.copy(0.08f), RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Tu posición", color = LutiColors.TextoSec, fontSize = 10.sp)
                        Text("${formatearPrecioFiat(tokenStakeado.valorUsd * factorFiat)} $fiat", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Gana por año", color = LutiColors.TextoSec, fontSize = 10.sp)
                        Text("+${formatearPrecioFiat(tokenStakeado.valorUsd * apy / 100 * factorFiat)} $fiat", color = LutiColors.Verde, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            } else if (saldoSol > 0.01 && precioSolUsd > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Con tus ${formatearCantidad(saldoSol)} SOL ganarías ≈ +${formatearCantidad(saldoSol * apy / 100)} SOL por año",
                    color = LutiColors.Verde.copy(0.85f), fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tokenStakeado != null) {
                    BotonGlass("Retirar", onDesestakear, Modifier.weight(1f), icono = Icons.Rounded.ArrowDownward, alto = 46.dp)
                }
                BotonAcento(
                    if (tokenStakeado != null) "Stakear más" else "Stakear SOL", onStakear, Modifier.weight(1f),
                    icono = Icons.Rounded.ArrowUpward, alto = 46.dp, enabled = saldoSol > 0.011
                )
            }
            if (saldoSol <= 0.011) {
                Text("Necesitás al menos 0.011 SOL (0.01 queda para el gas)", color = LutiColors.TextoSec, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun StakingDialog(
    protocolo: ProtocoloStaking,
    modo: String,
    saldoSol: Double,
    precioSolUsd: Double,
    tokenStakeado: Token?,
    fraseActiva: String,
    direccionActiva: String,
    apy: Double,
    tokens: List<Token>,
    onDismiss: () -> Unit,
    onExito: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val stakearMode = modo == "stakear"

    val solMint = "So11111111111111111111111111111111111111112"
    val mintOrigen = if (stakearMode) solMint else protocolo.mint
    val mintDestino = if (stakearMode) protocolo.mint else solMint
    // Al stakear se reservan 0.01 SOL para el gas (antes MAX usaba todo y la transacción fallaba)
    val balanceDisponible = if (stakearMode) (saldoSol - 0.01).coerceAtLeast(0.0) else (tokenStakeado?.balance ?: 0.0)
    val symbolOrigen = if (stakearMode) "SOL" else protocolo.symbol
    val symbolDestino = if (stakearMode) protocolo.symbol else "SOL"
    val decimalesOrigen = if (stakearMode) 9 else protocolo.decimals

    var monto by remember { mutableStateOf("") }
    var procesando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var estimacionSalida by remember { mutableStateOf<String?>(null) }

    // Actualizar estimación al cambiar el monto
    LaunchedEffect(monto) {
        val cantidad = monto.toDoubleOrNull() ?: run { estimacionSalida = null; return@LaunchedEffect }
        if (cantidad <= 0) { estimacionSalida = null; return@LaunchedEffect }
        try {
            val lamports = (cantidad * Math.pow(10.0, decimalesOrigen.toDouble())).toLong()
            val quote = withContext(Dispatchers.IO) {
                JupiterManager.obtenerCotizacion(mintOrigen, mintDestino, lamports)
            }
            if (quote != null) {
                val outRaw = quote.optLong("outAmount", 0L)
                val decimalesDestino = if (stakearMode) protocolo.decimals else 9
                val salida = outRaw / Math.pow(10.0, decimalesDestino.toDouble())
                estimacionSalida = "Recibirás ≈ ${"%.4f".format(salida)} $symbolDestino"
            } else {
                estimacionSalida = null
            }
        } catch (e: Exception) {
            estimacionSalida = null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!procesando) onDismiss() },
        containerColor = LutiColors.Dialogo,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImagenToken(
                    symbol = protocolo.symbol,
                    mintAddress = protocolo.mint,
                    logoUrl = protocolo.logoUrl,
                    size = 28.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (stakearMode) "Stakear con ${protocolo.nombre}"
                    else "Retirar de ${protocolo.nombre}",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                // Chip de APY (solo al stakear)
                if (stakearMode) {
                    Surface(
                        color = LutiColors.Verde.copy(0.1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.TrendingUp, null, tint = LutiColors.Verde, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "APY estimado: ${"%.1f".format(apy)}%  •  Retiro instantáneo",
                                color = LutiColors.Verde,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Text(
                    "Disponible: ${"%.4f".format(balanceDisponible)} $symbolOrigen",
                    color = LutiColors.TextoSec, fontSize = 12.sp
                )

                OutlinedTextField(
                    value = monto,
                    onValueChange = {
                        if (it.matches(Regex("^\\d*\\.?\\d*$"))) {
                            monto = it; error = null
                        }
                    },
                    label = { Text("Cantidad de $symbolOrigen") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    singleLine = true,
                    trailingIcon = {
                        TextButton(onClick = { monto = java.math.BigDecimal(balanceDisponible).setScale(4, java.math.RoundingMode.DOWN).toPlainString() }) {
                            Text("MAX", color = protocolo.colorAccent, fontSize = 11.sp)
                        }
                    },
                    colors = lutiTextFieldColors(protocolo.colorAccent)
                )

                // Estimación de salida
                if (estimacionSalida != null) {
                    Surface(
                        color = protocolo.colorAccent.copy(0.1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Text(
                                estimacionSalida!!,
                                color = protocolo.colorAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val cantidadSol = monto.toDoubleOrNull() ?: 0.0
                            if (stakearMode && cantidadSol > 0 && precioSolUsd > 0) {
                                Text(
                                    "≈ u$ ${"%.2f".format(cantidadSol * precioSolUsd)} — mismo valor en USD",
                                    color = protocolo.colorAccent.copy(0.7f),
                                    fontSize = 10.sp
                                )
                                Text(
                                    "El ${protocolo.symbol} vale más que 1 SOL porque acumula el APY",
                                    color = LutiColors.TextoSec,
                                    fontSize = 9.sp
                                )
                            }
                        }
                    }
                }


                if (stakearMode && precioSolUsd > 0) {
                    val cantidad = monto.toDoubleOrNull() ?: 0.0
                    if (cantidad > 0 && apy > 0) {
                        val rendUsd = cantidad * precioSolUsd * apy / 100.0
                        Text(
                            "Rendimiento anual ≈ u$ ${"%.2f".format(rendUsd)}",
                            color = LutiColors.Verde,
                            fontSize = 11.sp
                        )
                    }
                }

                if (error != null) {
                    Text(error!!, color = Color.Red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cantidad = monto.toDoubleOrNull()
                    when {
                        cantidad == null || cantidad <= 0 -> error = "Ingresá un monto válido"
                        cantidad > balanceDisponible -> error = "Saldo insuficiente"
                        else -> {
                            scope.launch {
                                procesando = true
                                error = null
                                try {
                                    val lamports = (cantidad * Math.pow(10.0, decimalesOrigen.toDouble())).toLong()

                                    // Cotización
                                    val cotizacion = withContext(Dispatchers.IO) {
                                        JupiterManager.obtenerCotizacion(mintOrigen, mintDestino, lamports)
                                    }
                                    if (cotizacion == null) {
                                        error = "No se pudo obtener cotización. Intentá con menos monto."
                                        return@launch
                                    }

                                    // Ejecutar swap primero — comisión solo si tiene éxito
                                    val txId = withContext(Dispatchers.IO) {
                                        JupiterManager.ejecutarSwap(fraseActiva, direccionActiva, cotizacion)
                                    }

                                    if (txId != null) {
                                        // Swap exitoso — cobrar comisión
                                        val precioToken = if (stakearMode) (precioSolUsd.takeIf { it > 0 } ?: 1.0) else (tokenStakeado?.precioUsd ?: 0.0)
                                        val precioSol = tokens.firstOrNull { it.esSOL }?.precioUsd ?: precioSolUsd
                                        if (precioToken > 0 && precioSol > 0) {
                                            val comisionSol = (cantidad * precioToken * comisionPara(TipoOperacion.SWAP, tokens)) / precioSol
                                            if (comisionSol >= 0.000001) {
                                                withContext(Dispatchers.IO) {
                                                    com.app.lutiwallet.SolanaManager.sendSolReal(
                                                        fraseActiva, DIRECCION_TESORERIA, comisionSol
                                                    )
                                                }
                                            }
                                        }
                                        // Guardar en historial
                                        val now = Calendar.getInstance().time
                                        val nuevaTx = Transaccion(
                                            tipo = if (stakearMode) "Staking" else "Unstaking",
                                            monto = "${"%.4f".format(cantidad)} $symbolOrigen",
                                            fecha = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(now),
                                            hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now),
                                            esEnvio = true,
                                            de = direccionActiva,
                                            para = protocolo.nombre,
                                            estado = "Éxito",
                                            direccionOwner = direccionActiva
                                        )
                                        agregarTransaccionFirebase(nuevaTx)
                                        onExito()
                                    } else {
                                        error = "Error al ejecutar. Revisá tu saldo de SOL para gas."
                                    }
                                } catch (e: Exception) {
                                    error = "Error: ${e.localizedMessage}"
                                } finally {
                                    procesando = false
                                }
                            }
                        }
                    }
                },
                enabled = !procesando,
                colors = ButtonDefaults.buttonColors(containerColor = protocolo.colorAccent),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (procesando) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.Black,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (procesando) "Procesando..."
                    else if (stakearMode) "STAKEAR" else "RETIRAR",
                    color = Color.Black,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { if (!procesando) onDismiss() }) {
                Text("CANCELAR", color = LutiColors.TextoSec)
            }
        }
    )
}
