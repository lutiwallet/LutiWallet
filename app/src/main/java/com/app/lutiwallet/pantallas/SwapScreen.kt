package com.app.lutiwallet.pantallas

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import com.app.lutiwallet.SolanaManager
import com.app.lutiwallet.modelo.TOKENS_POPULARES
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.modelo.Transaccion
import com.app.lutiwallet.modelo.agregarTransaccionFirebase
import com.app.lutiwallet.modelo.guardarHistorialEnDisco
import com.app.lutiwallet.ui.theme.*
import com.app.lutiwallet.utils.*
import com.app.lutiwallet.viewmodel.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

/** SOL que se reserva al usar MAX para pagar red, rent de cuentas nuevas y la comisión. */
private const val RESERVA_SOL_SWAP = 0.01

@Composable
fun SwapScreen(
    viewModel: WalletViewModel,
    tokenDestino: Token,
    tokens: List<Token>,
    fraseActiva: String,
    direccionActiva: String,
    historialTotal: MutableList<Transaccion>,
    onDismiss: () -> Unit,
    onSwapExitoso: () -> Unit,
    /** true = vender tokenDestino (pasa a ser el origen); false = comprarlo. */
    vender: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // El token pasado es el que el usuario quiere RECIBIR (destino/HACIA)
    // DESDE siempre arranca en SOL; si tocaron SOL, el destino es el primer token disponible
    val solEnWallet = tokens.firstOrNull { it.esSOL } ?: TOKENS_POPULARES.first { it.esSOL }
    val usdc = TOKENS_POPULARES.firstOrNull { it.symbol == "USDC" } ?: TOKENS_POPULARES.first { !it.esSOL }
    val tokenEnWallet = tokens.firstOrNull { it.mintAddress == tokenDestino.mintAddress } ?: tokenDestino
    val otroConSaldo = tokens.firstOrNull { !it.esSOL && it.balance > 0 }
    val (origenInicial, destinoInicial) = remember {
        when {
            // Vender: el token es el origen; se recibe SOL (o USDC si se vende SOL)
            vender -> tokenEnWallet to (if (tokenDestino.esSOL) (tokens.firstOrNull { it.mintAddress == usdc.mintAddress } ?: usdc) else solEnWallet)
            // Comprar SOL: se paga con otro token que tengas
            tokenDestino.esSOL && otroConSaldo != null -> otroConSaldo to solEnWallet
            tokenDestino.esSOL -> solEnWallet to (tokens.firstOrNull { !it.esSOL } ?: usdc)
            // Comprar cualquier otro: se paga con SOL
            else -> solEnWallet to tokenDestino
        }
    }
    var tokenOrigen by remember { mutableStateOf(origenInicial) }
    var tokenDestinoActual by remember { mutableStateOf(destinoInicial) }
    var montoInput by remember { mutableStateOf("") }
    var cotizacion by remember { mutableStateOf<JSONObject?>(null) }
    var montoSalida by remember { mutableStateOf<Double?>(null) }
    var cargandoCotizacion by remember { mutableStateOf(false) }
    var ejecutandoSwap by remember { mutableStateOf(false) }
    var errorMsj by remember { mutableStateOf<String?>(null) }
    var expandirOrigen by remember { mutableStateOf(false) }
    var expandirDestino by remember { mutableStateOf(false) }
    var paso by remember { mutableStateOf(1) }
    var giro by remember { mutableStateOf(0f) }
    val rotacion by animateFloatAsState(giro, label = "giro")

    // Destinos posibles: lo que tenés + populares (incluye $LWT) + el token elegido, sin repetir
    val destinosPosibles = remember(tokens, tokenDestino) {
        (tokens + listOf(tokenDestino) + TOKENS_POPULARES).distinctBy { it.mintAddress }
    }

    val montoNum = montoInput.toDoubleOrNull() ?: 0.0
    val precioSol = tokens.firstOrNull { it.esSOL }?.precioUsd ?: 0.0
    val porcentajeComision = comisionPara(TipoOperacion.SWAP, tokens)
    val comisionLutiSol = if (tokenOrigen.esSOL) montoNum * porcentajeComision else {
        val valorUsdEnvio = montoNum * tokenOrigen.precioUsd
        if (precioSol > 0) valorUsdEnvio * porcentajeComision / precioSol else 0.0
    }
    val gasFee = 0.000005
    val totalComisionSol = comisionLutiSol + gasFee

    // Datos de la ruta Ultra
    val rutaLabel = cotizacion?.optJSONArray("routePlan")?.let { plan ->
        (0 until plan.length()).mapNotNull { plan.optJSONObject(it)?.optJSONObject("swapInfo")?.optString("label") }
            .filter { it.isNotEmpty() }.distinct().joinToString(" → ")
    }.orEmpty()
    val impactoPct = cotizacion?.optString("priceImpactPct")?.toDoubleOrNull()?.let { it * 100 }
        ?.takeIf { it in 0.0..100.0 }
    val feeJupiterBps = cotizacion?.optInt("feeBps", 0) ?: 0

    fun limpiarCotizacion() {
        cotizacion = null
        montoSalida = null
        errorMsj = null
    }

    // Cotización automática con debounce cada vez que cambia el monto o los tokens
    LaunchedEffect(montoInput, tokenOrigen.mintAddress, tokenDestinoActual.mintAddress) {
        val monto = montoInput.toDoubleOrNull()
        if (monto == null || monto <= 0 || tokenOrigen.mintAddress == tokenDestinoActual.mintAddress) {
            cargandoCotizacion = false
            return@LaunchedEffect
        }
        cargandoCotizacion = true
        delay(500)
        val raw = java.math.BigDecimal(montoInput).movePointRight(tokenOrigen.decimals).toLong()
        val quote = JupiterManager.obtenerCotizacion(tokenOrigen.mintAddress, tokenDestinoActual.mintAddress, raw)
        if (quote != null) {
            cotizacion = quote
            montoSalida = quote.optString("outAmount", "0").toDouble() /
                    Math.pow(10.0, tokenDestinoActual.decimals.toDouble())
            errorMsj = null
        } else {
            errorMsj = JupiterManager.ultimoErrorSwap ?: "No se encontró ruta para este swap"
        }
        cargandoCotizacion = false
    }

    Dialog(
        onDismissRequest = { if (!ejecutandoSwap) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        FondoLuti {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BotonCircular(onClick = {
                        if (!ejecutandoSwap) { if (paso == 2) paso = 1 else onDismiss() }
                    }) { Icon(Icons.Rounded.ArrowBack, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            if (paso == 1) "SWAP" else "CONFIRMAR SWAP",
                            fontWeight = FontWeight.Black, fontSize = 22.sp,
                            style = TextStyle(brush = LutiColors.Acento)
                        )
                        Text("Powered by Jupiter Ultra", color = LutiColors.TextoSec, fontSize = 11.sp)
                    }
                }

                if (paso == 1) {
                    // ── DESDE ──
                    GlassCard(glow = LutiColors.Violeta, padding = 18.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("DESDE", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                            Text("Balance: ${formatearCantidad(tokenOrigen.balance)}", color = LutiColors.TextoSec, fontSize = 11.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "MAX", color = LutiColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Black,
                                modifier = Modifier.background(LutiColors.Cyan.copy(0.12f), RoundedCornerShape(8.dp))
                                    .clickable {
                                        val max = if (tokenOrigen.esSOL) (tokenOrigen.balance - RESERVA_SOL_SWAP).coerceAtLeast(0.0)
                                        else tokenOrigen.balance
                                        montoInput = java.math.BigDecimal(max)
                                            .setScale(minOf(tokenOrigen.decimals, 9), java.math.RoundingMode.DOWN)
                                            .stripTrailingZeros().toPlainString()
                                        limpiarCotizacion()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                SelectorToken(tokenOrigen) { if (tokens.size > 1) expandirOrigen = true }
                                DropdownMenu(
                                    expanded = expandirOrigen, onDismissRequest = { expandirOrigen = false },
                                    modifier = Modifier.background(LutiColors.Dialogo)
                                ) {
                                    tokens.filter { it.mintAddress != tokenDestinoActual.mintAddress }.forEach { t ->
                                        ItemMenuToken(t) {
                                            tokenOrigen = t; expandirOrigen = false; limpiarCotizacion()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            BasicTextField(
                                value = montoInput,
                                onValueChange = {
                                    val limpio = it.replace(',', '.')
                                    if (limpio.count { c -> c == '.' } <= 1 && limpio.all { c -> c.isDigit() || c == '.' }) {
                                        montoInput = limpio
                                        limpiarCotizacion()
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                cursorBrush = SolidColor(LutiColors.Cyan),
                                textStyle = TextStyle(
                                    color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.End
                                ),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterEnd) {
                                        if (montoInput.isEmpty()) Text("0.0", color = Color.White.copy(0.25f), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                                        inner()
                                    }
                                }
                            )
                        }
                        if (tokenOrigen.precioUsd > 0 && montoNum > 0) {
                            Text(
                                "≈ u$ ${(montoNum * tokenOrigen.precioUsd).format(2)}",
                                color = LutiColors.TextoSec, fontSize = 12.sp,
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                textAlign = TextAlign.End
                            )
                        }
                    }

                    // ── Invertir ──
                    Box(Modifier.fillMaxWidth().offset(y = (-8).dp).zIndex(1f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier.size(48.dp)
                                .flotante(CircleShape, elevation = 18.dp, glow = LutiColors.Cyan, fondo = LutiColors.Dialogo)
                                .clickable {
                                    val destinoEnWallet = tokens.firstOrNull { it.mintAddress == tokenDestinoActual.mintAddress }
                                    if (destinoEnWallet != null) {
                                        val temp = tokenOrigen
                                        tokenOrigen = destinoEnWallet
                                        tokenDestinoActual = temp
                                        montoInput = ""
                                        limpiarCotizacion()
                                        giro += 180f
                                    } else {
                                        Toast.makeText(context, "No tenés ${tokenDestinoActual.symbol} para vender", Toast.LENGTH_SHORT).show()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.SwapVert, null, tint = LutiColors.Cyan, modifier = Modifier.size(24.dp).rotate(rotacion))
                        }
                    }

                    // ── HACIA ──
                    GlassCard(modifier = Modifier.offset(y = (-16).dp), glow = LutiColors.Cyan, padding = 18.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("HACIA", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                            if (tokenDestinoActual.balance > 0) {
                                Text("Balance: ${formatearCantidad(tokenDestinoActual.balance)}", color = LutiColors.TextoSec, fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box {
                                SelectorToken(tokenDestinoActual) { expandirDestino = true }
                                DropdownMenu(
                                    expanded = expandirDestino, onDismissRequest = { expandirDestino = false },
                                    modifier = Modifier.background(LutiColors.Dialogo)
                                ) {
                                    destinosPosibles.filter { it.mintAddress != tokenOrigen.mintAddress }.forEach { t ->
                                        ItemMenuToken(t) {
                                            tokenDestinoActual = t; expandirDestino = false; limpiarCotizacion()
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                when {
                                    cargandoCotizacion -> CircularProgressIndicator(Modifier.size(24.dp), color = LutiColors.Cyan, strokeWidth = 2.dp)
                                    montoSalida != null -> Text(
                                        formatearCantidad(montoSalida!!), color = LutiColors.Cyan,
                                        fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1
                                    )
                                    else -> Text("0.0", color = Color.White.copy(0.25f), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = montoSalida != null && cotizacion != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            GlassCard(padding = 16.dp) {
                                if (rutaLabel.isNotEmpty()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Route, null, tint = LutiColors.Cyan, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Ruta", color = LutiColors.TextoSec, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        Text(rutaLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.height(8.dp))
                                }
                                val salida = montoSalida
                                if (montoNum > 0 && salida != null && salida > 0) {
                                    FilaDato("Precio", "1 ${tokenDestinoActual.symbol} ≈ ${formatearCantidad(montoNum / salida)} ${tokenOrigen.symbol}")
                                    Spacer(Modifier.height(8.dp))
                                }
                                FilaDato(
                                    "Impacto en precio",
                                    impactoPct?.let { "${"%.2f".format(it)}%" } ?: "—",
                                    if ((impactoPct ?: 0.0) > 5) LutiColors.Ambar else Color.White
                                )
                                Spacer(Modifier.height(8.dp))
                                FilaDato("Slippage", "Auto (Ultra)")
                            }
                            BotonAcento("Continuar", onClick = { paso = 2 }, modifier = Modifier.fillMaxWidth())
                        }
                    }

                    if (errorMsj != null) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            errorMsj!!, color = LutiColors.Rojo, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.fillMaxWidth().background(LutiColors.Rojo.copy(0.1f), RoundedCornerShape(14.dp)).padding(12.dp)
                        )
                    }

                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {

                        GlassCard(glow = LutiColors.Cyan) {
                            Text("RESUMEN", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ImagenToken(tokenOrigen.symbol, tokenOrigen.mintAddress, tokenOrigen.logoUrl, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Enviás", color = LutiColors.TextoSec, fontSize = 11.sp)
                                    Text("$montoInput ${tokenOrigen.symbol}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                            Box(Modifier.padding(start = 17.dp, top = 4.dp, bottom = 4.dp).size(width = 2.dp, height = 18.dp).background(LutiColors.Acento))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ImagenToken(tokenDestinoActual.symbol, tokenDestinoActual.mintAddress, tokenDestinoActual.logoUrl, 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Recibís (aprox)", color = LutiColors.TextoSec, fontSize = 11.sp)
                                    Text(
                                        "${montoSalida?.let { formatearCantidad(it) } ?: "—"} ${tokenDestinoActual.symbol}",
                                        color = LutiColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 16.sp
                                    )
                                }
                            }
                            if (tokenOrigen.precioUsd > 0) {
                                Spacer(Modifier.height(10.dp))
                                FilaDato("Valor aprox", "≈ u$ ${(montoNum * tokenOrigen.precioUsd).format(2)}")
                            }
                        }

                        GlassCard {
                            Text("COMISIONES", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Spacer(Modifier.height(10.dp))
                            FilaDato("Red Solana (gas)", "~0.000005 SOL")
                            Spacer(Modifier.height(8.dp))
                            FilaDato(
                                etiquetaComision(porcentajeComision),
                                if (porcentajeComision > 0) "~${"%.6f".format(comisionLutiSol)} SOL" else "Gratis",
                                if (porcentajeComision > 0) Color.White else LutiColors.Verde
                            )
                            if (feeJupiterBps > 0) {
                                Spacer(Modifier.height(8.dp))
                                FilaDato("Jupiter Ultra", "${feeJupiterBps / 100.0}% (incluido)")
                            }
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider(color = Color.White.copy(0.08f))
                            Spacer(Modifier.height(10.dp))
                            FilaDato("Total comisiones", "~${"%.6f".format(totalComisionSol)} SOL", LutiColors.Cyan, negrita = true)
                        }

                        Spacer(Modifier.height(4.dp))

                        if (ejecutandoSwap) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(color = LutiColors.Cyan, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                                Spacer(Modifier.width(12.dp))
                                Text("Procesando swap...", color = LutiColors.TextoSec, fontSize = 14.sp)
                            }
                        } else {
                            ConfirmacionSlider(
                                onConfirmado = {
                                    val quote = cotizacion ?: return@ConfirmacionSlider
                                    scope.launch {
                                        ejecutandoSwap = true
                                        errorMsj = null
                                        try {
                                            // Ejecutar swap primero — la comisión solo se cobra si tiene éxito
                                            val txId = JupiterManager.ejecutarSwap(
                                                frase = fraseActiva,
                                                direccionWallet = direccionActiva,
                                                cotizacion = quote
                                            )
                                            if (txId != null) {
                                                if (comisionLutiSol >= 0.000001) {
                                                    SolanaManager.sendSolReal(fraseActiva, DIRECCION_TESORERIA, comisionLutiSol)
                                                }
                                                Toast.makeText(context, "¡Swap exitoso!", Toast.LENGTH_LONG).show()
                                                val now = Calendar.getInstance().time
                                                val nuevaTx = Transaccion(
                                                    tipo = "Swap ${tokenOrigen.symbol} → ${tokenDestinoActual.symbol}",
                                                    monto = montoInput,
                                                    fecha = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(now),
                                                    hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now),
                                                    esEnvio = true,
                                                    de = tokenOrigen.symbol,
                                                    para = tokenDestinoActual.symbol,
                                                    estado = "Éxito",
                                                    direccionOwner = direccionActiva,
                                                    tokenSymbol = tokenOrigen.symbol,
                                                    tokenSymbolDestino = tokenDestinoActual.symbol,
                                                    montoDestino = montoSalida?.format(6) ?: "",
                                                    esSwap = true
                                                )
                                                historialTotal.add(0, nuevaTx)
                                                guardarHistorialEnDisco(context, historialTotal)
                                                agregarTransaccionFirebase(nuevaTx)
                                                onSwapExitoso()
                                            } else {
                                                errorMsj = JupiterManager.ultimoErrorSwap ?: "El swap falló. Intentá de nuevo."
                                                paso = 1
                                            }
                                        } catch (e: Exception) {
                                            errorMsj = "Error: ${e.localizedMessage}"
                                            paso = 1
                                        } finally {
                                            ejecutandoSwap = false
                                        }
                                    }
                                }
                            )
                        }

                        if (errorMsj != null) {
                            Text(errorMsj!!, color = LutiColors.Rojo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectorToken(token: Token, onClick: () -> Unit) {
    Row(
        Modifier
            .background(Color.White.copy(0.07f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ImagenToken(token.symbol, token.mintAddress, token.logoUrl, 30.dp)
        Spacer(Modifier.width(8.dp))
        Text(token.symbol, color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
        BadgesToken(token)
        Icon(Icons.Rounded.KeyboardArrowDown, null, tint = LutiColors.TextoSec, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ItemMenuToken(token: Token, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImagenToken(token.symbol, token.mintAddress, token.logoUrl, 26.dp)
                Spacer(Modifier.width(10.dp))
                Text(token.symbol, fontWeight = FontWeight.Bold, color = Color.White)
                BadgesToken(token)
                Spacer(Modifier.width(10.dp))
                if (token.balance > 0) Text(formatearCantidad(token.balance), color = LutiColors.TextoSec, fontSize = 12.sp)
            }
        },
        onClick = onClick
    )
}

@Composable
private fun FilaDato(label: String, valor: String, color: Color = Color.White, negrita: Boolean = false) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label, color = if (negrita) color else LutiColors.TextoSec, fontSize = 13.sp, fontWeight = if (negrita) FontWeight.Bold else FontWeight.Normal)
        Text(valor, color = color, fontSize = 13.sp, fontWeight = if (negrita) FontWeight.Bold else FontWeight.Medium)
    }
}
