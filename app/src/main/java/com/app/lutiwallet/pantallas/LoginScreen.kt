package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import com.app.lutiwallet.utils.verificarPassword
import com.app.lutiwallet.utils.mostrarBiometria
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    onLoginExitoso: () -> Unit,
    textoDesbloquear: String,
    textoLogin: String
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }
    val passGuardada = remember { prefsSeguras.getString("app_password", "") ?: "" }
    val scope = rememberCoroutineScope()

    var passInput by remember { mutableStateOf("") }

    // H-3: anti-fuerza bruta
    var intentosFallidos by remember {
        mutableStateOf(prefsSeguras.getInt("login_intentos_fallidos", 0))
    }
    var bloqueadoHasta by remember {
        val hasta = prefsSeguras.getLong("login_bloqueado_hasta", 0L)
        val ultimoFallo = prefsSeguras.getLong("login_ultimo_fallo", 0L)
        val ahora = System.currentTimeMillis()
        // SEGURIDAD: si el reloj del teléfono se atrasó para saltear la espera, se vuelve a aplicar entera
        val ajustado = if (hasta > 0 && ultimoFallo > 0 && ahora < ultimoFallo) ahora + (hasta - ultimoFallo) else hasta
        if (ajustado != hasta) prefsSeguras.edit().putLong("login_bloqueado_hasta", ajustado).putLong("login_ultimo_fallo", ahora).apply()
        mutableStateOf(ajustado)
    }
    var segundosRestantes by remember { mutableStateOf(0L) }

    LaunchedEffect(bloqueadoHasta) {
        while (true) {
            val restantes = (bloqueadoHasta - System.currentTimeMillis()) / 1000L
            segundosRestantes = restantes.coerceAtLeast(0L)
            if (segundosRestantes <= 0L) break
            delay(1000)
        }
    }

    val estaBloqueado = segundosRestantes > 0L

    LaunchedEffect(Unit) {
        if (passGuardada.isNotEmpty() && activity != null && !estaBloqueado) {
            mostrarBiometria(
                activity = activity,
                onSuccess = {
                    prefsSeguras.edit().putInt("login_intentos_fallidos", 0).apply()
                    onLoginExitoso()
                },
                onError = {
                    Toast.makeText(context, "Biometría no disponible", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    Column(
        Modifier.fillMaxSize().imePadding().padding(30.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Rounded.Lock, null,
            tint = LutiColors.Cyan,
            modifier = Modifier.size(48.dp)
        )
        Spacer(Modifier.height(20.dp))
        Text(
            "LUTIWALLET",
            fontSize = 28.sp,
            fontWeight = FontWeight.Black,
            color = Color.White
        )
        Text(
            textoLogin,
            fontSize = 10.sp,
            color = LutiColors.Cyan,
            letterSpacing = 2.sp
        )
        Spacer(Modifier.height(30.dp))

        OutlinedTextField(
            value = passInput,
            onValueChange = { if (!estaBloqueado) passInput = it },
            label = { Text("Contraseña") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            singleLine = true,
            enabled = !estaBloqueado
        )

        if (estaBloqueado) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Demasiados intentos. Esperá ${segundosRestantes}s",
                color = Color.Red,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        } else if (intentosFallidos >= 3) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Intentos fallidos: $intentosFallidos/10",
                color = Color(0xFFFFAA00),
                fontSize = 11.sp
            )
        }

        Button(
            onClick = {
                if (estaBloqueado) return@Button
                val claveEnDisco = prefsSeguras.getString("app_password", "") ?: ""
                if (verificarPassword(passInput, claveEnDisco, prefsSeguras)) {
                    prefsSeguras.edit()
                        .putInt("login_intentos_fallidos", 0)
                        .putLong("login_bloqueado_hasta", 0L)
                        .apply()
                    intentosFallidos = 0
                    onLoginExitoso()
                    passInput = ""
                } else {
                    val nuevosIntentos = intentosFallidos + 1
                    intentosFallidos = nuevosIntentos
                    // Backoff exponencial: 30s, 1m, 5m, 15m, 30m, 1h...
                    val delayMs = when {
                        nuevosIntentos >= 10 -> 60 * 60 * 1000L   // 1 hora
                        nuevosIntentos >= 7  -> 30 * 60 * 1000L   // 30 min
                        nuevosIntentos >= 5  -> 15 * 60 * 1000L   // 15 min
                        nuevosIntentos >= 4  -> 5 * 60 * 1000L    // 5 min
                        nuevosIntentos >= 3  -> 60 * 1000L         // 1 min
                        else -> 0L
                    }
                    val hasta = if (delayMs > 0) System.currentTimeMillis() + delayMs else 0L
                    prefsSeguras.edit().putLong("login_ultimo_fallo", System.currentTimeMillis()).apply()
                    bloqueadoHasta = hasta
                    prefsSeguras.edit()
                        .putInt("login_intentos_fallidos", nuevosIntentos)
                        .putLong("login_bloqueado_hasta", hasta)
                        .apply()
                    passInput = ""
                    Toast.makeText(context, "Contraseña Incorrecta", Toast.LENGTH_SHORT).show()
                }
            },
            enabled = !estaBloqueado,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 15.dp)
                .height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan)
        ) {
            Text(textoDesbloquear, color = Color.Black, fontWeight = FontWeight.Bold)
        }

        if (passGuardada.isNotEmpty() && activity != null && !estaBloqueado) {
            Spacer(Modifier.height(20.dp))
            IconButton(onClick = {
                mostrarBiometria(
                    activity = activity,
                    onSuccess = {
                        prefsSeguras.edit().putInt("login_intentos_fallidos", 0).apply()
                        onLoginExitoso()
                        passInput = ""
                    },
                    onError = {
                        Toast.makeText(context, "Biometría no disponible en este dispositivo", Toast.LENGTH_SHORT).show()
                    }
                )
            }) {
                Icon(
                    Icons.Rounded.Fingerprint,
                    contentDescription = "Biometría",
                    tint = LutiColors.Cyan,
                    modifier = Modifier.size(48.dp)
                )
            }
        }
    }
}