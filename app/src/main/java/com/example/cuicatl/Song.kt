package com.example.cuicatl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.FileOutputStream

// Todo lo relacionado con "una canción" como dato: el modelo, lo que el usuario le personaliza
// y si es favorita. (Antes FavoritesManager estaba en su propio archivo.)

/** Una canción MP3 del teléfono. La [path] (ruta del archivo) la identifica en toda la app. */
data class Song(
    val path: String,
    val originalTitle: String,
    val artist: String
)

/**
 * Lo que el usuario personaliza de cada canción: título, artista e imagen.
 * Se guarda dentro de la app (el archivo MP3 no se modifica); la clave de cada dato lleva la ruta.
 */
object SongStore {

    private fun prefs(c: Context) =
        c.getSharedPreferences(AppPrefs.SONGS, Context.MODE_PRIVATE)

    // ---------- Título ----------

    /** Título que se muestra: el personalizado si existe; si no, el original. */
    fun displayTitle(c: Context, song: Song): String =
        prefs(c).getString("name_${song.path}", null)?.takeIf { it.isNotBlank() }
            ?: song.originalTitle

    /** Guarda un título personalizado; si [name] está vacío, vuelve al original. */
    fun setCustomTitle(c: Context, song: Song, name: String) {
        val editor = prefs(c).edit()
        if (name.isBlank()) editor.remove("name_${song.path}")
        else editor.putString("name_${song.path}", name.trim())
        editor.apply()
    }

    // ---------- Imagen ----------

    /**
     * Guarda como portada una imagen elegida por el usuario (se reduce a 1600 px como máximo
     * para no gastar memoria). Devuelve false si no se pudo leer o guardar.
     */
    fun saveImage(c: Context, song: Song, uri: Uri): Boolean {
        return try {
            // Primero solo se leen las medidas, sin cargar la imagen completa
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

            // Se calcula cuánto reducirla (potencias de 2) hasta que quepa en 1600 px
            var sample = 1
            while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = c.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return false

            guardarImagen(c, song, bitmap)
            true
        } catch (e: Exception) {
            // Sin la excepción completa: su texto podría incluir rutas del usuario
            Log.w("CuicatlSong", "No se pudo guardar la imagen")
            false
        }
    }

    /** Guarda como portada un [bitmap] que ya tenemos (por ejemplo, un cuadro de un video). */
    fun saveBitmap(c: Context, song: Song, bitmap: Bitmap) = guardarImagen(c, song, bitmap)

    // Escribe el JPG en la carpeta privada de la app y recuerda dónde quedó
    private fun guardarImagen(c: Context, song: Song, bitmap: Bitmap) {
        val dir = File(c.filesDir, "covers").apply { mkdirs() }
        val file = File(dir, "${song.path.hashCode()}.jpg")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        prefs(c).edit().putString("img_${song.path}", file.absolutePath).apply()
    }

    /** Imagen personalizada; si no hay, la carátula incrustada en el MP3; si no, null. */
    fun loadCover(c: Context, song: Song): Bitmap? {
        prefs(c).getString("img_${song.path}", null)?.let { p ->
            if (File(p).exists()) BitmapFactory.decodeFile(p)?.let { return it }
        }
        return try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(song.path)
                r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            } finally {
                r.release()
            }
        } catch (e: Exception) {
            null
        }
    }

    // ---------- Artista ----------

    /** Artista que se muestra: el personalizado si existe; si no, el original. */
    fun displayArtist(c: Context, song: Song): String =
        prefs(c).getString("artist_${song.path}", null)?.takeIf { it.isNotBlank() }
            ?: song.artist

    /** Guarda un artista personalizado; si [name] está vacío, vuelve al original. */
    fun setCustomArtist(c: Context, song: Song, name: String) {
        val editor = prefs(c).edit()
        if (name.isBlank()) editor.remove("artist_${song.path}")
        else editor.putString("artist_${song.path}", name.trim())
        editor.apply()
    }

    // ---------- Borrado ----------

    /** Borra todo lo guardado de una canción (al eliminarla). */
    fun forget(c: Context, song: Song) {
        prefs(c).getString("img_${song.path}", null)?.let { File(it).delete() }
        prefs(c).edit()
            .remove("name_${song.path}")
            .remove("img_${song.path}")
            .remove("artist_${song.path}")
            .apply()
    }
}

/** Guarda las rutas de las canciones favoritas. Es la única fuente de favoritos de la app. */
object FavoritesManager {

    private const val PREFS = AppPrefs.LIBRARY
    private const val KEY_FAVORITES = "favorite_songs"

    /** Conjunto (copia) con las rutas de todas las canciones favoritas. */
    fun obtenerFavoritos(context: Context): MutableSet<String> {
        val preferencias = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        return preferencias.getStringSet(KEY_FAVORITES, emptySet())
            ?.toMutableSet() ?: mutableSetOf()
    }

    fun esFavorita(context: Context, song: Song): Boolean {
        return obtenerFavoritos(context).contains(song.path)
    }

    /** Si era favorita la quita; si no, la agrega. Devuelve el estado nuevo (true = quedó favorita). */
    fun alternarFavorito(context: Context, song: Song): Boolean {
        val favoritos = obtenerFavoritos(context)

        val ahoraEsFavorita = if (favoritos.contains(song.path)) {
            favoritos.remove(song.path)
            false
        } else {
            favoritos.add(song.path)
            true
        }

        guardar(context, favoritos)
        return ahoraEsFavorita
    }

    /** Se llama al eliminar una canción: la saca de favoritos si estaba. */
    fun quitar(context: Context, song: Song) {
        val favoritos = obtenerFavoritos(context)
        if (favoritos.remove(song.path)) guardar(context, favoritos)
    }

    private fun guardar(context: Context, favoritos: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putStringSet(KEY_FAVORITES, favoritos)
        }
    }
}