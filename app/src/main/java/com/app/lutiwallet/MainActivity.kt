package com.app.lutiwallet

import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.app.lutiwallet.LutiCryptoManager
import com.app.lutiwallet.SolanaUtils
import com.app.lutiwallet.pantallas.BilleteraScreen
import com.app.lutiwallet.pantallas.PantallaCargaInicial
import com.app.lutiwallet.pantallas.ChatTab
import com.app.lutiwallet.pantallas.ConfigScreen
import com.app.lutiwallet.pantallas.ConversionTab
import com.app.lutiwallet.pantallas.CrearPasswordScreen
import com.app.lutiwallet.pantallas.LoginScreen
import com.app.lutiwallet.pantallas.RegistroScreen
import com.app.lutiwallet.utils.TEXTOS_IDIOMAS
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import com.app.lutiwallet.utils.verificarPassword
import com.app.lutiwallet.viewmodel.WalletViewModel
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.messaging.FirebaseMessaging
import android.view.WindowManager
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Token
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.app.lutiwallet.pantallas.StakingScreen
import com.app.lutiwallet.pantallas.TokensScreen
import com.app.lutiwallet.ui.theme.BarraNavFlotante
import com.app.lutiwallet.ui.theme.FondoLuti
import com.app.lutiwallet.ui.theme.ItemNav
import com.app.lutiwallet.ui.theme.LutiColors

class MainActivity : FragmentActivity() {
    private val viewModel: WalletViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        com.app.lutiwallet.utils.TipoCambio.init(this)
        com.app.lutiwallet.utils.AlertasWorker.crearCanales(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val permisos = mutableListOf(android.Manifest.permission.CAMERA).apply {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
                add(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val faltantes = permisos.filter {
            androidx.core.content.ContextCompat.checkSelfPermission(this, it) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (faltantes.isNotEmpty()) {
            androidx.core.app.ActivityCompat.requestPermissions(this, faltantes.toTypedArray(), 101)
        }

        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            UpdateManager.checkForUpdates(this) { url ->
                if (!isFinishing && !isDestroyed) {
                    viewModel.setUpdateUrl(url)
                }
            }
        }, 3000)

        splashScreen.setKeepOnScreenCondition { viewModel.isLoading.value }

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = LutiColors.Cyan,
                    secondary = LutiColors.Violeta,
                    background = LutiColors.Fondo,
                    surface = LutiColors.Superficie,
                    surfaceContainer = LutiColors.Dialogo,
                    surfaceContainerHigh = LutiColors.Dialogo,
                    surfaceContainerHighest = LutiColors.Dialogo,
                    onSurfaceVariant = LutiColors.TextoSec
                )
            ) {
                FondoLuti {
                    WalletApp(viewModel = viewModel)
                }
            }
        }
    }
}

