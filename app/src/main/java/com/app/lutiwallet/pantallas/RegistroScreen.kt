package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.LutiCryptoManager
import com.app.lutiwallet.SolanaUtils
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import org.bitcoinj.crypto.MnemonicCode
import java.security.SecureRandom

private enum class ModoRegistro { INICIO, FRASE, CLAVE_PRIVADA }

@Composable
fun RegistroScreen(
    listaFrases: MutableList<String>,
    onWalletCreada: (fraseNueva: String, idx: Int) -> Unit,
    onWalletImportada: (idx: Int) -> Unit
) {
    val context = LocalContext.current
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }
    var modo by remember { mutableStateOf(ModoRegistro.INICIO) }
    var mostrarRestaurar by remember { mutableStateOf(false) }

    if (mostrarRestaurar) {
        ImportarRespaldoDialog(
            listaFrases = listaFrases,
            onDismiss = { mostrarRestaurar = false },
            onImportadas = { r ->
                mostrarRestaurar = false
                android.widget.Toast.makeText(context, mensajeResultadoImportacion(r), android.widget.Toast.LENGTH_LONG).show()
                if (listaFrases.isNotEmpty() && r.agregadas > 0) {
                    val idx = listaFrases.size - r.agregadas  // primera billetera restaurada
                    prefsSeguras.edit().putInt("current_idx", idx).apply()
                    onWalletImportada(idx)
                }
            }
        )
    }

    /** Guarda el secreto (frase o clave privada) cifrado, igual para ambos tipos. */
    fun guardarSecreto(secreto: String): Int {
        listaFrases.add(secreto)
        val setParaGuardar = listaFrases.map { LutiCryptoManager.encrypt(it) }.toSet()
        prefsSeguras.edit().putStringSet("lista_frases", setParaGuardar).apply()
        val nuevoIdx = listaFrases.size - 1
        prefsSeguras.edit().putInt("current_idx", nuevoIdx).apply()
        val keyS = "frase_segura_${SolanaUtils.generateAddressFromMnemonic(secreto)}"
        prefsSeguras.edit().putString(keyS, LutiCryptoManager.encrypt(secreto)).apply()
        return nuevoIdx
    }

    fun yaImportada(direccion: String) =
        listaFrases.any { SolanaUtils.generateAddressFromMnemonic(it) == direccion }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 30.dp),
        Arrangement.Center,
        Alignment.CenterHorizontally
    ) {
        when (modo) {
            ModoRegistro.INICIO -> {
                Box(
                    Modifier.size(88.dp).flotante(CircleShape, elevation = 24.dp, glow = LutiColors.Cyan),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.AccountBalanceWallet, null, tint = LutiColors.Cyan, modifier = Modifier.size(42.dp))
                }
                Spacer(Modifier.height(18.dp))
                Text(
                    "LUTIWALLET", fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp,
                    style = androidx.compose.ui.text.TextStyle(brush = LutiColors.Acento)
                )
                Spacer(Modifier.height(32.dp))

                BotonAcento(
                    texto = "Generar billetera",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val entropy = ByteArray(16)
                        SecureRandom().nextBytes(entropy)
                        val nueva = MnemonicCode.INSTANCE.toMnemonic(entropy).joinToString(" ")
                        entropy.fill(0)
                        onWalletCreada(nueva, guardarSecreto(nueva))
                    }
                )
                Spacer(Modifier.height(14.dp))
                BotonGlass("Importar con frase semilla", { modo = ModoRegistro.FRASE }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                BotonGlass(
                    "Importar con clave privada", { modo = ModoRegistro.CLAVE_PRIVADA },
                    Modifier.fillMaxWidth(), icono = Icons.Rounded.Key
                )
                Spacer(Modifier.height(12.dp))
                BotonGlass(
                    "Restaurar desde respaldo", { mostrarRestaurar = true },
                    Modifier.fillMaxWidth(), icono = Icons.Rounded.FileOpen
                )
            }

            ModoRegistro.FRASE -> {
                var input by remember { mutableStateOf("") }
                var errorFrase by remember { mutableStateOf<String?>(null) }

                Text("Importar con frase semilla", fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; errorFrase = null },
                    label = { Text("12 palabras semilla") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = lutiTextFieldColors(),
                    isError = errorFrase != null,
                    supportingText = errorFrase?.let { { Text(it, color = LutiColors.Rojo) } }
                )

                Spacer(Modifier.height(16.dp))
                BotonAcento(
                    texto = "Importar",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        // M-1: normalizar espacios Unicode y validar checksum BIP-39
                        val words = input.trim().split(Regex("\\s+"))
                        if (words.size != 12) {
                            errorFrase = "Ingresá exactamente 12 palabras"
                            return@BotonAcento
                        }
                        try {
                            MnemonicCode.INSTANCE.check(words)
                        } catch (e: Exception) {
                            errorFrase = "Frase inválida: palabra incorrecta o checksum erróneo"
                            return@BotonAcento
                        }
                        // M-2: evitar importar duplicados
                        val fraseImportada = words.joinToString(" ")
                        if (yaImportada(SolanaUtils.generateAddressFromMnemonic(fraseImportada))) {
                            errorFrase = "Esta billetera ya está importada"
                            return@BotonAcento
                        }
                        onWalletImportada(guardarSecreto(fraseImportada))
                    }
                )
                TextButton(onClick = { modo = ModoRegistro.INICIO }) {
                    Text("Volver atrás", color = LutiColors.TextoSec)
                }
            }

            ModoRegistro.CLAVE_PRIVADA -> {
                var input by remember { mutableStateOf("") }
                var visible by remember { mutableStateOf(false) }
                var error by remember { mutableStateOf<String?>(null) }

                val limpia = input.trim()
                val esValida = limpia.isNotEmpty() && SolanaUtils.esClavePrivada(limpia)
                val direccion = if (esValida) SolanaUtils.generateAddressFromMnemonic(limpia) else null

                Text("Importar con clave privada", fontSize = 20.sp, color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Pegá la clave privada que exportaste de Phantom, Solflare u otra wallet de Solana.",
                    color = LutiColors.TextoSec, fontSize = 12.sp, textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))

                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it; error = null },
                    label = { Text("Clave privada") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = lutiTextFieldColors(),
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                null, tint = LutiColors.TextoSec
                            )
                        }
                    },
                    isError = error != null || (limpia.isNotEmpty() && !esValida),
                    supportingText = {
                        when {
                            error != null -> Text(error!!, color = LutiColors.Rojo)
                            limpia.isNotEmpty() && !esValida -> Text("Clave privada inválida", color = LutiColors.Rojo)
                        }
                    }
                )

                if (direccion != null) {
                    Spacer(Modifier.height(8.dp))
                    GlassCard(modifier = Modifier.fillMaxWidth(), glow = LutiColors.Cyan) {
                        Text("DIRECCIÓN DE LA BILLETERA", fontSize = 10.sp, color = LutiColors.TextoSec, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(direccion, color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("Verificá que sea tu dirección antes de importar.", color = LutiColors.TextoSec, fontSize = 11.sp)
                    }
                }

                Spacer(Modifier.height(16.dp))
                BotonAcento(
                    texto = "Importar",
                    enabled = esValida,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val dir = direccion ?: return@BotonAcento
                        if (yaImportada(dir)) {
                            error = "Esta billetera ya está importada"
                            return@BotonAcento
                        }
                        val idx = guardarSecreto(limpia)
                        input = ""
                        onWalletImportada(idx)
                    }
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Tu clave se guarda cifrada solo en este teléfono. Nunca la compartas con nadie.",
                    color = LutiColors.Ambar, fontSize = 11.sp, textAlign = TextAlign.Center
                )
                TextButton(onClick = { modo = ModoRegistro.INICIO }) {
                    Text("Volver atrás", color = LutiColors.TextoSec)
                }
            }
        }
    }
}
