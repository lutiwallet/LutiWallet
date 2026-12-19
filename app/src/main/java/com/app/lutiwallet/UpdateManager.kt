package com.app.lutiwallet

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import okhttp3.*
import com.app.lutiwallet.utils.LutiHttpClient
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

object UpdateManager {

    private const val JSON_URL = "https://lutiwallet.com/update.json"
    private val client = LutiHttpClient.apiClient

    private var expectedSha256: String = ""

    fun checkForUpdates(context: Context, onUpdateAvailable: (String) -> Unit) {
        val request = Request.Builder()
            .url(JSON_URL)
            .addHeader("Cache-Control", "no-cache")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e("LutiUpdate", "Error al conectar con el servidor: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.body?.string()?.let { jsonString ->
                    try {
                        val json = JSONObject(jsonString)
                        val latestVersion = json.getInt("versionCode")
                        val apkUrl = json.getString("apkUrl")
                        val sha256Raw = json.optString("apkSha256", "").lowercase()

                        // SEGURIDAD: solo se descarga desde lutiwallet.com por HTTPS
                        if (!urlPermitida(apkUrl)) {
                            Log.e("LutiUpdate", "apkUrl fuera de lutiwallet.com — actualización rechazada")
                            return
                        }

                        // SEGURIDAD: rechazar actualización si no hay hash — no instalar APK sin verificar
                        if (sha256Raw.isEmpty()) {
                            Log.e("LutiUpdate", "update.json sin apkSha256 — actualización rechazada")
                            return
                        }
                        expectedSha256 = sha256Raw

                        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                        val currentVersion: Long = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            packageInfo.longVersionCode
                        } else {
                            @Suppress("DEPRECATION")
                            packageInfo.versionCode.toLong()
                        }

                        if (latestVersion.toLong() > currentVersion) {
                            Log.d("LutiUpdate", "Nueva versión disponible")
                            Handler(Looper.getMainLooper()).post {
                                onUpdateAvailable(apkUrl)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("LutiUpdate", "Error al procesar la actualización: ${e.message}")
                    }
                }
            }
        })
    }

    fun downloadAndInstall(context: Context, url: String) {
        val appContext = context.applicationContext
        val destination = File(appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "lutiwallet_update.apk")

        if (destination.exists()) destination.delete()

        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle("Actualizando LutiWallet")
            .setDescription("Descargando la última versión...")
            .setDestinationInExternalFilesDir(appContext, Environment.DIRECTORY_DOWNLOADS, "lutiwallet_update.apk")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)

        val manager = appContext.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val downloadId = manager.enqueue(request)

        val onComplete = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (id != downloadId) return

                val query = DownloadManager.Query().setFilterById(downloadId)
                val cursor = manager.query(query)
                val exitoso = cursor.use { c ->
                    c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
                }

                if (!exitoso) {
                    destination.delete()
                    try { appContext.unregisterReceiver(this) } catch (e: Exception) { }
                    return
                }

                if (expectedSha256.isNotEmpty()) {
                    val actualHash = calcularSha256(destination)
                    if (actualHash != expectedSha256) {
                        Log.e("LutiUpdate", "Verificación de integridad FALLIDA. APK descartada.")
                        destination.delete()
                        try { appContext.unregisterReceiver(this) } catch (e: Exception) { }
                        return
                    }
                }

                // SEGURIDAD: el APK tiene que ser ESTA app (mismo paquete) y estar firmado con la MISMA clave.
                // Si alguien toma control de lutiwallet.com, el hash coincide con lo que él publique,
                // pero no puede firmar con tu clave: así se evita instalar una app de phishing.
                if (!mismaFirmaYPaquete(appContext, destination)) {
                    Log.e("LutiUpdate", "APK con otro paquete o firmado por otra clave. Descartado.")
                    destination.delete()
                    try { appContext.unregisterReceiver(this) } catch (e: Exception) { }
                    return
                }

                installApk(appContext, destination)
                try {
                    appContext.unregisterReceiver(this)
                } catch (e: Exception) {
                    Log.e("LutiUpdate", "Error desregistrando: ${e.message}")
                }
            }
        }

        ContextCompat.registerReceiver(
            appContext,
            onComplete,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    private fun urlPermitida(url: String): Boolean {
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && (host == "lutiwallet.com" || host.endsWith(".lutiwallet.com"))
    }

    /** SHA-256 de los certificados de firma, para comparar el APK descargado con la app instalada. */
    @Suppress("DEPRECATION")
    private fun huellasFirma(info: android.content.pm.PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val firmas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else info.signatures
        return firmas.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    @Suppress("DEPRECATION")
    private fun mismaFirmaYPaquete(context: Context, apk: File): Boolean = try {
        val pm = context.packageManager
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else android.content.pm.PackageManager.GET_SIGNATURES
        val nuevo = pm.getPackageArchiveInfo(apk.absolutePath, flag)?.also {
            it.applicationInfo?.sourceDir = apk.absolutePath
            it.applicationInfo?.publicSourceDir = apk.absolutePath
        }
        val actual = pm.getPackageInfo(context.packageName, flag)
        val firmasNuevo = huellasFirma(nuevo)
        val firmasActual = huellasFirma(actual)
        nuevo != null && nuevo.packageName == context.packageName &&
            firmasNuevo.isNotEmpty() && firmasActual.isNotEmpty() && firmasNuevo.any { it in firmasActual }
    } catch (e: Exception) {
        Log.e("LutiUpdate", "No se pudo verificar la firma del APK: ${e.message}")
        false
    }

    private fun calcularSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            var read: Int
            while (stream.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun installApk(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.e("LutiUpdate", "Error al instalar APK: ${e.message}")
        }
    }
}