@Composable
fun WalletApp(viewModel: WalletViewModel) {
    val context = LocalContext.current
    val prefsSeguras = remember { obtenerPrefsSeguras(context) }

    var isAuthenticated by remember { mutableStateOf(false) }
    var creandoPass by remember { mutableStateOf(false) }
    /** Pantalla de carga breve después de desbloquear. */
    var precargando by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val sessionLocked = remember { mutableStateOf(false) }
    var pausedAt by remember { mutableStateOf(0L) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    pausedAt = System.currentTimeMillis()
                    com.app.lutiwallet.utils.AlertasWorker.appVisible = false
                }
                Lifecycle.Event.ON_RESUME -> {
                    com.app.lutiwallet.utils.AlertasWorker.appVisible = true
                    if (pausedAt > 0L && System.currentTimeMillis() - pausedAt > 5 * 60 * 1000L) {
                        sessionLocked.value = true
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(sessionLocked.value) {
        if (sessionLocked.value) {
            isAuthenticated = false
            sessionLocked.value = false
        }
    }
    val listaFrases = remember {
        mutableStateListOf<String>().apply {
            val guardadas = prefsSeguras.getStringSet("lista_frases", emptySet()) ?: emptySet()
            var migrationHappened = false
            val cifradosActualizados = mutableSetOf<String>()

            for (cifrado in guardadas) {
                // Intentar migración de v2 → v3 cuando sea posible
                val migrado = LutiCryptoManager.tryMigrateFromLegacy(cifrado)
                val cifradoFinal = if (migrado != null) { migrationHappened = true; migrado } else cifrado

                val frase = try {
                    LutiCryptoManager.decrypt(cifradoFinal)
                } catch (e: Exception) {
                    // Descifrado falló (auth v2 expirada y v3 aún no migró).
                    // Saltar esta entrada en vez de agregar basura — el usuario verá
                    // "No creada" y puede recuperar importando la frase.
                    continue
                }
                add(frase)
                cifradosActualizados.add(cifradoFinal)
            }

            // Guardar el set actualizado si hubo migración v2 → v3
            if (migrationHappened) {
                prefsSeguras.edit().putStringSet("lista_frases", cifradosActualizados).apply()
            }
        }
    }

    var mostrandoRegistro by remember { mutableStateOf(listaFrases.isEmpty()) }
    var mostrarConfig by remember { mutableStateOf(false) }
    var walletActualIdx by remember { mutableStateOf(prefsSeguras.getInt("current_idx", 0)) }
    var idiomaSeleccionado by remember { mutableStateOf(prefsSeguras.getString("idioma_pref", "Español") ?: "Español") }
    var fraseRecienGenerada by remember { mutableStateOf<String?>(null) }
    val updateUrl by viewModel.updateUrl.collectAsStateWithLifecycle()

    val textos = TEXTOS_IDIOMAS[idiomaSeleccionado] ?: TEXTOS_IDIOMAS["Español"]!!

    val passGuardada = remember { prefsSeguras.getString("app_password", "") ?: "" }
    val fraseActiva = if (listaFrases.isNotEmpty() && walletActualIdx < listaFrases.size) listaFrases[walletActualIdx] else ""
    val direccionActiva = remember(fraseActiva) {
        if (fraseActiva.isEmpty()) "No creada" else SolanaUtils.generateAddressFromMnemonic(fraseActiva)
    }
    // Clave para sellar/verificar el historial remoto (antes de que las pantallas lo carguen)
    remember(fraseActiva) { com.app.lutiwallet.utils.SelloHistorial.registrar(direccionActiva, fraseActiva) }

    when {

        mostrandoRegistro -> {
            RegistroScreen(
                listaFrases = listaFrases,
                onWalletCreada = { frase, idx ->
                    walletActualIdx = idx
                    fraseRecienGenerada = frase
                    mostrandoRegistro = false
                    val tienePass = (prefsSeguras.getString("app_password", "") ?: "").isNotEmpty()
                    creandoPass = !isAuthenticated && !tienePass
                },
                onWalletImportada = { idx ->
                    walletActualIdx = idx
                    mostrandoRegistro = false
                    val tienePass = (prefsSeguras.getString("app_password", "") ?: "").isNotEmpty()
                    creandoPass = !isAuthenticated && !tienePass
                }
            )
        }

        !isAuthenticated && !creandoPass -> {
            LoginScreen(
                onLoginExitoso = { isAuthenticated = true; precargando = true },
                textoDesbloquear = textos["desbloquear"] ?: "DESBLOQUEAR",
                textoLogin = textos["login"] ?: "INTRODUCE TU CLAVE"
            )
        }

        creandoPass -> {
            CrearPasswordScreen(onPasswordCreada = {
                creandoPass = false
                isAuthenticated = true
            })
        }

        precargando && direccionActiva != "No creada" -> {
            PantallaCargaInicial(viewModel, direccionActiva) { precargando = false }
        }

        else -> {
            // Tipo de cambio en vivo mientras la app está abierta (cada minuto)
            LaunchedEffect(Unit) { com.app.lutiwallet.utils.TipoCambio.mantenerActualizado() }
            // Alertas en segundo plano (precios de favoritos + SOL recibido): solo direcciones públicas
            LaunchedEffect(listaFrases.size) {
                val dirs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    listaFrases.mapNotNull { runCatching { SolanaUtils.generateAddressFromMnemonic(it) }.getOrNull() }
                }
                com.app.lutiwallet.utils.AlertasWorker.programar(context, dirs)
            }

            // Registrar / refrescar el FCM token — esperar a que Firebase auth esté lista
            val firebaseAuthReadyMain by viewModel.firebaseAuthReady.collectAsStateWithLifecycle()
            LaunchedEffect(direccionActiva, firebaseAuthReadyMain) {
                if (direccionActiva != "No creada" && firebaseAuthReadyMain) {
                    FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            val fcmToken = task.result
                            FirebaseDatabase
                                .getInstance("https://lutiwallet-default-rtdb.firebaseio.com/")
                                .getReference("tokens")
                                .child(direccionActiva)
                                .setValue(fcmToken)
                        }
                    }
                }
            }

            var tabSeleccionada by remember { mutableIntStateOf(0) }
            var tokenEnvioPendiente by remember { mutableStateOf<com.app.lutiwallet.modelo.Token?>(null) }
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    BarraNavFlotante(
                        items = listOf(
                            ItemNav(Icons.Rounded.AccountBalanceWallet, textos["nav_billetera"] ?: "Billetera"),
                            ItemNav(Icons.Rounded.Token, textos["nav_tokens"] ?: "Tokens"),
                            ItemNav(Icons.Rounded.CurrencyExchange, textos["nav_conversion"] ?: "Conversión"),
                            ItemNav(Icons.Rounded.Savings, textos["nav_staking"] ?: "Staking"),
                            ItemNav(Icons.Rounded.Chat, textos["nav_chat"] ?: "LutiChat")
                        ),
                        seleccionado = tabSeleccionada,
                        onSeleccionar = { tabSeleccionada = it }
                    )
                }
            ) { innerPadding ->
                val sinConexion by viewModel.sinConexion.collectAsStateWithLifecycle()
                val firebaseAuthReady by viewModel.firebaseAuthReady.collectAsStateWithLifecycle()
                Box(modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                ) {
                    when (tabSeleccionada) {
                        0 -> BilleteraScreen(
                            viewModel = viewModel,
                            direccionActiva = direccionActiva,
                            fraseActiva = fraseActiva,
                            listaFrases = listaFrases,
                            walletActualIdx = walletActualIdx,
                            firebaseAuthReady = firebaseAuthReady,
                            onCambiarWallet = { idx ->
                                walletActualIdx = idx
                                prefsSeguras.edit().putInt("current_idx", idx).apply()
                            },
                            onNuevaCuenta = { mostrandoRegistro = true },
                            onBloquear = { isAuthenticated = false },
                            onAbrirConfig = { mostrarConfig = true },
                            textos = textos,
                            onEnviarToken = { t -> tokenEnvioPendiente = t; tabSeleccionada = 1 }
                        )

                        1 -> TokensScreen(
                            viewModel = viewModel,
                            direccionActiva = direccionActiva,
                            fraseActiva = fraseActiva,
                            textos = textos,
                            onEnviarToken = { tabSeleccionada = 0 },
                            onRecibirToken = { tabSeleccionada = 0 },
                            envioInicial = tokenEnvioPendiente,
                            onEnvioInicialUsado = { tokenEnvioPendiente = null }
                        )

                        2 -> ConversionTab(
                            saldoSol = viewModel.saldo.collectAsStateWithLifecycle().value,
                            precioSolUsd = viewModel.precioUsd.collectAsStateWithLifecycle().value,
                            textos = textos,
                            tokens = viewModel.tokens.collectAsStateWithLifecycle().value
                        )

                        3 -> StakingScreen(
                            viewModel = viewModel,
                            direccionActiva = direccionActiva,
                            fraseActiva = fraseActiva,
                            textos = textos
                        )

                        4 -> ChatTab(
                            direccionPropia = direccionActiva,
                            fraseActiva = fraseActiva,
                            firebaseAuthReady = firebaseAuthReady,
                            alVolverABilletera = { tabSeleccionada = 0 }
                        )
                    }

                    // Overlay sin internet — visible en todas las tabs
                    if (sinConexion) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                modifier = Modifier
                                    .background(LutiColors.Dialogo, RoundedCornerShape(20.dp))
                                    .padding(horizontal = 40.dp, vertical = 32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.WifiOff,
                                    contentDescription = null,
                                    tint = Color(0xFFFFAA00),
                                    modifier = Modifier.size(56.dp)
                                )
                                Text(
                                    "SIN INTERNET",
                                    color = Color.White,
                                    fontWeight = FontWeight.Black,
                                    fontSize = 18.sp,
                                    letterSpacing = 2.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (mostrarConfig) {
        ConfigScreen(
            direccionActiva = direccionActiva,
            fraseActiva = fraseActiva,
            listaFrases = listaFrases,
            idiomaSeleccionado = idiomaSeleccionado,
            onIdiomaChange = { idiomaSeleccionado = it },
            onDismiss = { mostrarConfig = false }
        )
    }

    // Dialog bloqueante de actualización
    if (updateUrl != null) {
        var ojoFrase by remember { mutableStateOf(false) }
        var descargando by remember { mutableStateOf(false) }
        // H-7: confirmación de contraseña antes de revelar frase semilla
        var pedirPassParaFrase by remember { mutableStateOf(false) }
        var passConfirmInput by remember { mutableStateOf("") }
        var errorPassConfirm by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { /* no dismissable */ },
            containerColor = LutiColors.Dialogo,
            title = {
                Text(
                    "Nueva versión disponible",
                    color = LutiColors.Cyan,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (fraseActiva.isNotEmpty()) {
                        // Usuario con cuenta — mostrar aviso y opción de ver frase
                        Text(
                            "Antes de actualizar, asegurate de tener guardada tu frase semilla.",
                            color = Color.White,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(Color.Black, RoundedCornerShape(12.dp))
                                .padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (ojoFrase) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    val datoGuardado = prefsSeguras.getString("frase_segura_$direccionActiva", "") ?: ""
                                    val fraseReal = try { LutiCryptoManager.decrypt(datoGuardado) } catch (e: Exception) { datoGuardado }
                                    Text(fraseReal, color = Color.White, textAlign = TextAlign.Center, fontSize = 14.sp)
                                    TextButton(onClick = { com.app.lutiwallet.utils.copiarSensible(context, fraseReal) }) {
                                        Text("Copiar (se borra en 60 s)", color = LutiColors.Cyan, fontSize = 12.sp)
                                    }
                                }
                            } else {
                                Text("•••• •••• •••• •••• •••• ••••", color = Color.Gray, fontSize = 16.sp)
                            }
                        }
                        IconButton(onClick = {
                            if (ojoFrase) {
                                ojoFrase = false
                            } else {
                                pedirPassParaFrase = true
                                passConfirmInput = ""
                                errorPassConfirm = false
                            }
                        }) {
                            Icon(
                                if (ojoFrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = LutiColors.Cyan
                            )
                        }
                        Text(
                            "IMPORTANTE: Si alguien obtiene esta frase, tendrá acceso total a tus fondos.",
                            color = Color.Red,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        // Usuario sin cuenta — mensaje simple
                        Text(
                            "Hay una nueva versión disponible. Actualizá para continuar.",
                            color = Color.White,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (!descargando) {
                            descargando = true
                            UpdateManager.downloadAndInstall(context, updateUrl!!)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (descargando) "Descargando..." else "ACTUALIZAR",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        )

        // H-7: diálogo de confirmación de contraseña para ver frase semilla
        if (pedirPassParaFrase) {
            AlertDialog(
                onDismissRequest = {
                    pedirPassParaFrase = false
                    passConfirmInput = ""
                    errorPassConfirm = false
                },
                containerColor = LutiColors.Dialogo,
                title = {
                    Text("Verificá tu identidad", color = Color.White, fontWeight = FontWeight.Bold)
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Ingresá tu contraseña para ver la frase semilla.",
                            color = Color.Gray,
                            fontSize = 13.sp
                        )
                        OutlinedTextField(
                            value = passConfirmInput,
                            onValueChange = { passConfirmInput = it; errorPassConfirm = false },
                            label = { Text("Contraseña") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            isError = errorPassConfirm,
                            supportingText = if (errorPassConfirm) {
                                { Text("Contraseña incorrecta", color = Color.Red) }
                            } else null,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val claveEnDisco = prefsSeguras.getString("app_password", "") ?: ""
                            if (verificarPassword(passConfirmInput, claveEnDisco, prefsSeguras)) {
                                ojoFrase = true
                                pedirPassParaFrase = false
                                passConfirmInput = ""
                                errorPassConfirm = false
                            } else {
                                errorPassConfirm = true
                                passConfirmInput = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LutiColors.Cyan),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("CONFIRMAR", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        pedirPassParaFrase = false
                        passConfirmInput = ""
                        errorPassConfirm = false
                    }) {
                        Text("Cancelar", color = Color.Gray)
                    }
                }
            )
        }
    }

    if (fraseRecienGenerada != null) {
        AlertDialog(
            onDismissRequest = { fraseRecienGenerada = null },
            title = { Text("Guarda tu Frase") },
            text = {
                Column {
                    Text(fraseRecienGenerada!!, color = LutiColors.Cyan)
                    TextButton(onClick = { com.app.lutiwallet.utils.copiarSensible(context, fraseRecienGenerada!!) }) {
                        Text("Copiar (se borra en 60 s)", color = LutiColors.Cyan, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = { fraseRecienGenerada = null }) {
                    Text("OK")
                }
            }
        )
    }
}