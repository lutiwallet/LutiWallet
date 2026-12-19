package com.app.lutiwallet.utils

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * C-8: parsea URIs Solana Pay del estilo:
 *   solana:<address>?amount=0.5&label=...
 * y devuelve solo la dirección. Si no es URI Solana Pay, devuelve el string tal cual.
 */
fun parsearDireccionQR(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.startsWith("solana:", ignoreCase = true)) {
        val sinScheme = trimmed.removePrefix("solana:").removePrefix("SOLANA:")
        // La dirección termina en '?' si hay parámetros, o es todo el string
        return sinScheme.substringBefore("?").trim()
    }
    return trimmed
}

fun generateQRCode(text: String): Bitmap? {
    return try {
        val writer = QRCodeWriter()
        val bitMatrix = writer.encode(text, BarcodeFormat.QR_CODE, 512, 512)
        val width = bitMatrix.width
        val height = bitMatrix.height
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        for (x in 0 until width) {
            for (y in 0 until height) {
                bitmap.setPixel(
                    x, y,
                    if (bitMatrix.get(x, y)) android.graphics.Color.BLACK
                    else android.graphics.Color.WHITE
                )
            }
        }
        bitmap
    } catch (e: Exception) { null }
}