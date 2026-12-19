package com.app.lutiwallet.pantallas

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.app.lutiwallet.ui.theme.BotonGlass
import com.app.lutiwallet.ui.theme.LutiColors
import com.app.lutiwallet.utils.AlertasWorker

/** Configuración de avisos: alertas de precio de favoritos y permisos para que lleguen con la app cerrada. */
@Composable
fun AlertasConfig() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(AlertasWorker.PREFS, Context.MODE_PRIVATE) }
    var activas by remember { mutableStateOf(prefs.getBoolean(AlertasWorker.KEY_ACTIVAS, true)) }
    var umbral by remember { mutableStateOf(prefs.getInt(AlertasWorker.KEY_UMBRAL, 5)) }

    // Estado de permisos (se vuelve a leer al regresar de los ajustes del sistema)
    var notifOk by remember { mutableStateOf(notificacionesPermitidas(context)) }
    var bateriaOk by remember { mutableStateOf(sinRestriccionBateria(context)) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) { notifOk = notificacionesPermitidas(context); bateriaOk = sinRestriccionBateria(context) }
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("NOTIFICACIONES Y ALERTAS", color = LutiColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Alertas de precio de favoritos", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Te avisa cuando un token con estrella se mueve más que el porcentaje elegido.", color = LutiColors.TextoSec, fontSize = 11.sp)
            }
            Switch(
                checked = activas,
                onCheckedChange = { activas = it; prefs.edit().putBoolean(AlertasWorker.KEY_ACTIVAS, it).apply() },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = LutiColors.Cyan)
            )
        }
        if (activas) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Avisar desde", color = LutiColors.TextoSec, fontSize = 12.sp)
                listOf(3, 5, 10, 20).forEach { p ->
                    val sel = umbral == p
                    Text(
                        "±$p%", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        color = if (sel) Color.Black else Color.White,
                        modifier = Modifier
                            .background(if (sel) LutiColors.Cyan else Color.White.copy(0.07f), RoundedCornerShape(12.dp))
                            .clickable { umbral = p; prefs.edit().putInt(AlertasWorker.KEY_UMBRAL, p).apply() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Text(
            "Con la app cerrada, Android revisa precios y SOL recibido cada 15 minutos aprox. Para que no se corten:",
            color = LutiColors.TextoSec, fontSize = 11.sp
        )
        if (!notifOk) {
            BotonGlass("Permitir notificaciones", { abrirAjustesNotificaciones(context) }, Modifier.fillMaxWidth(),
                icono = Icons.Rounded.NotificationsActive, alto = 48.dp)
        }
        if (!bateriaOk) {
            BotonGlass("Quitar restricción de batería", { abrirAjustesBateria(context) }, Modifier.fillMaxWidth(),
                icono = Icons.Rounded.BatteryAlert, alto = 48.dp)
            Text(
                "En la lista, buscá LutiWallet y elegí \"No optimizar\" / \"Sin restricciones\". En Samsung también sacala de \"Apps en suspensión\".",
                color = LutiColors.TextoSec, fontSize = 10.sp
            )
        }
        if (notifOk && bateriaOk) {
            Text("✓ Todo listo: los avisos llegan aunque cierres la app.", color = LutiColors.Cyan, fontSize = 12.sp)
        }
    }
}

private fun notificacionesPermitidas(c: Context): Boolean =
    (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled()

private fun sinRestriccionBateria(c: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(c.packageName)

private fun abrirAjustesNotificaciones(c: Context) {
    val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))
    runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun abrirAjustesBateria(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        runCatching {
            c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
