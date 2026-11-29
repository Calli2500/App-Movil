package com.example.cuicatl

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Descarga un archivo de audio desde un enlace https y lo guarda en la biblioteca del teléfono.
 *
 * Pasos de una descarga:
 *  1. Abre la conexión siguiendo redirecciones (abrirConexion).
 *  2. Lee los primeros bytes para reconocer el formato real (detectarAudio), porque algunos
 *     servidores mandan un tipo equivocado.
 *  3. Elige un nombre limpio y seguro para el archivo (limpiarNombre).
 *  4. Guarda el archivo: en Música/Cuicatl con MediaStore (Android 10+) o en la carpeta de la app
 *     (Android 9 o menos).
 * Todo es bloqueante: se debe llamar desde un hilo en segundo plano (ver Background).
 */
object Downloader {

    // Se lanza cuando el usuario cancela la descarga a la mitad.
    class CancelledException : IOException("Descarga cancelada")

    // Extensiones de audio que la app reconoce.
    private val EXTENSIONES = setOf("mp3", "m4a", "ogg", "wav", "flac", "aac", "opus")

    /**
     * Descarga [url] a la biblioteca. Bloqueante: llamar desde un hilo.
     * Devuelve la ruta final del archivo.
     *
     * @param fileName   nombre que se quiere usar (si es null se saca del servidor o del enlace)
     * @param isCancelled se consulta seguido; si devuelve true la descarga se detiene
     * @param onStart    avisa el nombre final del archivo antes de empezar a descargar
     * @param onProgress avisa cuántos bytes van (done) de cuántos en total (total vale -1 si el servidor no informa el tamaño)
     */
    fun download(
        context: Context,
        url: String,
        fileName: String? = null,
        isCancelled: () -> Boolean = { false },
        onStart: (String) -> Unit = {},
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }
    ): String {
        // Paso 1: conexión (con redirecciones)
        val conn = abrirConexion(url)
        try {
            val code = conn.responseCode
            // Cualquier respuesta que no sea 2xx es un error
            if (code !in 200..299) throw IOException("El servidor respondió $code")

            val mime = conn.contentType ?: ""

            // Se leen los primeros bytes para reconocer el formato real,
            // porque algunos servidores mandan el tipo equivocado (ej. MP3 como text/html).
            val input = BufferedInputStream(conn.inputStream, 64 * 1024)
            input.mark(1024)
            val header = ByteArray(512)
            var n = 0
            while (n < header.size) {
                val r = input.read(header, n, header.size - n)
                if (r < 0) break
                n += r
            }
            input.reset()

            val tipoReal = detectarAudio(header, n)
            if (tipoReal == null && mime.startsWith("text/", ignoreCase = true)) {
                throw IOException(
                    "Ese enlace es una página web, no un archivo de audio directo (${conn.url.host})."
                )
            }

            val name = limpiarNombre(fileName ?: nombreSugerido(conn, url), tipoReal ?: extensionPorMime(mime))
            onStart(name)
            val total = conn.contentLengthLong

            // Paso 4: dónde se guarda depende de la versión de Android
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                guardarConMediaStore(context, input, name, total, isCancelled, onProgress)
            } else {
                guardarEnCarpetaApp(context, input, name, total, isCancelled, onProgress)
            }
            // Siempre se cierra la conexión, haya salido bien o mal
        } finally {
            conn.disconnect()
        }
    }

    // Se crea el archivo "pendiente" (IS_PENDING = 1) para que otras apps no lo vean a medias;
    // al terminar de copiar se marca como listo. Si algo falla, se borra el archivo incompleto.
    // ---------- Android 10+: Música/Cuicatl ----------
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun guardarConMediaStore(
        context: Context, input: InputStream, name: String, total: Long,
        isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit
    ): String {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimePorNombre(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Cuicatl")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri: Uri = resolver.insert(collection, values)
            ?: throw IOException("No se pudo crear el archivo")

        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("No se pudo escribir el archivo")
            out.use { input.use { inp -> copiar(inp, it, total, isCancelled, onProgress) } }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        return resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: ""
    }

    // En estas versiones se usa la carpeta Música propia de la app y se avisa al escáner de medios.
    // ---------- Android 9 o menor: carpeta privada de la app ----------
    private fun guardarEnCarpetaApp(
        context: Context, input: InputStream, name: String, total: Long,
        isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit
    ): String {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        dir.mkdirs()
        val file = archivoUnico(dir, name)
        try {
            file.outputStream().use { out ->
                input.use { inp -> copiar(inp, out, total, isCancelled, onProgress) }
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        MediaScannerConnection.scanFile(
            context, arrayOf(file.absolutePath), arrayOf(mimePorNombre(name)), null
        )
        return file.absolutePath
    }

    // Copia el flujo de entrada al de salida en bloques de 16 KB.
    // Revisa la cancelación en cada bloque y avisa el progreso como máximo cada 200 ms.
    // ---------- Utilidades ----------
    private fun copiar(
        input: InputStream, output: OutputStream, total: Long,
        isCancelled: () -> Boolean, onProgress: (Long, Long) -> Unit
    ) {
        val buffer = ByteArray(16 * 1024)
        var done = 0L
        var ultimo = 0L
        while (true) {
            if (isCancelled()) throw CancelledException()
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            done += n
            val ahora = System.currentTimeMillis()
            if (ahora - ultimo > 200) {
                ultimo = ahora
                onProgress(done, total)
            }
        }
        onProgress(done, total)
    }

    // Cada formato empieza con una "firma" conocida: ID3 (mp3), OggS (ogg), fLaC (flac), RIFF/WAVE (wav), ftyp (m4a).
    /** Reconoce el formato de audio por sus primeros bytes. Devuelve la extensión o null. */
    private fun detectarAudio(h: ByteArray, n: Int): String? {
        if (n < 4) return null
        fun txt(i: Int, len: Int) = String(h, i, len, Charsets.ISO_8859_1)
        val b0 = h[0].toInt() and 0xFF
        val b1 = h[1].toInt() and 0xFF
        return when {
            txt(0, 3) == "ID3" -> "mp3"
            b0 == 0xFF && (b1 and 0xE0) == 0xE0 ->
                if ((b1 and 0x06) == 0) "aac" else "mp3" // ADTS (AAC) vs. cuadro MPEG
            txt(0, 4) == "OggS" -> "ogg"
            txt(0, 4) == "fLaC" -> "flac"
            n >= 12 && txt(0, 4) == "RIFF" && txt(8, 4) == "WAVE" -> "wav"
            n >= 12 && txt(4, 4) == "ftyp" -> "m4a"
            else -> null
        }
    }

    // Máximo 6 redirecciones y tiempos de espera de 15 s (conectar) y 20 s (leer) para no quedarse colgado.
    /** Abre la conexión siguiendo redirecciones (incluso http -> https). */
    private fun abrirConexion(urlInicial: String): HttpURLConnection {
        var actual = urlInicial
        repeat(6) {
            val c = URL(actual).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Cuicatl")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirección inválida")
                actual = URL(URL(actual), loc).toString()
                c.disconnect()
            } else {
                return c
            }
        }
        throw IOException("Demasiadas redirecciones")
    }

    // Elige el nombre del archivo: primero el que manda el servidor (Content-Disposition),
    // si no el último tramo del enlace y, si tampoco hay, uno con la hora actual.
    private fun nombreSugerido(conn: HttpURLConnection, url: String): String {
        val deCabecera = conn.getHeaderField("Content-Disposition")?.let { cd ->
            Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                .find(cd)?.groupValues?.get(1)?.let { Uri.decode(it) }
        }?.takeIf { it.isNotBlank() }
        val deUrl = Uri.decode(Uri.parse(url).lastPathSegment ?: "").takeIf { it.isNotBlank() }
        return deCabecera ?: deUrl ?: "descarga_${System.currentTimeMillis()}"
    }

    // Quita caracteres no permitidos en nombres de archivo y agrega la extensión si falta.
    private fun limpiarNombre(raw: String, extensionPorDefecto: String): String {
        var n = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')
        if (n.isBlank()) n = "descarga_${System.currentTimeMillis()}"
        val ext = n.substringAfterLast('.', "").lowercase()
        if (ext !in EXTENSIONES) n += ".$extensionPorDefecto"
        return n
    }

    // Si el contenido no se pudo reconocer, se adivina la extensión por el tipo MIME del servidor (mp3 por defecto).
    private fun extensionPorMime(mime: String): String {
        val m = mime.lowercase()
        return when {
            "mpeg" in m || "mp3" in m -> "mp3"
            "mp4" in m || "m4a" in m -> "m4a"
            "ogg" in m -> "ogg"
            "wav" in m -> "wav"
            "flac" in m -> "flac"
            "aac" in m -> "aac"
            else -> "mp3"
        }
    }

    // Tipo MIME que se registra en MediaStore según la extensión.
    private fun mimePorNombre(name: String): String =
        when (name.substringAfterLast('.', "").lowercase()) {
            "m4a" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/x-wav"
            "flac" -> "audio/flac"
            "aac" -> "audio/aac"
            else -> "audio/mpeg"
        }

    // Si ya existe un archivo con ese nombre, agrega " (1)", " (2)"... para no sobrescribirlo.
    private fun archivoUnico(dir: File, nombre: String): File {
        var f = File(dir, nombre)
        if (!f.exists()) return f
        val base = nombre.substringBeforeLast('.', nombre)
        val ext = if (nombre.contains('.')) "." + nombre.substringAfterLast('.') else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i)$ext")
            i++
        }
        return f
    }
}