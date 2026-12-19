package com.app.lutiwallet.pantallas

import android.widget.Toast
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.modelo.Transaccion
import com.app.lutiwallet.ui.theme.*
import com.app.lutiwallet.utils.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Detalle de un token: precio, gráfico con temporalidades, comprar / vender, enviar / recibir y actividad.
 */
@Composable
fun TokenDetalleScreen(
    token: Token,
    fiat: String,
    esFavorito: Boolean,
    historialToken: List<Transaccion>,
    onToggleFavorito: () -> Unit,
    onComprar: () -> Unit,
    onVender: () -> Unit,
    onEnviar: () -> Unit,
    onRecibir: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var temporalidad by remember { mutableStateOf(Temporalidad.D1) }
    var puntos by remember { mutableStateOf<List<PuntoPrecio>?>(null) }
    var cargando by remember { mutableStateOf(true) }
    var fallo by remember { mutableStateOf(false) }
    var seleccion by remember { mutableStateOf<PuntoPrecio?>(null) }
    var precioVivo by remember { mutableStateOf(token.precioUsd) }

    var reintento by remember { mutableStateOf(0) }
    LaunchedEffect(token.mintAddress, temporalidad, reintento) {
        cargando = true
        fallo = false
        seleccion = null
        val r = GraficoManager.historial(token.mintAddress, temporalidad)
        puntos = r
        fallo = r == null
        cargando = false
        if (precioVivo <= 0) r?.lastOrNull()?.let { precioVivo = it.precio }
    }
    LaunchedEffect(token.mintAddress) {
        if (precioVivo <= 0) {
            JupiterManager.obtenerPrecios(listOf(token.mintAddress))[token.mintAddress]
                ?.takeIf { it > 0 }?.let { precioVivo = it }
        }
    }

    val lista = puntos.orEmpty()
    val precioMostrado = seleccion?.precio ?: precioVivo.takeIf { it > 0 } ?: lista.lastOrNull()?.precio ?: 0.0
    val cambioPct = if (lista.size >= 2 && lista.first().precio > 0) {
        val fin = seleccion?.precio ?: lista.last().precio
        (fin - lista.first().precio) / lista.first().precio * 100
    } else null
    val colorTendencia = if ((cambioPct ?: token.cambio24h) >= 0) LutiColors.Verde else LutiColors.Rojo
    val factor = obtenerFactorFiat(fiat)
    val tieneSaldo = token.balance > 0

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FondoLuti {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                    .verticalScroll(rememberScrollState()).padding(20.dp)
            ) {
                // ── Encabezado ──
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BotonCircular(onClick = onDismiss) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    ImagenToken(symbol = token.symbol, mintAddress = token.mintAddress, logoUrl = token.logoUrl, size = 40.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(token.symbol, color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                            if (token.esVerificado) {
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Rounded.Verified, "Verificado", tint = LutiColors.Cyan, modifier = Modifier.size(15.dp))
                            }
                            BadgesToken(token)
                        }
                        Text(token.name, color = LutiColors.TextoSec, fontSize = 12.sp, maxLines = 1)
                    }
                    if (!token.esSOL) {
                        IconButton(onClick = onToggleFavorito) {
                            Icon(
                                if (esFavorito) Icons.Rounded.Star else Icons.Rounded.StarOutline, "Favorito",
                                tint = if (esFavorito) Color(0xFFFFD700) else LutiColors.TextoSec
                            )
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                // ── Precio ──
                Text(
                    if (precioMostrado > 0) formatearPrecio(precioMostrado) else "—",
                    color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (cambioPct != null) {
                        Text(
                            "${if (cambioPct >= 0) "▲" else "▼"} ${"%.2f".format(kotlin.math.abs(cambioPct))}%",
                            color = colorTendencia, fontWeight = FontWeight.Bold, fontSize = 14.sp
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        seleccion?.let { fechaPunto(it.tiempoMs, temporalidad) } ?: "en ${temporalidad.etiqueta}",
                        color = LutiColors.TextoSec, fontSize = 12.sp
                    )
                    if (fiat != "USD" && precioMostrado > 0) {
                        Spacer(Modifier.weight(1f))
                        Text("≈ ${formatearPrecioFiat(precioMostrado * factor)} $fiat", color = LutiColors.TextoSec, fontSize = 12.sp)
                    }
                }

                Spacer(Modifier.height(14.dp))

                // ── Gráfico ──
                Box(
                    Modifier.fillMaxWidth().height(230.dp)
                        .flotante(RoundedCornerShape(22.dp), elevation = 12.dp, glow = colorTendencia)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        cargando && lista.isEmpty() -> CircularProgressIndicator(color = LutiColors.Cyan, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        fallo -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No se pudo cargar el gráfico.\nEl servidor de precios está ocupado o no hay conexión.",
                                color = LutiColors.TextoSec, fontSize = 12.sp, textAlign = TextAlign.Center)
                            TextButton(onClick = { reintento++ }) { Text("Reintentar", color = LutiColors.Cyan, fontWeight = FontWeight.Bold) }
                        }
                        lista.size < 2 -> Text("Sin operaciones en este período", color = LutiColors.TextoSec, fontSize = 12.sp)
                        else -> GraficoPrecio(
                            puntos = lista,
                            color = colorTendencia,
                            onSeleccion = { seleccion = it },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (cargando && lista.isNotEmpty()) {
                        LinearProgressIndicator(
                            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 24.dp).height(2.dp),
                            color = LutiColors.Cyan, trackColor = Color.Transparent
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))

                // ── Temporalidades ──
                Row(
                    Modifier.fillMaxWidth().flotante(RoundedCornerShape(16.dp), elevation = 6.dp).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Temporalidad.entries.forEach { t ->
                        val sel = t == temporalidad
                        Box(
                            Modifier.weight(1f).height(36.dp).clip(RoundedCornerShape(12.dp))
                                .then(if (sel) Modifier.background(LutiColors.Acento) else Modifier)
                                .clickable { temporalidad = t },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                t.etiqueta, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = if (sel) Color(0xFF05060B) else LutiColors.TextoSec
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                // ── Comprar / Vender ──
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BotonOperacion("Comprar", Icons.Rounded.SouthWest, LutiColors.Cyan, true, onComprar, Modifier.weight(1f), relleno = true)
                    BotonOperacion("Vender", Icons.Rounded.NorthEast, LutiColors.Violeta, tieneSaldo, onVender, Modifier.weight(1f))
                }
                if (!tieneSaldo) {
                    Text(
                        "No tenés ${token.symbol} para vender", color = LutiColors.TextoSec, fontSize = 11.sp,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp), textAlign = TextAlign.End
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ── Tu posición + datos del período ──
                GlassCard(Modifier.fillMaxWidth(), glow = LutiColors.Violeta) {
                    if (tieneSaldo) {
                        FilaDato("Tu saldo", "${formatearCantidad(token.balance)} ${token.symbol}")
                        if (precioVivo > 0) {
                            FilaDato("Valor", "${formatearPrecioFiat(token.balance * precioVivo * factor)} $fiat")
                        }
                        HorizontalDivider(color = Color.White.copy(0.07f), modifier = Modifier.padding(vertical = 8.dp))
                    }
                    if (lista.size >= 2) {
                        FilaDato("Máximo ${temporalidad.etiqueta}", formatearPrecio(lista.maxOf { it.precio }))
                        FilaDato("Mínimo ${temporalidad.etiqueta}", formatearPrecio(lista.minOf { it.precio }))
                    }
                    if (token.cambio24h != 0.0) {
                        FilaDato("Cambio 24h", "${if (token.cambio24h >= 0) "+" else ""}${"%.2f".format(token.cambio24h)}%",
                            if (token.cambio24h >= 0) LutiColors.Verde else LutiColors.Rojo)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(10.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(token.mintAddress))
                                Toast.makeText(context, "Dirección del token copiada", Toast.LENGTH_SHORT).show()
                            }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Contrato", color = LutiColors.TextoSec, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("${token.mintAddress.take(5)}…${token.mintAddress.takeLast(5)}", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.ContentCopy, null, tint = LutiColors.Cyan, modifier = Modifier.size(14.dp))
                    }
                }

                // ── Enviar / Recibir ──
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BotonGlass("Recibir", onRecibir, Modifier.weight(1f), icono = Icons.Rounded.QrCode, alto = 48.dp)
                    if (tieneSaldo) BotonGlass("Enviar", onEnviar, Modifier.weight(1f), icono = Icons.Rounded.Send, alto = 48.dp)
                }

                // ── Actividad ──
                if (historialToken.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    TituloSeccion("Actividad reciente")
                    Spacer(Modifier.height(8.dp))
                    GlassCard(Modifier.fillMaxWidth()) { ActividadToken(token, historialToken) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun BotonOperacion(
    texto: String, icono: androidx.compose.ui.graphics.vector.ImageVector, color: Color, enabled: Boolean,
    onClick: () -> Unit, modifier: Modifier, relleno: Boolean = false
) {
    // Estilo de marca (cian / violeta) para no competir con el verde/rojo del gráfico
    val alpha = if (enabled) 1f else 0.35f
    val forma = RoundedCornerShape(18.dp)
    val base = modifier.height(56.dp)
    val fondo = if (relleno && enabled)
        base.flotante(forma, elevation = 14.dp, glow = color).background(LutiColors.Acento, forma)
    else
        base.flotante(forma, elevation = if (enabled) 10.dp else 0.dp, glow = color)
            .border(1.dp, color.copy(0.55f * alpha), forma)
    val tinta = if (relleno && enabled) Color(0xFF06070D) else Color.White.copy(alpha)
    Row(
        fondo.clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icono, null, tint = tinta, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(texto, color = tinta, fontWeight = FontWeight.Black, fontSize = 15.sp)
    }
}

@Composable
private fun FilaDato(etiqueta: String, valor: String, color: Color = Color.White) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(etiqueta, color = LutiColors.TextoSec, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(valor, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** Gráfico de línea con relleno degradé. Arrastrar o tocar muestra el precio de ese momento. */
@Composable
fun GraficoPrecio(
    puntos: List<PuntoPrecio>,
    color: Color,
    onSeleccion: (PuntoPrecio?) -> Unit,
    modifier: Modifier = Modifier
) {
    var indiceSel by remember(puntos) { mutableStateOf<Int?>(null) }
    val animacion = remember(puntos) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(puntos) { animacion.animateTo(1f, tween(700)) }
    val progreso = animacion.value

    fun indiceEn(x: Float, ancho: Float): Int =
        ((x / ancho) * (puntos.size - 1)).toInt().coerceIn(0, puntos.size - 1)

    Canvas(
        modifier
            .pointerInput(puntos) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> indiceEn(o.x, size.width.toFloat()).let { indiceSel = it; onSeleccion(puntos[it]) } },
                    onDragEnd = { indiceSel = null; onSeleccion(null) },
                    onDragCancel = { indiceSel = null; onSeleccion(null) },
                    onHorizontalDrag = { change, _ ->
                        indiceEn(change.position.x, size.width.toFloat()).let { indiceSel = it; onSeleccion(puntos[it]) }
                    }
                )
            }
            .pointerInput(puntos) {
                detectTapGestures(
                    onPress = { o ->
                        indiceEn(o.x, size.width.toFloat()).let { indiceSel = it; onSeleccion(puntos[it]) }
                        tryAwaitRelease()
                        indiceSel = null; onSeleccion(null)
                    }
                )
            }
    ) {
        val min = puntos.minOf { it.precio }
        val max = puntos.maxOf { it.precio }
        val rango = (max - min).takeIf { it > 0 } ?: (max * 0.01).coerceAtLeast(1e-12)
        val margenV = size.height * 0.08f
        val alto = size.height - margenV * 2
        fun x(i: Int) = if (puntos.size == 1) size.width / 2 else size.width * i / (puntos.size - 1)
        fun y(p: Double) = margenV + alto - ((p - min) / rango * alto).toFloat()

        val visibles = (puntos.size * progreso).toInt().coerceIn(2, puntos.size)
        val linea = Path().apply {
            moveTo(x(0), y(puntos[0].precio))
            for (i in 1 until visibles) lineTo(x(i), y(puntos[i].precio))
        }
        val relleno = Path().apply {
            addPath(linea)
            lineTo(x(visibles - 1), size.height)
            lineTo(x(0), size.height)
            close()
        }
        drawPath(relleno, Brush.verticalGradient(listOf(color.copy(0.32f), color.copy(0f))))
        drawPath(linea, color, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Precio de apertura como referencia
        val yApertura = y(puntos.first().precio)
        drawLine(
            Color.White.copy(0.15f), Offset(0f, yApertura), Offset(size.width, yApertura),
            strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
        )

        val sel = indiceSel
        if (sel != null) {
            val px = x(sel); val py = y(puntos[sel].precio)
            drawLine(Color.White.copy(0.4f), Offset(px, 0f), Offset(px, size.height), strokeWidth = 1.dp.toPx())
            drawCircle(color.copy(0.25f), radius = 10.dp.toPx(), center = Offset(px, py))
            drawCircle(color, radius = 4.5.dp.toPx(), center = Offset(px, py))
        } else if (visibles == puntos.size) {
            drawCircle(color, radius = 4.dp.toPx(), center = Offset(x(puntos.size - 1), y(puntos.last().precio)))
        }
    }
}

/** Lista de movimientos del token (envíos, recepciones y swaps). */
@Composable
fun ActividadToken(token: Token, historialToken: List<Transaccion>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        historialToken.forEach { tx ->
            val esSwapDestino = tx.esSwap && tx.tokenSymbolDestino == token.symbol
            val (icono, colorIcono, textoTipo) = when {
                tx.esSwap -> Triple(Icons.Rounded.SwapHoriz, LutiColors.Ambar, if (esSwapDestino) "Compra (swap)" else "Venta (swap)")
                tx.esEnvio -> Triple(Icons.Rounded.NorthEast, LutiColors.Rojo, "Enviado")
                else -> Triple(Icons.Rounded.SouthWest, LutiColors.Verde, "Recibido")
            }
            val montoTexto = when {
                tx.esSwap && esSwapDestino -> "+${tx.montoDestino} ${tx.tokenSymbolDestino}"
                tx.esSwap -> "-${tx.monto} ${tx.tokenSymbol}"
                tx.esEnvio -> "-${tx.monto} ${tx.tokenSymbol}"
                else -> "+${tx.monto} ${tx.tokenSymbol}"
            }
            val colorMonto = when {
                tx.esSwap && esSwapDestino -> LutiColors.Verde
                tx.esSwap -> LutiColors.Ambar
                tx.esEnvio -> LutiColors.Rojo
                else -> LutiColors.Verde
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).background(colorIcono.copy(0.12f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icono, null, tint = colorIcono, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(textoTipo, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("${tx.fecha} ${tx.hora}", color = LutiColors.TextoSec, fontSize = 10.sp)
                }
                Text(montoTexto, color = colorMonto, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun fechaPunto(ms: Long, t: Temporalidad): String {
    val patron = when (t) {
        Temporalidad.H1, Temporalidad.D1 -> "HH:mm"
        Temporalidad.S1, Temporalidad.M1 -> "dd/MM HH:mm"
        Temporalidad.A1 -> "dd/MM/yyyy"
    }
    return SimpleDateFormat(patron, Locale.getDefault()).format(Date(ms))
}

/** Montos en moneda local: separador de miles y 2 decimales (o más si es muy chico). */
fun formatearPrecioFiat(v: Double): String = when {
    v >= 1 -> String.format(Locale.US, "%,.2f", v)
    v >= 0.01 -> String.format(Locale.US, "%.4f", v)
    v > 0 -> String.format(Locale.US, "%.8f", v).trimEnd('0')
    else -> "0"
}
