package com.app.lutiwallet

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.app.lutiwallet.utils.obtenerPrefsSeguras
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class LutiMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        // H-2: usar EncryptedSharedPreferences para proteger el token FCM
        try {
            obtenerPrefsSeguras(applicationContext)
                .edit()
                .putString("fcm_token_local", token)
                .apply()
        } catch (e: Exception) {
            // Fallback si las prefs cifradas no están disponibles aún
            getSharedPreferences("LutiWalletPrefs", Context.MODE_PRIVATE)
                .edit().putString("fcm_token_local", token).apply()
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        // SEGURIDAD: el contenido de la notificación NO se toma del payload. Cualquiera que tenga la clave
        // del endpoint de notificaciones podría mandar títulos/textos falsos ("Mamá: mandame 2 SOL…")
        // usando el apodo de un contacto. Se muestra un aviso fijo y el mensaje real se ve (verificado) en el chat.
        mostrarNotificacion("LutiChat", "Tenés un mensaje nuevo. Abrí la app para verlo.", "", "")
    }

    private fun mostrarNotificacion(titulo: String, mensaje: String, emisor: String, propia: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val channelId = "luti_chat_channel"

        val notificationBuilder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(titulo)
            .setContentText(mensaje)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "LutiChat", NotificationManager.IMPORTANCE_HIGH)
            manager.createNotificationChannel(channel)
        }

        manager.notify(System.currentTimeMillis().toInt(), notificationBuilder.build())
    }

}