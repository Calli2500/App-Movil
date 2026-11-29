package com.example.cuicatl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

/**
 * Lee una imagen del teléfono ya reducida para no gastar memoria de más.
 *
 * Primero lee solo el tamaño (sin cargar los píxeles) y calcula cuánto reducirla (en potencias de 2)
 * hasta que ningún lado pase de [maxSize] píxeles; después la carga reducida.
 * Devuelve null si no se pudo leer la imagen.
 */
fun Context.decodeScaled(uri: Uri, maxSize: Int = 800): Bitmap? = try {
    // Paso 1: solo medir la imagen (inJustDecodeBounds = true no carga los píxeles)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    // Paso 2: factor de reducción (1, 2, 4, 8...) hasta que quepa en maxSize
    var sample = 1
    while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) sample *= 2
    // Paso 3: cargar la imagen ya reducida
    contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    }
// Si el archivo no existe o no es una imagen válida, se devuelve null en vez de cerrar la app
} catch (e: Exception) {
    null
}