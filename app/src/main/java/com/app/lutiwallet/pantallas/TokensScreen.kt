package com.app.lutiwallet.pantallas

import com.app.lutiwallet.ui.theme.*
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.app.lutiwallet.modelo.Token
import com.app.lutiwallet.modelo.TOKENS_POPULARES
import com.app.lutiwallet.modelo.Transaccion
import com.app.lutiwallet.modelo.cargarHistorialDesdeDisco
import com.app.lutiwallet.utils.*
import kotlinx.coroutines.delay
import com.app.lutiwallet.viewmodel.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.app.lutiwallet.SolanaManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokensScreen(
    viewModel: WalletViewModel,
    direccionActiva: String,
    fraseActiva: String,
    textos: Map<String, String> = emptyMap(),
    onEnviarToken: (Token) -> Unit,
    onRecibirToken: (Token) -> Unit,
    /** Token a enviar elegido desde la pestaña Billetera. */
    envioInicial: Token? = null,
    onEnvioInicialUsado: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }
    val clipboardManager = LocalClipboardManager.current

    val tokens by viewModel.tokens.collectAsStateWithLifecycle()
    val totalUsd by viewModel.totalUsd.collectAsStateWithLifecycle()
    val precioDolarCrypto by viewModel.precioDolarCrypto.collectAsStateWithLifecycle()
    val cargandoTokens by viewModel.cargandoTokens.collectAsStateWithLifecycle()
    var tokenEnEsperaDeQR by remember { mutableStateOf<Token?>(null) }

    val historialTotal = remember {
        mutableStateListOf<Transaccion>().apply {
            addAll(cargarHistorialDesdeDisco(context))
        }
    }

    var busqueda by remember { mutableStateOf("") }
    var resultadosBusqueda by remember { mutableStateOf<List<Token>>(emptyList()) }
    var buscando by remember { mutableStateOf(false) }
    var tokenParaSwap by remember { mutableStateOf<Token?>(null) }
    var swapVender by remember { mutableStateOf(false) }
    var tokenDetalle by remember { mutableStateOf<Token?>(null) }
    var pestanaLista by remember { mutableStateOf(0) }
    var tokenParaRecibir by remember { mutableStateOf<Token?>(null) }
    var tokenParaEnviar by remember { mutableStateOf<Token?>(null) }
    var tokenParaSeleccionarEnvio by remember { mutableStateOf<Token?>(null) }
    var mostrarCamaraEnvio by remember { mutableStateOf(false) }
    var destinoEscaneado by remember { mutableStateOf("") }
    var fiatSeleccionada by remember { mutableStateOf(prefsSeguras.getString("fiat_pref", "ARS") ?: "ARS") }
    var favoritosActuales by remember { mutableStateOf(obtenerFavoritos(context)) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val factor = obtenerFactorFiat(fiatSeleccionada, precioDolarCrypto)
    val totalFiat = totalUsd * factor

    // Función centralizada para manejar favoritos
    fun toggleFavoritoConToken(token: Token) {
        toggleFavorito(context, token.mintAddress)
        guardarTokenFavorito(context, token)
        favoritosActuales = obtenerFavoritos(context)
    }

    LaunchedEffect(direccionActiva) {
        viewModel.refreshTokens(direccionActiva)
    }
    LaunchedEffect(envioInicial) {
        envioInicial?.let { t ->
            tokenParaSeleccionarEnvio = tokens.firstOrNull { it.mintAddress == t.mintAddress } ?: t
            onEnvioInicialUsado()
        }
    }

    // Búsqueda con debounce: espera a que el usuario deje de tipear (evita resultados desordenados)
    LaunchedEffect(busqueda) {
        if (busqueda.trim().length >= 2) {
            buscando = true
            delay(350)
            resultadosBusqueda = JupiterManager.buscarTokensPorNombre(busqueda.trim())
            buscando = false
        } else {
            resultadosBusqueda = emptyList()
            buscando = false
        }
    }

    // Precios de favoritos/populares (no vienen con la wallet) para mostrarlos en la lista
    val tokensFavoritos = run {
        val pop = TOKENS_POPULARES.filter { favoritosActuales.contains(it.mintAddress) && !it.esSOL }
        val custom = obtenerTokensFavoritos(context).filter { c ->
            favoritosActuales.contains(c.mintAddress) && pop.none { it.mintAddress == c.mintAddress }
        }
        pop + custom
    }
    val populares = remember { TOKENS_POPULARES.filter { !it.esSOL } }
    var preciosExtra by remember { mutableStateOf<Map<String, Pair<Double, Double>>>(emptyMap()) }
    LaunchedEffect(favoritosActuales, tokens.size) {
        val mints = (tokensFavoritos + populares).map { it.mintAddress }
            .filter { m -> tokens.none { it.mintAddress == m && it.precioUsd > 0 } }.distinct()
        if (mints.isEmpty()) return@LaunchedEffect
        val precios = runCatching { JupiterManager.obtenerPrecios(mints) }.getOrDefault(emptyMap())
        val cambios = runCatching { JupiterManager.obtenerCambios24h(mints) }.getOrDefault(emptyMap())
        preciosExtra = preciosExtra + mints.associateWith { (precios[it] ?: 0.0) to (cambios[it] ?: 0.0) }
    }
    /** Mismo token pero con saldo/precio de la wallet si lo tenés, o con el precio descargado. */
    fun completar(t: Token): Token = tokens.firstOrNull { it.mintAddress == t.mintAddress }
        ?: preciosExtra[t.mintAddress]?.let { (p, c) -> t.copy(precioUsd = if (t.precioUsd > 0) t.precioUsd else p, cambio24h = if (t.cambio24h != 0.0) t.cambio24h else c) }
        ?: t

    Column(modifier = Modifier.fillMaxSize()) {
      Column(Modifier.padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(16.dp))
        TituloSeccion(textos["mis_tokens"] ?: "MIS TOKENS")
        Spacer(Modifier.height(6.dp))
        Text("$ ${totalFiat.format(2)} $fiatSeleccionada", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 1)
        Text(
            "≈ u$ ${totalUsd.format(2)} USD", fontSize = 12.sp, color = LutiColors.Cyan, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp).background(LutiColors.Cyan.copy(0.1f), RoundedCornerShape(20.dp)).padding(horizontal = 10.dp, vertical = 3.dp)
        )
        Spacer(Modifier.height(16.dp))

        OutlinedTextField(
            value = busqueda,
            onValueChange = { query -> busqueda = query },
            placeholder = { Text(textos["buscar_placeholder"] ?: "Buscar token por nombre o mint...", color = LutiColors.TextoSec, fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = LutiColors.Cyan) },
            trailingIcon = if (busqueda.isNotEmpty()) { { IconButton(onClick = { busqueda = "" }) { Icon(Icons.Rounded.Close, "Borrar", tint = LutiColors.TextoSec) } } } else null,
            modifier = Modifier.fillMaxWidth().flotante(RoundedCornerShape(20.dp), elevation = 10.dp),
            shape = RoundedCornerShape(20.dp),
            colors = lutiTextFieldColors(),
            singleLine = true
        )

        if (busqueda.length < 2) {
            Spacer(Modifier.height(12.dp))
            // Pestañas: una sección a la vez en vez de una lista larga
            val pestanas = listOf(
                "${textos["en_wallet"]?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Mis tokens"} (${tokens.size})",
                "${textos["favoritos"]?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Favoritos"} (${tokensFavoritos.size})",
                textos["populares"]?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Populares"
            )
            Row(
                Modifier.fillMaxWidth().flotante(RoundedCornerShape(16.dp), elevation = 6.dp).padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                pestanas.forEachIndexed { i, txt ->
                    val sel = i == pestanaLista
                    Box(
                        Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(12.dp))
                            .then(if (sel) Modifier.background(LutiColors.Acento) else Modifier)
                            .clickable { pestanaLista = i },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(txt, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                            color = if (sel) Color(0xFF05060B) else LutiColors.TextoSec)
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        if (cargandoTokens) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(2.dp)),
                color = LutiColors.Cyan, trackColor = Color.Transparent
            )
        }
      }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)
        ) {
            val abrir: (Token) -> Unit = { t -> tokenDetalle = completar(t) }
            if (busqueda.length >= 2) {
                if (buscando) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = LutiColors.Cyan, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                        }
                    }
                } else if (resultadosBusqueda.isNotEmpty()) {
                    item { TituloSeccion(textos["resultados"] ?: "RESULTADOS") }
                    items(resultadosBusqueda, key = { "b_" + it.mintAddress }) { token ->
                        FilaToken(completar(token), factor, fiatSeleccionada, favoritosActuales.contains(token.mintAddress),
                            { toggleFavoritoConToken(token) }) { abrir(token) }
                    }
                } else {
                    item { Text("${textos["sin_resultados"] ?: "Sin resultados para"} \"$busqueda\"", color = LutiColors.TextoSec, fontSize = 13.sp, modifier = Modifier.padding(16.dp)) }
                }
            } else {
                val lista: List<Token> = when (pestanaLista) {
                    0 -> tokens
                    1 -> tokensFavoritos.map { completar(it) }
                    else -> populares.map { completar(it) }
                }
                if (lista.isEmpty()) {
                    item {
                        Text(
                            when (pestanaLista) {
                                0 -> if (cargandoTokens) "Cargando tus tokens..." else "Todavía no tenés tokens. Comprá desde Populares."
                                1 -> "Tocá la estrella de un token para agregarlo a favoritos."
                                else -> ""
                            },
                            color = LutiColors.TextoSec, fontSize = 13.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(24.dp)
                        )
                    }
                }
                items(lista, key = { "l${pestanaLista}_" + it.mintAddress }) { token ->
                    FilaToken(token, factor, fiatSeleccionada, favoritosActuales.contains(token.mintAddress),
                        { toggleFavoritoConToken(token) }) { abrir(token) }
                }
            }
        }
    }

    // Detalle con gráfico
    if (tokenDetalle != null) {
        val token = tokenDetalle!!
        TokenDetalleScreen(
            token = token,
            fiat = fiatSeleccionada,
            esFavorito = favoritosActuales.contains(token.mintAddress),
            historialToken = historialTotal.filter { tx ->
                tx.tokenSymbol == token.symbol || (tx.esSwap && tx.tokenSymbolDestino == token.symbol)
            }.take(8),
            onToggleFavorito = { toggleFavoritoConToken(token) },
            onComprar = { tokenDetalle = null; swapVender = false; tokenParaSwap = token },
            onVender = { tokenDetalle = null; swapVender = true; tokenParaSwap = token },
            onEnviar = {
                tokenDetalle = null
                if (token.esSOL) tokenParaEnviar = token else tokenParaSeleccionarEnvio = token
            },
            onRecibir = { tokenDetalle = null; tokenParaRecibir = token },
            onDismiss = { tokenDetalle = null }
        )
    }

    // BottomSheet
    if (tokenParaSeleccionarEnvio != null) {
        val token = tokenParaSeleccionarEnvio!!
        ModalBottomSheet(
            onDismissRequest = { tokenParaSeleccionarEnvio = null },
            sheetState = sheetState,
            containerColor = LutiColors.Dialogo,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(modifier = Modifier.width(40.dp).height(4.dp).background(Color.White.copy(0.2f), CircleShape))
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ImagenToken(symbol = token.symbol, mintAddress = token.mintAddress, logoUrl = token.logoUrl, size = 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Enviar ${token.symbol}", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                        Text("Balance: ${token.balance.format(6)}", color = LutiColors.TextoSec, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text("¿Cómo querés ingresar la dirección?", color = LutiColors.TextoSec, fontSize = 13.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(
                        modifier = Modifier.weight(1f).aspectRatio(1f)
                            .flotante(RoundedCornerShape(22.dp))
                            .clickable { tokenParaSeleccionarEnvio = null; mostrarCamaraEnvio = true; tokenEnEsperaDeQR = token }
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(Modifier.size(64.dp).background(LutiColors.Cyan.copy(0.15f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.QrCodeScanner, null, tint = LutiColors.Cyan, modifier = Modifier.size(36.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Escanear QR", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text("Apuntá la cámara al código QR", color = LutiColors.TextoSec, fontSize = 11.sp, textAlign = TextAlign.Center)
                    }
                    Column(
                        modifier = Modifier.weight(1f).aspectRatio(1f)
                            .flotante(RoundedCornerShape(22.dp))
                            .clickable { tokenParaSeleccionarEnvio = null; destinoEscaneado = ""; tokenParaEnviar = token }
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(Modifier.size(64.dp).background(Color.White.copy(0.1f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Edit, null, tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Ingresar manual", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text("Escribí o pegá la dirección", color = LutiColors.TextoSec, fontSize = 11.sp, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }

    // Cámara QR
    if (mostrarCamaraEnvio) {
        Dialog(onDismissRequest = { mostrarCamaraEnvio = false }) {
            Box(modifier = Modifier.size(350.dp).clip(RoundedCornerShape(28.dp)).background(Color.Black)) {
                com.app.lutiwallet.QRScannerView { resultado ->
                    destinoEscaneado = parsearDireccionQR(resultado)
                    mostrarCamaraEnvio = false
                    tokenParaEnviar = tokenEnEsperaDeQR
                    tokenEnEsperaDeQR = null
                }
                Text("Apuntá al código QR", color = Color.White,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp), fontSize = 12.sp)
            }
        }
    }

    // Diálogo RECIBIR
    if (tokenParaRecibir != null) {
        val token = tokenParaRecibir!!
        AlertDialog(
            onDismissRequest = { tokenParaRecibir = null },
            containerColor = LutiColors.Dialogo,
            title = { Text("RECIBIR ${token.symbol}", color = Color.White, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text("Usá tu dirección de Solana para recibir ${token.symbol}", color = LutiColors.TextoSec, fontSize = 12.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    val qrBitmap = remember(direccionActiva) { generateQRCode(direccionActiva) }
                    if (qrBitmap != null) {
                        Box(modifier = Modifier.size(200.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp)) {
                            Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "QR", modifier = Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Surface(onClick = { clipboardManager.setText(AnnotatedString(direccionActiva)); Toast.makeText(context, "Copiado", Toast.LENGTH_SHORT).show() },
                        color = Color.Black, shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(direccionActiva, color = Color.White, fontSize = 10.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Icon(Icons.Rounded.ContentCopy, null, tint = LutiColors.Cyan, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = { tokenParaRecibir = null }, colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan)) { Text("LISTO", color = Color.Black) } }
        )
    }

    // Diálogo ENVIAR
    if (tokenParaEnviar != null) {
        val token = tokenParaEnviar!!
        var dest by remember(destinoEscaneado) { mutableStateOf(destinoEscaneado) }
        var mont by remember { mutableStateOf("") }
        var errorMsj by remember { mutableStateOf<String?>(null) }
        var enviando by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { if (!enviando) { tokenParaEnviar = null; destinoEscaneado = "" } },
            containerColor = LutiColors.Dialogo,
            title = { Text("ENVIAR ${token.symbol}", fontWeight = FontWeight.Bold, color = Color.White) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ImagenToken(symbol = token.symbol, mintAddress = token.mintAddress, logoUrl = token.logoUrl, size = 32.dp)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(token.symbol, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("Balance: ${token.balance.format(6)}", color = LutiColors.TextoSec, fontSize = 11.sp)
                        }
                    }
                    OutlinedTextField(
                        value = dest, onValueChange = { dest = it; errorMsj = null },
                        label = { Text("Dirección destino") },
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            if (dest.isNotEmpty()) {
                                IconButton(onClick = { dest = ""; errorMsj = null }) {
                                    Icon(Icons.Rounded.Close, null, tint = LutiColors.TextoSec, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        colors = lutiTextFieldColors(if (dest == destinoEscaneado && dest.isNotEmpty()) LutiColors.Verde else LutiColors.Cyan)
                    )
                    if (dest == destinoEscaneado && dest.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.QrCodeScanner, null, tint = Color.Green, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Dirección escaneada", color = Color.Green, fontSize = 11.sp)
                        }
                    }
                    OutlinedTextField(
                        value = mont, onValueChange = { mont = it; errorMsj = null },
                        label = { Text("Monto ${token.symbol}") },
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                        trailingIcon = { TextButton(onClick = { mont = token.balance.format(6) }) { Text("MAX", color = LutiColors.Cyan, fontSize = 11.sp) } },
                        colors = lutiTextFieldColors()
                    )
                    if (errorMsj != null) Text(errorMsj!!, color = Color.Red, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val monto = mont.toDoubleOrNull()
                        when {
                            dest.isBlank() -> errorMsj = "Ingresá una dirección destino"
                            !com.app.lutiwallet.SolanaUtils.isValidAddress(dest.trim()) -> errorMsj = "Dirección Solana inválida"
                            monto == null || monto <= 0 -> errorMsj = "Ingresá un monto válido"
                            monto > token.balance -> errorMsj = "Saldo insuficiente"
                            else -> {
                                scope.launch {
                                    enviando = true
                                    errorMsj = null
                                    try {
                                        val txId = withContext(Dispatchers.IO) {
                                            if (token.esSOL) {
                                                // SOL: envío principal primero, comisión solo si tiene éxito
                                                val txPrincipal = SolanaManager.sendSolReal(fraseActiva, dest.trim(), monto)
                                                if (txPrincipal != null) {
                                                    val comision = monto * comisionPara(TipoOperacion.ENVIO, tokens)
                                                    if (comision >= 0.000001) {
                                                        delay(800)
                                                        SolanaManager.sendSolReal(fraseActiva, DIRECCION_TESORERIA, comision)
                                                    }
                                                }
                                                txPrincipal
                                            } else {
                                                // SPL: envío principal primero, comisión solo si tiene éxito
                                                val txPrincipal = SolanaManager.sendSplToken(
                                                    frase = fraseActiva,
                                                    mintAddress = token.mintAddress,
                                                    destino = dest.trim(),
                                                    cantidad = monto,
                                                    decimals = token.decimals
                                                )
                                                if (txPrincipal != null) {
                                                    val precioSol = tokens.firstOrNull { it.esSOL }?.precioUsd ?: 0.0
                                                    if (token.precioUsd > 0 && precioSol > 0) {
                                                        val comisionSol = (monto * token.precioUsd * comisionPara(TipoOperacion.ENVIO, tokens)) / precioSol
                                                        if (comisionSol >= 0.000001) {
                                                            delay(800)
                                                            SolanaManager.sendSolReal(fraseActiva, DIRECCION_TESORERIA, comisionSol)
                                                        }
                                                    }
                                                }
                                                txPrincipal
                                            }
                                        }
                                        if (txId != null) {
                                            Toast.makeText(context, "¡Envío exitoso!", Toast.LENGTH_LONG).show()
                                            tokenParaEnviar = null
                                            destinoEscaneado = ""
                                            viewModel.refreshTokens(direccionActiva)
                                        } else {
                                            errorMsj = "Error al enviar. Revisá tu saldo de SOL para gas."
                                        }
                                    } catch (e: Exception) {
                                        errorMsj = "Error: ${e.localizedMessage}"
                                    } finally {
                                        enviando = false
                                    }
                                }
                            }
                        }
                    },
                    enabled = !enviando,
                    colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan)
                ) {
                    if (enviando) { CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.Black, strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)) }
                    Text(textos["confirmar"] ?: "CONFIRMAR", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { if (!enviando) { tokenParaEnviar = null; destinoEscaneado = "" } }) { Text(textos["cancelar"] ?: "CANCELAR", color = LutiColors.TextoSec) }
            }
        )
    }

    // SWAP
    if (tokenParaSwap != null) {
        SwapScreen(
            viewModel = viewModel,
            tokenDestino = tokenParaSwap!!,
            vender = swapVender,
            tokens = tokens,
            fraseActiva = fraseActiva,
            direccionActiva = direccionActiva,
            historialTotal = historialTotal,
            onDismiss = { tokenParaSwap = null },
            onSwapExitoso = { tokenParaSwap = null; viewModel.refreshTokens(direccionActiva) }
        )
    }
}

/** Fila compacta: logo, símbolo, precio + cambio 24h; a la derecha tu valor y saldo (o estrella si no lo tenés). */
@Composable
fun FilaToken(
    token: Token,
    factorFiat: Double,
    fiat: String,
    esFavorito: Boolean,
    onToggleFavorito: () -> Unit,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .flotante(RoundedCornerShape(18.dp), elevation = 8.dp, glow = if (token.esLWT) LutiColors.Cyan else LutiColors.Violeta)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ImagenToken(symbol = token.symbol, mintAddress = token.mintAddress, logoUrl = token.logoUrl, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(token.symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                if (token.esVerificado) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.Verified, contentDescription = "Verificado", tint = LutiColors.Cyan, modifier = Modifier.size(13.dp))
                }
                BadgesToken(token)
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (token.precioUsd > 0) formatearPrecio(token.precioUsd) else token.name.take(18),
                    color = LutiColors.TextoSec, fontSize = 12.sp, maxLines = 1
                )
                if (token.cambio24h != 0.0) {
                    Spacer(Modifier.width(6.dp))
                    ChipCambio(token.cambio24h)
                }
            }
        }
        if (token.balance > 0) {
            Column(horizontalAlignment = Alignment.End) {
                // Cantidad arriba (lo principal), valor en tu moneda abajo
                Text("${formatearCantidad(token.balance)} ${token.symbol}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                if (token.precioUsd > 0) {
                    Text("≈ ${formatearPrecioFiat(token.valorUsd * factorFiat)} $fiat", color = LutiColors.Cyan, fontSize = 11.sp, maxLines = 1)
                }
            }
        } else if (!token.esSOL) {
            IconButton(onClick = onToggleFavorito, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (esFavorito) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = "Favorito",
                    tint = if (esFavorito) Color(0xFFFFD700) else LutiColors.TextoSec,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Spacer(Modifier.width(2.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = LutiColors.TextoSec.copy(0.6f), modifier = Modifier.size(18.dp))
    }
}
