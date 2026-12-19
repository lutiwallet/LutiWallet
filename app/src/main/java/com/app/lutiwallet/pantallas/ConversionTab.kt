package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.modelo.TOKENS_POPULARES
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.utils.ImagenToken
import com.app.lutiwallet.utils.MONEDAS_FIAT
import com.app.lutiwallet.utils.TipoCambio
import com.app.lutiwallet.utils.formatearCantidad
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import kotlinx.coroutines.launch
import java.util.Locale

private val NOMBRES_FIAT = mapOf(
    "USD" to ("🇺🇸" to "Dólar estadounidense"), "ARS" to ("🇦🇷" to "Peso argentino"),
    "BRL" to ("🇧🇷" to "Real brasileño"), "PYG" to ("🇵🇾" to "Guaraní"), "EUR" to ("🇪🇺" to "Euro"),
    "CNY" to ("🇨🇳" to "Yuan"), "INR" to ("🇮🇳" to "Rupia india"), "AED" to ("🇦🇪" to "Dírham"),
    "GBP" to ("🇬🇧" to "Libra esterlina"), "MXN" to ("🇲🇽" to "Peso mexicano")
)

/** Algo convertible: un token (precio en USD) o una moneda fiat (tipo de cambio en vivo). */
private data class Unidad(val codigo: String, val nombre: String, val token: Token? = null) {
    val esFiat get() = token == null
    /** Cuántos USD vale 1 unidad. */
    fun valorUsd(): Double = token?.let { if (it.symbol in setOf("USDC", "USDT")) 1.0 else it.precioUsd }
        ?: (1.0 / TipoCambio.factor(codigo))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversionTab(
    saldoSol: Double,
    precioSolUsd: Double,
    textos: Map<String, String> = emptyMap(),
    tokens: List<Token> = emptyList()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fiatPref = remember { obtenerPrefsSeguras(context).getString("fiat_pref", "ARS") ?: "ARS" }
    var actualizando by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        actualizando = true
        runCatching { TipoCambio.actualizar() }
        actualizando = false
    }

    // Cripto: SOL (siempre), stablecoins y tus tokens con precio
    val unidadesCripto = remember(tokens, precioSolUsd) {
        val sol = (tokens.firstOrNull { it.esSOL } ?: TOKENS_POPULARES.first { it.esSOL })
            .let { if (it.precioUsd <= 0) it.copy(precioUsd = precioSolUsd, balance = saldoSol) else it }
        val estables = TOKENS_POPULARES.filter { it.symbol in setOf("USDC", "USDT") }
            .map { p -> tokens.firstOrNull { it.mintAddress == p.mintAddress } ?: p }
        val propios = tokens.filter { !it.esSOL && it.precioUsd > 0 }
        (listOf(sol) + estables + propios).distinctBy { it.mintAddress }.map { Unidad(it.symbol, it.name, it) }
    }
    val unidadesFiat = remember { MONEDAS_FIAT.map { Unidad(it, NOMBRES_FIAT[it]?.second ?: it) } }

    var desde by remember(unidadesCripto) { mutableStateOf(unidadesCripto.first()) }
    var hacia by remember { mutableStateOf(unidadesFiat.firstOrNull { it.codigo == fiatPref } ?: unidadesFiat.first()) }
    var input by remember { mutableStateOf("1") }
    var eligiendo by remember { mutableStateOf<Int?>(null) }  // 0 = desde, 1 = hacia
    var giro by remember { mutableStateOf(0f) }
    val rotacion by animateFloatAsState(giro, label = "giro")

