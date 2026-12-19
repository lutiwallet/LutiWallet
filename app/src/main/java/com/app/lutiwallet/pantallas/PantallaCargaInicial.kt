package com.app.lutiwallet.pantallas

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.ui.theme.LutiColors
import com.app.lutiwallet.viewmodel.WalletViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pantalla breve después de desbloquear: carga saldo, tokens, precios y tipo de cambio mientras se ve
 * el logo, para que la billetera aparezca ya completa. Como máximo espera 12 segundos (si la red está
 * lenta entra igual y termina de cargar adentro).
 */
@Composable
fun PantallaCargaInicial(viewModel: WalletViewModel, direccionActiva: String, onListo: () -> Unit) {
    val context = LocalContext.current
    var paso by remember { mutableStateOf("Conectando con Solana…") }

    LaunchedEffect(direccionActiva) {
        val inicio = System.currentTimeMillis()
        withTimeoutOrNull(12_000) {
            coroutineScope {
                val cambio = async { runCatching { com.app.lutiwallet.utils.TipoCambio.actualizar() } }
                val pasos = async {
                    delay(1200); paso = "Leyendo tus tokens…"
                    delay(1800); paso = "Actualizando precios…"
                }
                viewModel.precargar(context, direccionActiva)
                cambio.await()
                pasos.cancel()
            }
        }
        // Que no sea un parpadeo si cargó muy rápido
        val transcurrido = System.currentTimeMillis() - inicio
        if (transcurrido < 600) delay(600 - transcurrido)
        onListo()
    }

    val pulso = rememberInfiniteTransition(label = "pulso")
    val alfa by pulso.animateFloat(
        initialValue = 0.55f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "alfa"
    )

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "LUTIWALLET", fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp,
                style = TextStyle(brush = LutiColors.Acento), modifier = Modifier.alpha(alfa)
            )
            Spacer(Modifier.height(28.dp))
            CircularProgressIndicator(color = LutiColors.Cyan, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(18.dp))
            Text(paso, color = LutiColors.TextoSec, fontSize = 13.sp)
        }
    }
}
