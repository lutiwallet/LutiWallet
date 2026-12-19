package com.app.lutiwallet.pantallas

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.modelo.TOKENS_POPULARES
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.ui.theme.LutiColors
import com.app.lutiwallet.ui.theme.flotante
import com.app.lutiwallet.utils.ImagenToken
import com.app.lutiwallet.utils.JupiterManager
import kotlinx.coroutines.delay

/**
 * Buscador de la pestaña principal. Mientras escribís muestra al instante tus activos y los populares
 * que coinciden, y después (con una pausa corta) resultados de toda la red vía Jupiter: cualquier
 * token de pump.fun se encuentra por nombre, símbolo o dirección del mint.
 * Con el campo vacío y enfocado sugiere los tokens populares.
 */
@Composable
fun BuscadorActivos(
    misTokens: List<Token>,
    onSeleccionar: (Token) -> Unit,
    modifier: Modifier = Modifier
) {
    val foco = LocalFocusManager.current
    var texto by remember { mutableStateOf("") }
    var enfocado by remember { mutableStateOf(false) }
    var remotos by remember { mutableStateOf<List<Token>>(emptyList()) }
    var buscando by remember { mutableStateOf(false) }

    val q = texto.trim()
    LaunchedEffect(q) {
        remotos = emptyList()
        if (q.length < 2) { buscando = false; return@LaunchedEffect }
        buscando = true
        delay(350)   // esperar a que termine de tipear
        remotos = runCatching { JupiterManager.buscarTokensPorNombre(q) }.getOrDefault(emptyList())
        buscando = false
    }

    fun coincide(t: Token) = q.isNotEmpty() && (t.symbol.contains(q, true) || t.name.contains(q, true) || t.mintAddress == q)
    val locales = (misTokens.filter { coincide(it) } + TOKENS_POPULARES.filter { coincide(it) })
        .distinctBy { it.mintAddress }
    val sugerencias: List<Pair<Token, String>> = when {
        q.isEmpty() -> TOKENS_POPULARES.take(6).map { it to "Popular" }
        else -> (locales.map { t -> t to (if (misTokens.any { it.mintAddress == t.mintAddress }) "En tu billetera" else "Popular") } +
                remotos.filter { r -> locales.none { it.mintAddress == r.mintAddress } }.map { it to "Solana" })
            .take(12)
    }

    fun cerrar() { texto = ""; foco.clearFocus() }

    // Volver (atrás) cierra el buscador en vez de salir de la pantalla
    BackHandler(enabled = enfocado) { cerrar() }

    // Si el teclado se baja (deslizando o con la flecha), se cierran las sugerencias
    val tecladoAbierto = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var tecladoEstuvoAbierto by remember { mutableStateOf(false) }
    LaunchedEffect(tecladoAbierto) {
        if (tecladoAbierto) tecladoEstuvoAbierto = true
        else if (tecladoEstuvoAbierto && enfocado) { tecladoEstuvoAbierto = false; foco.clearFocus() }
    }

    fun elegir(t: Token) {
        onSeleccionar(misTokens.firstOrNull { it.mintAddress == t.mintAddress } ?: t)
        texto = ""
        foco.clearFocus()
    }

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().height(48.dp)
                .flotante(RoundedCornerShape(24.dp), elevation = 8.dp, glow = if (enfocado) LutiColors.Cyan else LutiColors.Violeta)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, null, tint = if (enfocado) LutiColors.Cyan else LutiColors.TextoSec, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (texto.isEmpty()) Text("Buscar activos, nombre o dirección…", color = LutiColors.TextoSec, fontSize = 14.sp)
                BasicTextField(
                    value = texto,
                    onValueChange = { texto = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(LutiColors.Cyan),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { foco.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { enfocado = it.isFocused }
                )
            }
            if (buscando) CircularProgressIndicator(color = LutiColors.Cyan, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            if (texto.isNotEmpty()) {
                IconButton(onClick = { cerrar() }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, "Borrar", tint = LutiColors.TextoSec, modifier = Modifier.size(18.dp))
                }
            }
        }

        // Solo mientras se está usando el buscador
        AnimatedVisibility(enfocado) {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp)
                    .flotante(RoundedCornerShape(20.dp), elevation = 14.dp, glow = LutiColors.Cyan)
                    .padding(vertical = 6.dp)
            ) {
                Text(
                    if (q.isEmpty()) "SUGERIDOS" else "RESULTADOS",
                    color = LutiColors.TextoSec, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                )
                if (sugerencias.isEmpty()) {
                    Text(
                        if (buscando || q.length < 2) "Buscando…" else "Sin resultados para \"$q\"",
                        color = LutiColors.TextoSec, fontSize = 13.sp, modifier = Modifier.padding(14.dp)
                    )
                }
                sugerencias.forEach { (t, origen) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { elegir(t) }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ImagenToken(symbol = t.symbol, mintAddress = t.mintAddress, logoUrl = t.logoUrl, size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            Text(t.name, color = LutiColors.TextoSec, fontSize = 11.sp, maxLines = 1)
                        }
                        Text(
                            origen, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            color = if (origen == "En tu billetera") LutiColors.Cyan else LutiColors.TextoSec,
                            modifier = Modifier.background(Color.White.copy(0.06f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
