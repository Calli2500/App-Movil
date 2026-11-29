package com.example.cuicatl

import android.content.Context
import android.net.Uri
import androidx.core.content.edit

// Todo lo de la pestaña Videos que son datos: el modelo del video y sus preferencias.
// (Antes estaba repartido en Video.kt y VideoPrefs.kt.)

/** Un video MP4 del teléfono (MediaStore). [title] es el nombre mostrado (puede estar renombrado). */
data class VideoItem(
    val id: Long,
    val uri: Uri,
    val title: String,
    val durationMs: Long,
    val dateAdded: Long,
    val originalTitle: String = title // nombre real del archivo, para poder "restaurar nombre"
)

/**
 * Preferencias de videos: nombres personalizados y videos ocultos.
 * Solo viven dentro de la app: el archivo MP4 nunca se modifica ni se mueve.
 * Los videos se identifican por su id de MediaStore.
 */
object VideoPrefs {
    private const val ARCHIVO = AppPrefs.VIDEOS
    private const val OCULTOS = "ocultos"          // conjunto de ids ocultos
    private const val PREFIJO_NOMBRE = "nombre_"   // nombre_<id> = nombre personalizado

    private fun prefs(c: Context) = c.getSharedPreferences(ARCHIVO, Context.MODE_PRIVATE)

    // ---------- Videos ocultos ----------

    /** Ids de los videos que el usuario ocultó. */
    fun ocultos(c: Context): Set<Long> =
        prefs(c).getStringSet(OCULTOS, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun ocultar(c: Context, id: Long) = cambiarOcultos(c) { it.add(id.toString()) }

    fun mostrar(c: Context, id: Long) = cambiarOcultos(c) { it.remove(id.toString()) }

    // Se copia el conjunto: el que devuelve SharedPreferences no se debe modificar directamente
    private fun cambiarOcultos(c: Context, cambio: (MutableSet<String>) -> Unit) {
        val copia = prefs(c).getStringSet(OCULTOS, emptySet()).orEmpty().toMutableSet()
        cambio(copia)
        prefs(c).edit { putStringSet(OCULTOS, copia) }
    }

    // ---------- Nombres personalizados ----------

    /** Nombre personalizado del video, o null si no se ha renombrado. */
    fun nombre(c: Context, id: Long): String? = prefs(c).getString(PREFIJO_NOMBRE + id, null)

    fun renombrar(c: Context, id: Long, nuevo: String) =
        prefs(c).edit { putString(PREFIJO_NOMBRE + id, nuevo) }

    /** Vuelve al nombre original del archivo. */
    fun restaurarNombre(c: Context, id: Long) =
        prefs(c).edit { remove(PREFIJO_NOMBRE + id) }
}