    val monto = input.replace(',', '.').toDoubleOrNull() ?: 0.0
    fun convertir(cant: Double, de: Unidad, a: Unidad): Double {
        val vd = de.valorUsd(); val va = a.valorUsd()
        return if (vd > 0 && va > 0) cant * vd / va else 0.0
    }
    val resultado = convertir(monto, desde, hacia)
    val tasa = convertir(1.0, desde, hacia)
    val sinPrecio = desde.valorUsd() <= 0 || hacia.valorUsd() <= 0

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                TituloSeccion(textos["conversor"] ?: "CONVERSOR")
                Text(
                    TipoCambio.textoActualizado() +
                        if (TipoCambio.arsEsCripto && (desde.codigo == "ARS" || hacia.codigo == "ARS")) " · ARS = dólar cripto" else "",
                    color = LutiColors.TextoSec, fontSize = 11.sp
                )
            }
            BotonCircular(onClick = {
                if (!actualizando) scope.launch {
                    actualizando = true
                    runCatching { TipoCambio.actualizar(forzar = true) }
                    actualizando = false
                }
            }) {
                if (actualizando) CircularProgressIndicator(Modifier.size(18.dp), color = LutiColors.Cyan, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.Refresh, "Actualizar", tint = LutiColors.Cyan, modifier = Modifier.size(20.dp))
            }
        }

        Spacer(Modifier.height(16.dp))

        // ── Tarjeta principal: De → A ──
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // DE (editable)
                Column(Modifier.fillMaxWidth().flotante(RoundedCornerShape(22.dp), elevation = 14.dp, glow = LutiColors.Cyan).padding(18.dp)) {
                    Text("CONVERTIR", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = input,
                            onValueChange = { v -> if (v.length <= 18 && v.all { it.isDigit() || it == '.' || it == ',' } && v.count { it == '.' || it == ',' } <= 1) input = v },
                            textStyle = TextStyle(color = Color.White, fontSize = tamanoNumero(input.length), fontWeight = FontWeight.ExtraBold),
                            cursorBrush = SolidColor(LutiColors.Cyan),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            decorationBox = { inner ->
                                if (input.isEmpty()) Text("0", color = LutiColors.TextoSec, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                                inner()
                            }
                        )
                        PildoraUnidad(desde) { eligiendo = 0 }
                    }
                    // Montos rápidos
                    val saldo = desde.token?.balance ?: 0.0
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val rapidos: List<Pair<String, String>> = if (saldo > 0) listOf(
                            "25%" to fmtInput(saldo * 0.25), "50%" to fmtInput(saldo * 0.5), "Mi saldo" to fmtInput(saldo)
                        ) else if (desde.esFiat) listOf("1.000" to "1000", "10.000" to "10000", "100.000" to "100000")
                        else listOf("1" to "1", "10" to "10", "100" to "100")
                        rapidos.forEach { (etq, valor) ->
                            Text(
                                etq, color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(LutiColors.Cyan.copy(0.1f))
                                    .clickable { input = valor }.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                // Botón invertir: en el flujo, superpuesto solo al borde de las tarjetas
                Box(
                    Modifier.zIndex(1f).padding(vertical = 4.dp).size(44.dp)
                        .flotante(CircleShape, elevation = 16.dp, glow = LutiColors.Violeta, fondo = LutiColors.Dialogo)
                        .clickable {
                            val t = desde; desde = hacia; hacia = t
                            if (!sinPrecio && resultado > 0) input = fmtInput(resultado)
                            giro += 180f
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.SwapVert, "Invertir", tint = LutiColors.Cyan, modifier = Modifier.size(24.dp).rotate(rotacion))
                }
                // A (resultado)
                Column(Modifier.fillMaxWidth().flotante(RoundedCornerShape(22.dp), elevation = 10.dp).padding(18.dp)) {
                    Text("RECIBÍS", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val textoResultado = if (sinPrecio) "—" else fmtMonto(resultado, hacia)
                        SelectionContainer(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                textoResultado, color = Color.White, fontSize = tamanoNumero(textoResultado.length),
                                fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                            )
                        }
                        PildoraUnidad(hacia) { eligiendo = 1 }
                    }
                }
            }

        Spacer(Modifier.height(10.dp))
        Text(
            if (sinPrecio) "Sin precio disponible para ${if (desde.valorUsd() <= 0) desde.codigo else hacia.codigo}"
            else "1 ${desde.codigo} = ${fmtMonto(tasa, hacia)} ${hacia.codigo}",
            color = LutiColors.TextoSec, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
        )

        // ── Mismo monto en otras monedas ──
        if (!sinPrecio && monto > 0) {
            Spacer(Modifier.height(20.dp))
            TituloSeccion("${fmtInput(monto)} ${desde.codigo} en otras monedas")
            Spacer(Modifier.height(8.dp))
            val otras = (unidadesFiat + unidadesCripto.take(1))
                .filter { it.codigo != desde.codigo && it.codigo != hacia.codigo && it.valorUsd() > 0 }
            GlassCard(Modifier.fillMaxWidth(), padding = 6.dp) {
                otras.forEach { u ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { hacia = u }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(NOMBRES_FIAT[u.codigo]?.first ?: "◎", fontSize = 16.sp)
                        Spacer(Modifier.width(10.dp))
                        Text(u.codigo, color = LutiColors.TextoSec, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text(fmtMonto(convertir(monto, desde, u), u), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    // ── Selector de moneda ──
    if (eligiendo != null) {
        ModalBottomSheet(
            onDismissRequest = { eligiendo = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = LutiColors.Dialogo
        ) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
                item { TituloSeccion("Cripto", Modifier.padding(horizontal = 4.dp)) }
                items(unidadesCripto, key = { "c" + it.codigo + it.token?.mintAddress }) { u ->
                    FilaUnidad(u) { if (eligiendo == 0) desde = u else hacia = u; eligiendo = null }
                }
                item { Spacer(Modifier.height(10.dp)); TituloSeccion("Monedas", Modifier.padding(horizontal = 4.dp)) }
                items(unidadesFiat, key = { "f" + it.codigo }) { u ->
                    FilaUnidad(u) { if (eligiendo == 0) desde = u else hacia = u; eligiendo = null }
                }
            }
        }
    }
}

@Composable
private fun PildoraUnidad(u: Unidad, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(0.08f)).clickable(onClick = onClick)
            .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconoUnidad(u, 24)
        Spacer(Modifier.width(6.dp))
        Text(u.codigo, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Icon(Icons.Rounded.KeyboardArrowDown, null, tint = LutiColors.TextoSec, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun IconoUnidad(u: Unidad, tam: Int) {
    val t = u.token
    if (t != null) {
        ImagenToken(symbol = t.symbol, mintAddress = t.mintAddress, logoUrl = t.logoUrl, size = tam.dp)
    } else {
        Box(Modifier.size(tam.dp), contentAlignment = Alignment.Center) {
            Text(NOMBRES_FIAT[u.codigo]?.first ?: u.codigo.take(1), fontSize = (tam * 0.7f).sp)
        }
    }
}

@Composable
private fun FilaUnidad(u: Unidad, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconoUnidad(u, 32)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(u.codigo, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(
                if (u.codigo == "ARS" && TipoCambio.arsEsCripto) "${u.nombre} (dólar cripto)" else u.nombre,
                color = LutiColors.TextoSec, fontSize = 11.sp, maxLines = 1
            )
        }
        val t = u.token
        if (t != null && t.balance > 0) {
            Text("${formatearCantidad(t.balance)}", color = LutiColors.TextoSec, fontSize = 12.sp)
        } else if (u.esFiat && u.codigo != "USD") {
            Text("1 USD = ${fmtMonto(TipoCambio.factor(u.codigo), u)}", color = LutiColors.TextoSec, fontSize = 11.sp)
        }
    }
}

/** Achica la fuente a medida que el número se alarga, para que nunca se pise con el selector. */
private fun tamanoNumero(largo: Int) = when {
    largo <= 8 -> 30.sp
    largo <= 11 -> 25.sp
    largo <= 14 -> 20.sp
    else -> 16.sp
}

/** Formato de resultado: fiat con 2 decimales y miles; cripto con decimales según tamaño. */
private fun fmtMonto(v: Double, u: Unidad): String = when {
    v == 0.0 -> "0"
    u.esFiat || v >= 1000 -> if (v >= 0.01) String.format(Locale.US, "%,.2f", v) else String.format(Locale.US, "%.6f", v)
    v >= 1 -> String.format(Locale.US, "%,.4f", v)
    v >= 0.0001 -> String.format(Locale.US, "%.6f", v)
    else -> String.format(Locale.US, "%.10f", v).trimEnd('0')
}

/** Número para poner en el campo editable (sin separador de miles). */
private fun fmtInput(v: Double): String {
    val s = if (v >= 1) String.format(Locale.US, "%.4f", v) else String.format(Locale.US, "%.8f", v)
    return s.trimEnd('0').trimEnd('.')
}
