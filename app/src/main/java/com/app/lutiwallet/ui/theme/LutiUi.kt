package com.app.lutiwallet.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.modelo.Token

/**
 * Sistema visual de LutiWallet: fondo con degradé y luces, tarjetas "glass" flotantes,
 * acento cyan → violeta y barra de navegación flotante.
 */
object LutiColors {
    val Fondo = Color(0xFF06070D)
    val FondoAlto = Color(0xFF0C0F1E)
    val Superficie = Color(0xFF121528)
    val Dialogo = Color(0xFF141830)
    val Cyan = Color(0xFF2EE6FF)
    val Violeta = Color(0xFF8B5CF6)
    val Rosa = Color(0xFFFF4FD8)
    val Verde = Color(0xFF00E39A)
    val Rojo = Color(0xFFFF5470)
    val Ambar = Color(0xFFFFB547)
    val TextoSec = Color(0xFF8C92AC)
    val Borde = Color(0x26FFFFFF)

    val Acento: Brush get() = Brush.linearGradient(listOf(Cyan, Violeta))
    val FondoBrush: Brush get() = Brush.verticalGradient(listOf(FondoAlto, Fondo, Fondo))
}

/** Fondo de la app: degradé oscuro con dos luces que respiran lentamente. */
@Composable
fun FondoLuti(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val t = rememberInfiniteTransition(label = "fondo")
    val fase by t.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Reverse),
        label = "fase"
    )
    Box(
        modifier
            .fillMaxSize()
            .background(LutiColors.FondoBrush)
            .drawBehind {
                val w = size.width
                val h = size.height
                drawCircle(
                    Brush.radialGradient(
                        listOf(LutiColors.Violeta.copy(0.22f), Color.Transparent),
                        center = Offset(w * (0.15f + 0.2f * fase), h * 0.12f),
                        radius = w * 0.9f
                    ),
                    radius = w * 0.9f,
                    center = Offset(w * (0.15f + 0.2f * fase), h * 0.12f)
                )
                drawCircle(
                    Brush.radialGradient(
                        listOf(LutiColors.Cyan.copy(0.14f), Color.Transparent),
                        center = Offset(w * (0.95f - 0.25f * fase), h * 0.55f),
                        radius = w * 0.8f
                    ),
                    radius = w * 0.8f,
                    center = Offset(w * (0.95f - 0.25f * fase), h * 0.55f)
                )
            },
        content = content
    )
}

/**
 * Tarjeta flotante: sombra con tinte de color, base translúcida, brillo superior y borde luminoso.
 * Incluye el clip, así que se puede encadenar `.clickable` después.
 */
fun Modifier.flotante(
    shape: Shape = RoundedCornerShape(22.dp),
    elevation: Dp = 14.dp,
    glow: Color = LutiColors.Violeta,
    fondo: Color = LutiColors.Superficie
): Modifier = this
    .shadow(elevation, shape, ambientColor = glow.copy(0.35f), spotColor = glow.copy(0.45f))
    .clip(shape)
    .background(fondo.copy(alpha = 0.88f))
    .background(Brush.verticalGradient(listOf(Color.White.copy(0.07f), Color.White.copy(0.01f))))
    .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(0.18f), Color.White.copy(0.03f))), shape)

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    glow: Color = LutiColors.Violeta,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .flotante(shape, glow = glow)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(padding),
        content = content
    )
}

