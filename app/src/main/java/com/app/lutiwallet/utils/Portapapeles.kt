package com.app.lutiwallet.utils

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast

/**
 * Copia un secreto (frase o clave privada) marcándolo como sensible: Android 13+ no lo muestra en la
 * vista previa del portapapeles. A los 60 s se borra, si sigue siendo lo último copiado.
 */
fun copiarSensible(context: Context, texto: String, etiqueta: String = "LutiWallet") {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(etiqueta, texto).apply {
        description.extras = PersistableBundle().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            else putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(context, "Copiado. Se borra del portapapeles en 60 segundos.", Toast.LENGTH_LONG).show()
    Handler(Looper.getMainLooper()).postDelayed({
        runCatching {
            val actual = cm.primaryClip?.getItemAt(0)?.text?.toString()
            if (actual == texto) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cm.clearPrimaryClip()
                else cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }, 60_000)
}
