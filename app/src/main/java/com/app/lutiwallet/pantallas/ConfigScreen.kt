package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Save
import com.app.lutiwallet.SolanaUtils
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.utils.TEXTOS_IDIOMAS
import com.app.lutiwallet.utils.verificarPassword
import com.app.lutiwallet.utils.obtenerPrefsSeguras

@Composable
fun ConfigScreen(
    direccionActiva: String,
    fraseActiva: String,
    listaFrases: MutableList<String>,
    idiomaSeleccionado: String,
    onIdiomaChange: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }
    val passGuardada = remember { prefsSeguras.getString("app_password", "") ?: "" }

    var passConfirmacion by remember { mutableStateOf("") }
    var mostrarFraseSegura by remember { mutableStateOf(false) }
    var mostrarExportar by remember { mutableStateOf(false) }
    var mostrarImportar by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { onDismiss(); passConfirmacion = "" },
        containerColor = LutiColors.Dialogo,
        title = {
            Text(
                TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("titulo") ?: "CONFIGURACIÓN",
                color = Color.White, fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {


                Column {
                    Text(TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("idioma") ?: "Idioma", color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    var exp by remember { mutableStateOf(false) }
                    Box {
                        Surface(
                            onClick = { exp = true },
                            color = Color.White.copy(0.05f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(Modifier.padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Text(idiomaSeleccionado, color = Color.White)
                                Icon(Icons.Default.ArrowDropDown, null, tint = LutiColors.Cyan)
                            }
                        }
                        DropdownMenu(expanded = exp, onDismissRequest = { exp = false }) {
                            TEXTOS_IDIOMAS.keys.forEach { lang ->
                                DropdownMenuItem(text = { Text(lang) }, onClick = {
                                    onIdiomaChange(lang)
                                    prefsSeguras.edit().putString("idioma_pref", lang).apply()
                                    exp = false
                                })
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(0.1f))


                Column {
                    Text(
                        TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("frase") ?: "Ver Frase Semilla",
                        color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passConfirmacion,
                        onValueChange = { passConfirmacion = it },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        label = { Text("Contraseña de la app", fontSize = 11.sp) },
                        colors = lutiTextFieldColors()
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            if (verificarPassword(passConfirmacion, passGuardada, prefsSeguras)) {
                                mostrarFraseSegura = true
                            } else {
                                Toast.makeText(context, "Contraseña Incorrecta", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("ver_frase") ?: "VER FRASE", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }

                HorizontalDivider(color = Color.White.copy(0.1f))

                // Respaldo: exportar todas las billeteras a un archivo cifrado / restaurarlas
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("RESPALDO DE BILLETERAS", color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Guardá todas tus billeteras en un archivo cifrado para pasarlas a otro teléfono. Exportar pide la contraseña de la app de arriba.",
                        color = LutiColors.TextoSec, fontSize = 11.sp
                    )
                    BotonGlass(
                        "Exportar billeteras",
                        {
                            if (verificarPassword(passConfirmacion, passGuardada, prefsSeguras)) {
                                mostrarExportar = true
                            } else {
                                Toast.makeText(context, "Ingresá la contraseña de la app arriba", Toast.LENGTH_SHORT).show()
                            }
                        },
                        Modifier.fillMaxWidth(), icono = Icons.Rounded.Save, alto = 50.dp
                    )
                    BotonGlass(
                        "Importar billeteras",
                        { mostrarImportar = true },
                        Modifier.fillMaxWidth(), icono = Icons.Rounded.FileOpen, alto = 50.dp
                    )
                }

                HorizontalDivider(color = Color.White.copy(0.1f))

                AlertasConfig()

                HorizontalDivider(color = Color.White.copy(0.1f))


                ActionButton(
                    mod = Modifier.fillMaxWidth(),
                    txt = TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("politica") ?: "Política de Privacidad",
                    ico = Icons.Default.Info,
                    col = LutiColors.TextoSec.copy(alpha = 0.3f),
                    onClick = {
                        try {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://lutiwallet.com/legal.html")
                            )
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "Error al abrir el navegador", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); passConfirmacion = "" }) {
                Text(TEXTOS_IDIOMAS[idiomaSeleccionado]?.get("cerrar") ?: "CERRAR", color = LutiColors.TextoSec)
            }
        }
    )


    if (mostrarExportar) {
        ExportarRespaldoDialog(listaFrases = listaFrases, onDismiss = { mostrarExportar = false; passConfirmacion = "" })
    }
    if (mostrarImportar) {
        ImportarRespaldoDialog(
            listaFrases = listaFrases,
            onDismiss = { mostrarImportar = false },
            onImportadas = { r ->
                mostrarImportar = false
                Toast.makeText(context, mensajeResultadoImportacion(r), Toast.LENGTH_LONG).show()
            }
        )
    }

    if (mostrarFraseSegura) {
        var ojoFrase by remember { mutableStateOf(false) }
        var ojoClave by remember { mutableStateOf(false) }
        val esCuentaDeClave = remember(fraseActiva) { SolanaUtils.esClavePrivada(fraseActiva) }
        AlertDialog(
            onDismissRequest = { mostrarFraseSegura = false; ojoFrase = false; passConfirmacion = "" },
            containerColor = LutiColors.Dialogo,
            title = { Text(if (esCuentaDeClave) "TU CLAVE PRIVADA" else "TU FRASE SEMILLA", color = LutiColors.Cyan, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!esCuentaDeClave) Box(
                        Modifier.fillMaxWidth().background(Color.Black, RoundedCornerShape(12.dp)).padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (ojoFrase) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(fraseActiva, color = Color.White, textAlign = TextAlign.Center, fontSize = 14.sp)
                                TextButton(onClick = { com.app.lutiwallet.utils.copiarSensible(context, fraseActiva) }) {
                                    Text("Copiar (se borra en 60 s)", color = LutiColors.Cyan, fontSize = 12.sp)
                                }
                            }
                        } else {
                            Text("•••• •••• •••• •••• •••• ••••", color = LutiColors.TextoSec, fontSize = 16.sp)
                        }
                    }
                    if (!esCuentaDeClave) IconButton(onClick = { ojoFrase = !ojoFrase }, modifier = Modifier.padding(top = 10.dp)) {
                        Icon(
                            if (ojoFrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            null, tint = LutiColors.Cyan
                        )
                    }

                    // Clave privada en formato Phantom/Solflare: sirve para llevar la cuenta a otra wallet
                    Text(
                        if (esCuentaDeClave) "Clave privada (formato Phantom / Solflare)"
                        else "Para usar esta cuenta en Phantom o Solflare, importá esta clave privada (la frase de LutiWallet no es compatible con otras wallets):",
                        color = LutiColors.TextoSec, fontSize = 11.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)
                    )
                    Box(
                        Modifier.fillMaxWidth().background(Color.Black, RoundedCornerShape(12.dp)).padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (ojoClave) {
                            val clave = remember(fraseActiva) { SolanaUtils.clavePrivadaExportable(fraseActiva) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(clave, color = Color.White, textAlign = TextAlign.Center, fontSize = 12.sp)
                                TextButton(onClick = { com.app.lutiwallet.utils.copiarSensible(context, clave) }) {
                                    Text("Copiar (se borra en 60 s)", color = LutiColors.Cyan, fontSize = 12.sp)
                                }
                            }
                        } else {
                            Text("••••••••••••••••••••••", color = LutiColors.TextoSec, fontSize = 16.sp)
                        }
                    }
                    IconButton(onClick = { ojoClave = !ojoClave }, modifier = Modifier.padding(top = 6.dp)) {
                        Icon(
                            if (ojoClave) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            null, tint = LutiColors.Cyan
                        )
                    }
                    Text(
                        "IMPORTANTE: Si alguien obtiene esta frase, tendrá acceso total a tus fondos.",
                        color = Color.Red, fontSize = 10.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { mostrarFraseSegura = false; passConfirmacion = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan)
                ) { Text("ENTENDIDO", color = Color.Black) }
            }
        )
    }
}