/** Título de sección: barrita de acento + texto en mayúsculas espaciado. */
@Composable
fun TituloSeccion(texto: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 3.dp, height = 12.dp).background(LutiColors.Acento, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(8.dp))
        Text(
            texto.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Black,
            color = LutiColors.TextoSec, letterSpacing = 1.6.sp, modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

/** Botón principal con degradé cyan → violeta y sombra luminosa. */
@Composable
fun BotonAcento(
    texto: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icono: ImageVector? = null,
    enabled: Boolean = true,
    cargando: Boolean = false,
    alto: Dp = 56.dp
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .height(alto)
            .shadow(if (enabled) 16.dp else 0.dp, shape, ambientColor = LutiColors.Cyan.copy(0.5f), spotColor = LutiColors.Violeta.copy(0.6f))
            .clip(shape)
            .background(if (enabled) LutiColors.Acento else Brush.linearGradient(listOf(Color.White.copy(0.08f), Color.White.copy(0.08f))))
            .clickable(enabled = enabled && !cargando, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (cargando) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
            } else if (icono != null) {
                Icon(icono, null, tint = if (enabled) Color(0xFF05060B) else LutiColors.TextoSec, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(
                texto.uppercase(), fontWeight = FontWeight.Black, fontSize = 14.sp, letterSpacing = 0.8.sp,
                color = if (enabled) Color(0xFF05060B) else LutiColors.TextoSec
            )
        }
    }
}

/** Botón secundario translúcido. */
@Composable
fun BotonGlass(
    texto: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icono: ImageVector? = null,
    alto: Dp = 56.dp,
    tint: Color = Color.White
) {
    Row(
        modifier
            .height(alto)
            .flotante(RoundedCornerShape(18.dp), elevation = 8.dp)
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icono != null) {
            Icon(icono, null, tint = tint, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(texto.uppercase(), fontWeight = FontWeight.Black, fontSize = 13.sp, color = tint, letterSpacing = 0.6.sp)
    }
}

/** Chip de variación porcentual (+2.31% verde / -1.20% rojo). */
@Composable
fun ChipCambio(pct: Double, modifier: Modifier = Modifier) {
    val color = if (pct >= 0) LutiColors.Verde else LutiColors.Rojo
    Text(
        "${if (pct >= 0) "▲" else "▼"} ${"%.2f".format(kotlin.math.abs(pct))}%",
        color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.background(color.copy(0.14f), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** Insignias junto al símbolo: LWT (token de la casa) y pump.fun. */
@Composable
fun BadgesToken(token: Token) {
    if (token.esLWT) {
        Spacer(Modifier.width(5.dp))
        Text(
            "LUTI", fontSize = 8.sp, fontWeight = FontWeight.Black, color = Color(0xFF05060B), letterSpacing = 0.5.sp,
            modifier = Modifier.background(LutiColors.Acento, RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
    if (token.esPumpFun) {
        Spacer(Modifier.width(5.dp))
        Text(
            "pump", fontSize = 8.sp, fontWeight = FontWeight.Black, color = LutiColors.Verde,
            modifier = Modifier.background(LutiColors.Verde.copy(0.14f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun lutiTextFieldColors(focus: Color = LutiColors.Cyan) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = focus,
    unfocusedBorderColor = Color.White.copy(0.12f),
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedContainerColor = LutiColors.Superficie.copy(0.7f),
    unfocusedContainerColor = LutiColors.Superficie.copy(0.5f),
    focusedLabelColor = LutiColors.Cyan,
    unfocusedLabelColor = LutiColors.TextoSec,
    cursorColor = LutiColors.Cyan
)

data class ItemNav(val icono: ImageVector, val etiqueta: String)

/** Barra de navegación flotante tipo "píldora", separada de los bordes de la pantalla. */
@Composable
fun BarraNavFlotante(items: List<ItemNav>, seleccionado: Int, onSeleccionar: (Int) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(66.dp)
                .flotante(RoundedCornerShape(26.dp), elevation = 24.dp, fondo = Color(0xFF101327))
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { i, item ->
                val activo = i == seleccionado
                val tint by animateColorAsState(if (activo) Color(0xFF05060B) else LutiColors.TextoSec, label = "tint")
                val peso by animateFloatAsState(if (activo) 1.7f else 1f, spring(dampingRatio = 0.7f), label = "peso")
                Box(
                    Modifier
                        .weight(peso)
                        .height(48.dp)
                        .padding(horizontal = 3.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .then(if (activo) Modifier.background(LutiColors.Acento) else Modifier)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSeleccionar(i) },
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(item.icono, item.etiqueta, tint = tint, modifier = Modifier.size(21.dp))
                        if (activo) {
                            Spacer(Modifier.width(6.dp))
                            Text(item.etiqueta, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Black, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** Ícono circular translúcido (config, refrescar, etc.). */
@Composable
fun BotonCircular(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.size(42.dp).flotante(CircleShape, elevation = 8.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}
