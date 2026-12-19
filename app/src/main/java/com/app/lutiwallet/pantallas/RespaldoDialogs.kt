package com.app.lutiwallet.pantallas

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.lutiwallet.ui.theme.*
import com.app.lutiwallet.utils.RespaldoWallet
import com.app.lutiwallet.utils.esPasswordValida
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Exporta TODAS las billeteras del teléfono a un archivo cifrado con una contraseña de respaldo. */
@Composable
fun ExportarRespaldoDialog(listaFrases: List<String>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var trabajando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val passOk = esPasswordValida(pass)
    val coinciden = pass == pass2

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        trabajando = true
        error = null
        val password = pass.toCharArray()
        scope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val contenido = RespaldoWallet.exportar(listaFrases.toList(), password)
                    context.contentResolver.openOutputStream(uri, "wt")?.use {
                        it.write(contenido.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("No se pudo escribir el archivo")
                }
                Toast.makeText(context, "Respaldo guardado (${listaFrases.size} billeteras)", Toast.LENGTH_LONG).show()
                onDismiss()
            } catch (e: Exception) {
                error = "No se pudo guardar: ${e.message}"
            } finally {
                password.fill('\u0000')
                trabajando = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!trabajando) onDismiss() },
        containerColor = LutiColors.Dialogo,
        title = { Text("EXPORTAR BILLETERAS", color = LutiColors.Cyan, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Se guardan tus ${listaFrases.size} billeteras (frases y claves) en un archivo cifrado. " +
                        "Con ese archivo y esta contraseña las podés restaurar en cualquier teléfono.",
                    color = Color.White, fontSize = 13.sp
                )
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it; error = null },
                    label = { Text("Contraseña del respaldo") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), colors = lutiTextFieldColors(),
                    supportingText = {
                        if (pass.isNotEmpty() && !passOk)
                            Text("Mín. 8 caracteres, una mayúscula, un número y un símbolo", color = LutiColors.Ambar, fontSize = 11.sp)
                    }
                )
                OutlinedTextField(
                    value = pass2, onValueChange = { pass2 = it; error = null },
                    label = { Text("Repetir contraseña") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), colors = lutiTextFieldColors(),
                    isError = pass2.isNotEmpty() && !coinciden,
                    supportingText = {
                        if (pass2.isNotEmpty() && !coinciden) Text("No coinciden", color = LutiColors.Rojo, fontSize = 11.sp)
                    }
                )
                Text(
                    "Si olvidás esta contraseña, el respaldo no se puede abrir. No hay forma de recuperarla.",
                    color = LutiColors.Ambar, fontSize = 11.sp
                )
                error?.let { Text(it, color = LutiColors.Rojo, fontSize = 12.sp) }
                BotonAcento(
                    texto = if (trabajando) "Cifrando..." else "Elegir dónde guardar",
                    onClick = { launcher.launch(RespaldoWallet.nombreArchivo()) },
                    modifier = Modifier.fillMaxWidth(),
                    icono = Icons.Rounded.Save,
                    enabled = passOk && coinciden && !trabajando && listaFrases.isNotEmpty(),
                    cargando = trabajando
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!trabajando) onDismiss() }) { Text("CANCELAR", color = LutiColors.TextoSec) }
        }
    )
}

/**
 * Restaura billeteras desde un archivo de respaldo. Las que ya están en el teléfono se omiten;
 * las existentes no se modifican.
 */
@Composable
fun ImportarRespaldoDialog(
    listaFrases: MutableList<String>,
    onDismiss: () -> Unit,
    onImportadas: (RespaldoWallet.ResultadoAgregar) -> Unit
) {
    val context = LocalContext.current
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }
    val scope = rememberCoroutineScope()
    var uri by remember { mutableStateOf<Uri?>(null) }
    var nombre by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var trabajando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { elegido: Uri? ->
        if (elegido == null) return@rememberLauncherForActivityResult
        uri = elegido
        error = null
        nombre = runCatching {
            context.contentResolver.query(elegido, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Archivo seleccionado"
    }

    AlertDialog(
        onDismissRequest = { if (!trabajando) onDismiss() },
        containerColor = LutiColors.Dialogo,
        title = { Text("IMPORTAR BILLETERAS", color = LutiColors.Cyan, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Elegí un archivo de respaldo de LutiWallet (.${RespaldoWallet.EXTENSION}). " +
                        "Las billeteras que ya tenés no se tocan; solo se agregan las nuevas.",
                    color = Color.White, fontSize = 13.sp
                )
                BotonGlass(
                    if (uri == null) "Elegir archivo" else nombre,
                    { launcher.launch(arrayOf("*/*")) },
                    Modifier.fillMaxWidth(), icono = Icons.Rounded.FileOpen, alto = 50.dp
                )
                OutlinedTextField(
                    value = pass, onValueChange = { pass = it; error = null },
                    label = { Text("Contraseña del respaldo") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp), colors = lutiTextFieldColors(),
                    isError = error != null
                )
                error?.let { Text(it, color = LutiColors.Rojo, fontSize = 12.sp) }
                BotonAcento(
                    texto = if (trabajando) "Descifrando..." else "Restaurar",
                    onClick = {
                        val archivo = uri ?: return@BotonAcento
                        trabajando = true
                        val password = pass.toCharArray()
                        scope.launch {
                            try {
                                val billeteras = withContext(Dispatchers.Default) {
                                    val contenido = context.contentResolver.openInputStream(archivo)?.use {
                                        // Un respaldo pesa unos pocos KB; limitar evita leer archivos gigantes por error
                                        val bytes = it.readBytes()
                                        if (bytes.size > 2_000_000) throw RespaldoWallet.ArchivoInvalido("El archivo no es un respaldo de LutiWallet")
                                        String(bytes, Charsets.UTF_8)
                                    } ?: throw RespaldoWallet.ArchivoInvalido("No se pudo leer el archivo")
                                    RespaldoWallet.importar(contenido, password)
                                }
                                val r = RespaldoWallet.agregarAlTelefono(billeteras, listaFrases, prefsSeguras)
                                pass = ""
                                onImportadas(r)
                            } catch (e: RespaldoWallet.PasswordIncorrecta) {
                                error = "Contraseña incorrecta"
                            } catch (e: RespaldoWallet.ArchivoInvalido) {
                                error = e.message
                            } catch (e: Exception) {
                                error = "No se pudo importar: ${e.message}"
                            } finally {
                                password.fill('\u0000')
                                trabajando = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = uri != null && pass.isNotEmpty() && !trabajando,
                    cargando = trabajando
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (!trabajando) onDismiss() }) { Text("CANCELAR", color = LutiColors.TextoSec) }
        }
    )
}

fun mensajeResultadoImportacion(r: RespaldoWallet.ResultadoAgregar): String = when {
    r.agregadas == 0 && r.yaExistian > 0 -> "Todas las billeteras del respaldo ya estaban en el teléfono"
    r.yaExistian == 0 -> "${r.agregadas} billetera(s) importada(s)"
    else -> "${r.agregadas} importada(s), ${r.yaExistian} ya estaban"
}
