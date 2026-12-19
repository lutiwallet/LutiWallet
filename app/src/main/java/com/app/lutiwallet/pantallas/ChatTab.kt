package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.google.firebase.messaging.FirebaseMessaging
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import java.security.SecureRandom
import androidx.annotation.Keep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.Request

// El secreto nunca se envía directo — se usa como clave HMAC para firmar cada request.
// El servidor valida el HMAC en lugar de comparar el secreto en texto plano.
private const val FCM_HMAC_KEY = "Agu38duebncuJkNBVww"
private const val FCM_ENDPOINT = "https://lutiwallet.com/fcm_send.php"

private fun generarHmacRequest(
    timestamp: Long,
    fcmToken: String,
    title: String,
    body: String,
    senderAddress: String,
    receiverAddress: String
): String {
    val mac = javax.crypto.Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(FCM_HMAC_KEY.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    // Firmar todos los campos del mensaje para evitar manipulación post-interceptación
    val payload = "$timestamp:$fcmToken:$title:$body:$senderAddress:$receiverAddress"
    return Base64.encodeToString(mac.doFinal(payload.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
}

@Keep
data class Mensaje(
    val textoCifrado: String = "",
    val emisor: String = "",
    val receptor: String = "",
    val timestamp: Long = System.currentTimeMillis()
)



// Cifrado/firma de mensajes: ver utils/ChatCrypto.kt (v3, extremo a extremo).
// El esquema anterior (clave derivada de una sal dentro del APK) se eliminó: cualquiera podía descifrarlo.

private fun enviarNotificacionFCM(destino: String, mensaje: String, emisor: String) {
    FirebaseDatabase
        .getInstance("https://lutiwallet-default-rtdb.firebaseio.com/")
        .getReference("tokens")
        .child(destino)
        .get()
        .addOnSuccessListener { snapshot ->
            val fcmToken = snapshot.getValue(String::class.java) ?: run {
                Log.w("LutiChat", "Sin token FCM para $destino")
                return@addOnSuccessListener
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val timestamp = System.currentTimeMillis()
                    val title = "LutiChat: ${emisor.take(4)}...${emisor.takeLast(4)}"
                    val hmac = generarHmacRequest(timestamp, fcmToken, title, mensaje, emisor, destino)
                    val body = FormBody.Builder()
                        .add("hmac", hmac)
                        .add("timestamp", timestamp.toString())
                        .add("fcm_token", fcmToken)
                        .add("title", title)
                        .add("body", mensaje)
                        .add("sender_address", emisor)
                        .add("receiver_address", destino)
                        .build()
                    com.app.lutiwallet.utils.LutiHttpClient.apiClient.newCall(
                        Request.Builder().url(FCM_ENDPOINT).post(body).build()
                    ).execute().close()
                } catch (e: Exception) {
                    Log.e("LutiChat", "Error FCM: ${e.message}")
                }
            }
        }
}


@Composable
fun ChatTab(
    direccionPropia: String = "",
    fraseActiva: String = "",
    firebaseAuthReady: Boolean = false,
    alVolverABilletera: () -> Unit = {}
) {
    val context = LocalContext.current
    val sharedPrefs = com.app.lutiwallet.utils.obtenerPrefsSeguras(context)

    var terminosAceptados by remember {
        mutableStateOf(sharedPrefs.getBoolean("terminos_chat_aceptados", false))
    }

    if (!terminosAceptados) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                ,
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(24.dp).flotante(RoundedCornerShape(26.dp), elevation = 18.dp, glow = LutiColors.Cyan).padding(24.dp)
            ) {
                Box(Modifier.size(64.dp).background(LutiColors.Cyan.copy(0.12f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Lock, null, tint = LutiColors.Cyan, modifier = Modifier.size(30.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    "PRIVACIDAD Y TÉRMINOS",
                    color = LutiColors.Cyan,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Para usar LutiChat, debes aceptar nuestras políticas de uso y privacidad.",
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(24.dp))
                TextButton(onClick = {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://lutiwallet.com/legal.html"))
                    context.startActivity(intent)
                }) {
                    Text("Leer Términos y Condiciones", color = LutiColors.Cyan)
                }
                Spacer(Modifier.height(32.dp))
                BotonAcento("Aceptar y continuar", {
                    sharedPrefs.edit().putBoolean("terminos_chat_aceptados", true).apply()
                    terminosAceptados = true
                }, Modifier.fillMaxWidth())
                TextButton(onClick = alVolverABilletera) {
                    Text("CANCELAR", color = LutiColors.TextoSec)
                }
            }
        }
    } else {
        if (!firebaseAuthReady) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    ,
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = LutiColors.Cyan)
                    Text("Conectando...", color = LutiColors.TextoSec, fontSize = 13.sp)
                }
            }
        } else {
            PantallaPrincipalChat(direccionPropia, fraseActiva)
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PantallaPrincipalChat(direccionPropia: String, fraseActiva: String) {
    val context = LocalContext.current


    val sharedPrefs = remember(direccionPropia) {
        com.app.lutiwallet.utils.obtenerPrefsSeguras(context)
    }


    var mostrarMenuBloqueados by remember { mutableStateOf(false) }
    var mensajeInput by remember { mutableStateOf("") }
    var destinoInput by remember { mutableStateOf("") }
    var inputNuevoContacto by remember { mutableStateOf("") }
    var mostrarMenuContacto by remember { mutableStateOf(false) }
    var contactoSeleccionado by remember { mutableStateOf("") }
    var mostrarDialogoAlias by remember { mutableStateOf(false) }
    var aliasInput by remember { mutableStateOf("") }

    val todosLosMensajes = remember { mutableStateListOf<Mensaje>() }
    /** Texto ya verificado/descifrado de cada mensaje (clave = contenido sellado). */
    val textosAbiertos = remember { mutableStateMapOf<String, String>() }

    // Clave de la wallet activa para firmar y descifrar. Se borra de memoria al salir del chat.
    val miClave = remember(fraseActiva, direccionPropia) {
        runCatching { com.app.lutiwallet.SolanaUtils.clavePrivada(fraseActiva) }.getOrNull()?.takeIf { k ->
            val pub = ByteArray(32)
            org.bouncycastle.math.ec.rfc8032.Ed25519.generatePublicKey(k, 0, pub, 0)
            io.github.novacrypto.base58.Base58.base58Encode(pub) == direccionPropia
        }
    }
    DisposableEffect(miClave) { onDispose { miClave?.fill(0) } }
    /** Solo cuentan mensajes con firma válida del emisor (anti-suplantación). */
    fun firmado(m: Mensaje) = com.app.lutiwallet.utils.ChatCrypto.firmaValida(m.textoCifrado, m.emisor, m.receptor, m.timestamp)
    val contactosMap = remember(direccionPropia) {
        mutableStateMapOf<String, String>().also { map ->
            sharedPrefs.all.filterKeys { it.startsWith("alias_") }.forEach { (k, v) ->
                map[k.removePrefix("alias_")] = v.toString()
            }
        }
    }

    val dbContactos = remember(direccionPropia) {
        FirebaseDatabase
            .getInstance("https://lutiwallet-default-rtdb.firebaseio.com/")
            .getReference("contacts")
            .child(direccionPropia)
    }

    // Cargar contactos desde Firebase (solo cuando auth está lista)
    LaunchedEffect(direccionPropia) {
        dbContactos.get().addOnSuccessListener { snapshot ->
            snapshot.children.forEach { child ->
                val addr = child.key ?: return@forEach
                val alias = child.getValue(String::class.java) ?: addr.take(6)
                contactosMap[addr] = alias
                sharedPrefs.edit().putString("alias_$addr", alias).apply()
            }
        }
    }
    val solicitudesPendientes = remember { mutableStateListOf<String>() }
    val mensajesSinLeer = remember { mutableStateListOf<String>() }

    val db = FirebaseDatabase
        .getInstance("https://lutiwallet-default-rtdb.firebaseio.com/")
        .getReference("chats")


    LaunchedEffect(direccionPropia) {
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                Log.d("LutiChat", "Token FCM obtenido OK")
                FirebaseDatabase
                    .getInstance("https://lutiwallet-default-rtdb.firebaseio.com/")
                    .getReference("tokens")
                    .child(direccionPropia)
                    .setValue(token)
                    .addOnFailureListener { e ->
                        Log.e("LutiChat", "Error escribiendo token en RTDB: ${e.message}")
                    }
            }
            .addOnFailureListener { e ->
                Log.e("LutiChat", "Error obteniendo token FCM: ${e.javaClass.simpleName} — ${e.message}")
            }
    }

    DisposableEffect(direccionPropia) {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                snapshot.children.forEach { child ->
                    val m = child.getValue(Mensaje::class.java)
                    if (m != null && m.receptor == direccionPropia && firmado(m)) {
                        val estaBloqueado = sharedPrefs.getBoolean("rechazado_${m.emisor}", false)
                        val ultimoVisto = sharedPrefs.getLong("ultimo_visto_${m.emisor}", 0L)
                        val esMensajeNuevo = m.timestamp > ultimoVisto

                        if (!estaBloqueado && !contactosMap.containsKey(m.emisor) && !solicitudesPendientes.contains(m.emisor)) {
                            solicitudesPendientes.add(m.emisor)
                        }

                        if (contactosMap.containsKey(m.emisor) &&
                            destinoInput != m.emisor &&
                            esMensajeNuevo &&
                            !mensajesSinLeer.contains(m.emisor)) {
                            mensajesSinLeer.add(m.emisor)
                        }
                    }
                }
            }
            override fun onCancelled(error: DatabaseError) { Log.e("LutiChat", "Firebase error: ${error.code} — ${error.message}") }
        }
        db.child("privados").addValueEventListener(listener)
        onDispose { db.child("privados").removeEventListener(listener) }
    }

    LaunchedEffect(Unit) {
        val tiempoCorte = System.currentTimeMillis() - (48 * 60 * 60 * 1000)

        db.child("privados").orderByChild("timestamp").endAt(tiempoCorte.toDouble())
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    snapshot.children.forEach { it.ref.removeValue() }
                }
                override fun onCancelled(error: DatabaseError) { Log.e("LutiChat", "Firebase error: ${error.code} — ${error.message}") }
            })

        db.child("GLOBAL_ES").orderByChild("timestamp").endAt(tiempoCorte.toDouble())
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    snapshot.children.forEach { it.ref.removeValue() }
                }
                override fun onCancelled(error: DatabaseError) { Log.e("LutiChat", "Firebase error: ${error.code} — ${error.message}") }
            })

        db.child("GLOBAL_EN").orderByChild("timestamp").endAt(tiempoCorte.toDouble())
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    snapshot.children.forEach { it.ref.removeValue() }
                }
                override fun onCancelled(error: DatabaseError) { Log.e("LutiChat", "Firebase error: ${error.code} — ${error.message}") }
            })
    }

    DisposableEffect(destinoInput, direccionPropia) {
        var activeListener: ValueEventListener? = null
        var activePath: String? = null

        if (destinoInput.isNotEmpty()) {
            mensajesSinLeer.remove(destinoInput)
            sharedPrefs.edit().putLong("ultimo_visto_$destinoInput", System.currentTimeMillis()).apply()

            val path = if (destinoInput.startsWith("GLOBAL_")) destinoInput else "privados"
            activePath = path

            activeListener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    todosLosMensajes.clear()
                    snapshot.children.forEach { child ->
                        val m = child.getValue(Mensaje::class.java)
                        if (m != null && miClave != null) {
                            if (path.startsWith("GLOBAL_") || m.receptor == direccionPropia || m.emisor == direccionPropia) {
                                val texto = textosAbiertos[m.textoCifrado]
                                    ?: com.app.lutiwallet.utils.ChatCrypto.abrir(m.textoCifrado, m.emisor, m.receptor, m.timestamp, miClave, direccionPropia)
                                if (texto != null) {   // sin firma válida o ilegible → se descarta
                                    textosAbiertos[m.textoCifrado] = texto
                                    todosLosMensajes.add(m)
                                }
                            }
                        }
                    }
                }
                override fun onCancelled(error: DatabaseError) { Log.e("LutiChat", "Firebase error: ${error.code} — ${error.message}") }
            }
            db.child(path).addValueEventListener(activeListener!!)
        }

        onDispose {
            activeListener?.let { activePath?.let { p -> db.child(p).removeEventListener(it) } }
            todosLosMensajes.clear()
        }
    }


    // ── Envío (misma lógica de siempre: privados cifrados, salas públicas en claro) ──
    fun enviarMensaje() {
        if (mensajeInput.isBlank() || destinoInput.isBlank()) return
        val clave = miClave ?: return
        val esSala = destinoInput.startsWith("GLOBAL_")
        val ts = System.currentTimeMillis()
        val contenido = runCatching {
            com.app.lutiwallet.utils.ChatCrypto.sellar(mensajeInput.trim(), clave, direccionPropia, destinoInput, ts)
        }.getOrNull() ?: return
        db.child(if (esSala) destinoInput else "privados").push().setValue(Mensaje(contenido, direccionPropia, destinoInput, ts))
        if (!esSala) enviarNotificacionFCM(destinoInput, "Nuevo mensaje privado", direccionPropia)
        mensajeInput = ""
    }

    // Atrás desde una conversación vuelve a la bandeja
    androidx.activity.compose.BackHandler(enabled = destinoInput.isNotBlank()) { destinoInput = "" }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (destinoInput.isBlank()) {
            // ════════════════ BANDEJA ════════════════
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "LutiChat", fontSize = 26.sp, fontWeight = FontWeight.Black,
                                style = androidx.compose.ui.text.TextStyle(brush = LutiColors.Acento)
                            )
                            Text("Cuenta ${direccionPropia.take(4)}…${direccionPropia.takeLast(4)}", color = LutiColors.TextoSec, fontSize = 11.sp)
                        }
                        BotonCircular(onClick = { mostrarMenuBloqueados = true }) {
                            Icon(Icons.Default.Settings, "Bloqueados", tint = LutiColors.Cyan, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Nuevo chat por dirección
                item {
                    val dir = inputNuevoContacto.trim()
                    val esValido = com.app.lutiwallet.SolanaUtils.isValidAddress(dir) && dir != direccionPropia
                    val yaEsContacto = contactosMap.containsKey(dir)
                    OutlinedTextField(
                        value = inputNuevoContacto,
                        onValueChange = { inputNuevoContacto = it },
                        placeholder = { Text("Nuevo chat: pegá una dirección de Solana", color = LutiColors.TextoSec, fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Rounded.PersonAdd, null, tint = LutiColors.Cyan) },
                        trailingIcon = {
                            if (esValido) {
                                IconButton(onClick = {
                                    if (yaEsContacto) {
                                        destinoInput = dir; inputNuevoContacto = ""
                                    } else {
                                        contactoSeleccionado = dir
                                        destinoInput = dir
                                        mostrarDialogoAlias = true
                                    }
                                }) {
                                    Box(Modifier.size(32.dp).background(LutiColors.Acento, CircleShape), contentAlignment = Alignment.Center) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Abrir chat", tint = Color(0xFF05060B), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        },
                        singleLine = true,
                        isError = dir.length > 10 && !esValido,
                        modifier = Modifier.fillMaxWidth().flotante(RoundedCornerShape(20.dp), elevation = 8.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = lutiTextFieldColors()
                    )
                }

                // Solicitudes
                if (solicitudesPendientes.isNotEmpty()) {
                    item { TituloSeccion("Solicitudes (${solicitudesPendientes.size})") }
                    items(solicitudesPendientes.toList(), key = { "s_$it" }) { remitente ->
                        Row(
                            Modifier.fillMaxWidth().flotante(RoundedCornerShape(18.dp), elevation = 10.dp, glow = LutiColors.Ambar).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AvatarChat(remitente, remitente.take(2), 40)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${remitente.take(4)}…${remitente.takeLast(4)}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Quiere chatear con vos", color = LutiColors.TextoSec, fontSize = 11.sp)
                            }
                            IconButton(onClick = {
                                solicitudesPendientes.remove(remitente)
                                sharedPrefs.edit().putBoolean("rechazado_$remitente", true).apply()
                            }) { Icon(Icons.Rounded.Block, "Bloquear", tint = LutiColors.TextoSec, modifier = Modifier.size(20.dp)) }
                            IconButton(onClick = { solicitudesPendientes.remove(remitente) }) {
                                Icon(Icons.Default.Close, "Ignorar", tint = LutiColors.Rojo, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = {
                                solicitudesPendientes.remove(remitente)
                                val alias = remitente.take(6)
                                contactosMap[remitente] = alias
                                sharedPrefs.edit().putString("alias_$remitente", alias).apply()
                                dbContactos.child(remitente).setValue(alias)
                            }) {
                                Box(Modifier.size(32.dp).background(LutiColors.Verde.copy(0.18f), CircleShape), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Check, "Aceptar", tint = LutiColors.Verde, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                // Salas públicas
                item { Spacer(Modifier.height(2.dp)); TituloSeccion("Salas públicas") }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(Triple("GLOBAL_ES", "Español", "🇪🇸"), Triple("GLOBAL_EN", "English", "🌎")).forEach { (id, nombre, emoji) ->
                            Row(
                                Modifier.weight(1f).flotante(RoundedCornerShape(18.dp), elevation = 10.dp, glow = LutiColors.Cyan)
                                    .clickable { destinoInput = id }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(emoji, fontSize = 22.sp)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(nombre, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Text("Sala global", color = LutiColors.TextoSec, fontSize = 10.sp)
                                }
                            }
                        }
                    }
                }

                // Contactos
                item { Spacer(Modifier.height(2.dp)); TituloSeccion("Contactos (${contactosMap.size})") }
                if (contactosMap.isEmpty()) {
                    item {
                        Text(
                            "Todavía no tenés contactos. Pegá una dirección arriba para empezar un chat privado.",
                            color = LutiColors.TextoSec, fontSize = 12.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(20.dp)
                        )
                    }
                }
                val ordenContactos = contactosMap.keys.sortedWith(compareByDescending<String> { mensajesSinLeer.contains(it) }.thenBy { contactosMap[it]?.lowercase() })
                items(ordenContactos, key = { "c_$it" }) { addr ->
                    val nombre = contactosMap[addr] ?: addr.take(6)
                    val nuevo = mensajesSinLeer.contains(addr)
                    Row(
                        Modifier.fillMaxWidth()
                            .flotante(RoundedCornerShape(18.dp), elevation = if (nuevo) 14.dp else 8.dp, glow = if (nuevo) LutiColors.Cyan else LutiColors.Violeta)
                            .combinedClickable(
                                onClick = { destinoInput = addr; mensajesSinLeer.remove(addr) },
                                onLongClick = { contactoSeleccionado = addr; mostrarMenuContacto = true }
                            )
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AvatarChat(addr, nombre, 44)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(nombre, color = Color.White, fontWeight = if (nuevo) FontWeight.Black else FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                            Text(
                                if (nuevo) "Mensaje nuevo" else "${addr.take(4)}…${addr.takeLast(4)}",
                                color = if (nuevo) LutiColors.Cyan else LutiColors.TextoSec, fontSize = 11.sp
                            )
                        }
                        if (nuevo) Box(Modifier.size(10.dp).background(LutiColors.Cyan, CircleShape))
                        IconButton(onClick = { contactoSeleccionado = addr; mostrarMenuContacto = true }) {
                            Icon(Icons.Rounded.MoreVert, "Opciones", tint = LutiColors.TextoSec, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                item {
                    Text(
                        "Los mensajes se borran automáticamente a las 48 horas.",
                        color = LutiColors.TextoSec.copy(0.7f), fontSize = 10.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
            }
        } else {
            // ════════════════ CONVERSACIÓN ════════════════
            val esSala = destinoInput.startsWith("GLOBAL_")
            val nombreChat = when (destinoInput) {
                "GLOBAL_ES" -> "Sala Español"
                "GLOBAL_EN" -> "Sala English"
                else -> contactosMap[destinoInput] ?: "${destinoInput.take(4)}…${destinoInput.takeLast(4)}"
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
                    .flotante(RoundedCornerShape(20.dp), elevation = 10.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { destinoInput = "" }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver", tint = Color.White)
                }
                if (esSala) {
                    Box(Modifier.size(38.dp).background(LutiColors.Cyan.copy(0.15f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Public, null, tint = LutiColors.Cyan, modifier = Modifier.size(20.dp))
                    }
                } else AvatarChat(destinoInput, nombreChat, 38)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(nombreChat, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (esSala) Icons.Rounded.Groups else Icons.Rounded.Lock, null, tint = LutiColors.TextoSec, modifier = Modifier.size(11.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (esSala) "Sala pública · todos ven los mensajes" else "Privado y cifrado · se borra a las 48 h", color = LutiColors.TextoSec, fontSize = 10.sp)
                    }
                }
                if (!esSala) {
                    IconButton(onClick = { contactoSeleccionado = destinoInput; mostrarMenuContacto = true }) {
                        Icon(Icons.Rounded.MoreVert, "Opciones", tint = LutiColors.TextoSec)
                    }
                }
            }

            val chatFiltrado = todosLosMensajes.filter { textosAbiertos.containsKey(it.textoCifrado) }.sortedByDescending { it.timestamp }.filter {
                if (esSala) it.receptor == destinoInput
                else (it.receptor == destinoInput && it.emisor == direccionPropia) ||
                        (it.receptor == direccionPropia && it.emisor == destinoInput)
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                reverseLayout = true
            ) {
                if (chatFiltrado.isEmpty()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("👋", fontSize = 36.sp)
                            Spacer(Modifier.height(8.dp))
                            Text("Aún no hay mensajes.\nEscribí algo para empezar.", color = LutiColors.TextoSec, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    // reverseLayout: el índice 0 es el más nuevo. Se agrupan mensajes seguidos del mismo autor.
                    items(chatFiltrado.size) { i ->
                        val msg = chatFiltrado[i]
                        val anterior = chatFiltrado.getOrNull(i + 1)   // mensaje de arriba (más viejo)
                        val esMio = msg.emisor == direccionPropia
                        val texto = textosAbiertos[msg.textoCifrado].orEmpty()
                        val nuevoDia = anterior == null || diaDe(anterior.timestamp) != diaDe(msg.timestamp)
                        val primeroDelGrupo = nuevoDia || anterior?.emisor != msg.emisor
                        Column {
                            if (nuevoDia) SeparadorDia(msg.timestamp)
                            if (primeroDelGrupo) Spacer(Modifier.height(6.dp))
                            ChatBubble(
                                msg, esMio, texto,
                                nombreEmisor = if (esSala && !esMio && primeroDelGrupo) (contactosMap[msg.emisor] ?: "${msg.emisor.take(4)}…${msg.emisor.takeLast(4)}") else null
                            )
                        }
                    }
                }
            }

            // Barra de escritura
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
                    .flotante(RoundedCornerShape(26.dp), elevation = 12.dp, glow = LutiColors.Cyan)
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = mensajeInput,
                    onValueChange = { if (it.length <= 1000) mensajeInput = it },
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(LutiColors.Cyan),
                    maxLines = 5,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                    decorationBox = { inner ->
                        if (mensajeInput.isEmpty()) Text("Escribí un mensaje…", color = LutiColors.TextoSec, fontSize = 15.sp)
                        inner()
                    }
                )
                Spacer(Modifier.width(6.dp))
                val puedeEnviar = mensajeInput.isNotBlank()
                Box(
                    Modifier.size(42.dp).clip(CircleShape)
                        .background(if (puedeEnviar) LutiColors.Acento else androidx.compose.ui.graphics.SolidColor(Color.White.copy(0.08f)))
                        .clickable(enabled = puedeEnviar) { enviarMensaje() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Send, "Enviar", tint = if (puedeEnviar) Color(0xFF05060B) else LutiColors.TextoSec, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    if (mostrarMenuBloqueados) {
        DialogoUsuariosBloqueados(
            sharedPrefs = sharedPrefs,
            onDismiss = { mostrarMenuBloqueados = false }
        )
    }

    if (mostrarMenuContacto) {
        AlertDialog(
            onDismissRequest = { mostrarMenuContacto = false },
            containerColor = LutiColors.Dialogo,
            title = {
                Text("GESTIONAR CONTACTO",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White)
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Dirección: ${contactoSeleccionado.take(8)}...", color = LutiColors.TextoSec, fontSize = 12.sp)
                    Spacer(Modifier.height(16.dp))

                    Button(
                        onClick = {
                            aliasInput = contactosMap[contactoSeleccionado] ?: ""
                            mostrarDialogoAlias = true
                            mostrarMenuContacto = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan.copy(0.1f)),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text("Editar Apodo", color = LutiColors.Cyan) }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = {
                            contactosMap.remove(contactoSeleccionado)
                            sharedPrefs.edit().remove("alias_$contactoSeleccionado").apply()
                            dbContactos.child(contactoSeleccionado).removeValue()
                            if (destinoInput == contactoSeleccionado) destinoInput = ""
                            mostrarMenuContacto = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(0.05f)),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text("Eliminar de la lista", color = Color.White) }

                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = {
                            sharedPrefs.edit().putBoolean("rechazado_$contactoSeleccionado", true).apply()
                            contactosMap.remove(contactoSeleccionado)
                            sharedPrefs.edit().remove("alias_$contactoSeleccionado").apply()
                            dbContactos.child(contactoSeleccionado).removeValue()
                            if (destinoInput == contactoSeleccionado) destinoInput = ""
                            mostrarMenuContacto = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Red.copy(0.2f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Rounded.Block, null, tint = Color.Red, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Bloquear y Reportar", color = Color.Red)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { mostrarMenuContacto = false }) { Text("CERRAR", color = LutiColors.TextoSec) } }
        )
    }

    if (mostrarDialogoAlias) {
        AlertDialog(
            onDismissRequest = { mostrarDialogoAlias = false },
            containerColor = LutiColors.Dialogo,
            title = { Text("Nombre del contacto", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    placeholder = { Text("Ej: Inversor SOL") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = lutiTextFieldColors()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = contactoSeleccionado.ifEmpty { destinoInput }
                    val n = aliasInput.ifBlank { target.take(6) }
                    contactosMap[target] = n
                    sharedPrefs.edit().putString("alias_$target", n).apply()
                    dbContactos.child(target).setValue(n)
                    mostrarDialogoAlias = false
                    contactoSeleccionado = ""
                    aliasInput = ""
                    inputNuevoContacto = ""
                }) { Text("Guardar", color = LutiColors.Cyan) }
            }
        )
    }
}

@Composable
fun DialogoUsuariosBloqueados(sharedPrefs: android.content.SharedPreferences, onDismiss: () -> Unit) {

    val bloqueados = sharedPrefs.all.filterKeys { it.startsWith("rechazado_") && sharedPrefs.getBoolean(it, false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LutiColors.Dialogo,
        title = { Text("Usuarios Bloqueados", color = Color.White) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                if (bloqueados.isEmpty()) {
                    item { Text("No tienes usuarios bloqueados.", color = LutiColors.TextoSec) }
                } else {
                    items(bloqueados.keys.toList()) { key ->
                        val address = key.removePrefix("rechazado_")
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(address.take(12) + "...", color = Color.White, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                sharedPrefs.edit().remove(key).apply()
                                onDismiss()
                            }) {
                                Text("DESBLOQUEAR", color = LutiColors.Cyan, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("CERRAR", color = LutiColors.Cyan) }
        }
    )
}


@Composable
fun ChatBubble(msg: Mensaje, esMio: Boolean, texto: String, nombreEmisor: String? = null) {
    val hora = remember(msg.timestamp) { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(msg.timestamp)) }
    Box(Modifier.fillMaxWidth(), contentAlignment = if (esMio) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 290.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (esMio) 18.dp else 4.dp, bottomEnd = if (esMio) 4.dp else 18.dp))
                .background(
                    if (esMio) androidx.compose.ui.graphics.Brush.linearGradient(listOf(LutiColors.Cyan.copy(0.32f), LutiColors.Violeta.copy(0.32f)))
                    else androidx.compose.ui.graphics.SolidColor(LutiColors.Superficie.copy(0.9f))
                )
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp)
        ) {
            if (nombreEmisor != null) Text(nombreEmisor, color = LutiColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(texto, color = Color.White, fontSize = 15.sp)
            Text(hora, color = Color.White.copy(0.5f), fontSize = 10.sp, modifier = Modifier.align(Alignment.End))
        }
    }
}

/** Avatar circular con iniciales y un color estable por dirección. */
@Composable
fun AvatarChat(direccion: String, nombre: String, tam: Int) {
    val colores = listOf(LutiColors.Cyan, LutiColors.Violeta, LutiColors.Rosa, LutiColors.Verde, LutiColors.Ambar)
    val c = colores[(direccion.hashCode() and 0x7fffffff) % colores.size]
    Box(
        Modifier.size(tam.dp).clip(CircleShape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(c.copy(0.9f), c.copy(0.45f)))),
        contentAlignment = Alignment.Center
    ) {
        Text(nombre.trim().take(2).uppercase(), color = Color(0xFF05060B), fontWeight = FontWeight.Black, fontSize = (tam * 0.36f).sp)
    }
}

private fun diaDe(ts: Long): Int {
    val c = java.util.Calendar.getInstance().apply { timeInMillis = ts }
    return c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR)
}

@Composable
private fun SeparadorDia(ts: Long) {
    val hoy = diaDe(System.currentTimeMillis())
    val texto = when (diaDe(ts)) {
        hoy -> "Hoy"
        diaDe(System.currentTimeMillis() - 86_400_000L) -> "Ayer"
        else -> java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.getDefault()).format(java.util.Date(ts))
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(texto, color = LutiColors.TextoSec, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.background(Color.White.copy(0.06f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
    }
}
