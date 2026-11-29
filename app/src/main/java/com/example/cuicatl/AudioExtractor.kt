package com.example.cuicatl

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Log
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder

/**
 * Convierte el audio de un video (o un fragmento de una canción) a MP3, todo dentro del teléfono.
 *
 * Cadena de conversión:
 *    archivo -> MediaExtractor (saca la pista de audio comprimida)
 *            -> MediaCodec     (la decodifica a PCM, audio "crudo")
 *            -> LAME           (librería AndroidLame: codifica el PCM a MP3, 192 kbps)
 *            -> archivo .mp3 en Música/Cuicatl
 *
 * Se usa para dos cosas: [extract] (audio de un video) y [recortar] (fragmento A-B del reproductor).
 * Todo es bloqueante: se debe llamar desde un hilo en segundo plano (ver Background).
 */
object AudioExtractor {

    // Se lanza cuando el usuario cancela la extracción a la mitad.
    class CancelledException : IOException("Extracción cancelada")

    // Artista que se escribe en la etiqueta ID3 del MP3 creado, y etiqueta para los mensajes de registro
    private const val ARTISTA = "Cuicatl"
    private const val TAG = "CuicatlAudio"

    /** Parte del audio que se convierte, en microsegundos. Por defecto, todo. (inicioUs = punto A, finUs = punto B) */
    private class Rango(val inicioUs: Long = 0L, val finUs: Long = Long.MAX_VALUE) {
        val completo: Boolean get() = inicioUs == 0L && finUs == Long.MAX_VALUE
    }

    // Frecuencias de muestreo que MP3 admite directamente; las demás se convierten a 44100 Hz
    private val SAMPLE_RATES_MP3 = setOf(8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000)

    /**
     * Extrae el audio de [source] y lo guarda como .mp3. Bloqueante: llamar desde un hilo.
     * Devuelve la ruta final del archivo.
     *
     * @param name       nombre que tendrá el MP3 (se limpia y se le pone la extensión .mp3)
     * @param isCancelled se consulta seguido; si devuelve true se cancela la conversión
     * @param onProgress avisa el porcentaje (0 a 100)
     */
    fun extract(
        context: Context,
        source: Uri,
        name: String,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit
    ): String = convertir(
        context, { it.setDataSource(context, source, null) }, name, Rango(), isCancelled, onProgress
    )

    /**
     * Recorta de [startMs] a [endMs] una canción del teléfono y la guarda como .mp3
     * (fragmento A-B del reproductor). Bloqueante: llamar desde un hilo.
     */
    fun recortar(
        context: Context,
        sourcePath: String,
        startMs: Int,
        endMs: Int,
        name: String,
        onProgress: (Int) -> Unit
    ): String = convertir(
        context, { it.setDataSource(sourcePath) }, name,
        Rango(startMs * 1000L, endMs * 1000L), { false }, onProgress
    )

    /** Cuerpo común: abre la fuente, elige la pista de audio y la convierte a MP3. */
    private fun convertir(
        context: Context,
        abrirFuente: (MediaExtractor) -> Unit,
        name: String,
        rango: Rango,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit
    ): String {
        // Paso 1: abrir la fuente y buscar la primera pista de audio
        val extractor = MediaExtractor()
        try {
            abrirFuente(extractor)

            var index = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    index = i
                    format = f
                    break
                }
            }
            if (index < 0 || format == null) throw IOException("No se encontró una pista de audio")

            // Paso 2: seleccionar esa pista (y saltar al punto A si se está recortando un fragmento)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            extractor.selectTrack(index)
            if (rango.inicioUs > 0) extractor.seekTo(rango.inicioUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION))
                format.getLong(MediaFormat.KEY_DURATION) else 0L
            val fileName = limpiarNombre(name)
            val titulo = fileName.removeSuffix(".mp3")

            // Paso 3: convertir y guardar. Dónde se guarda depende de la versión de Android
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                escribirConMediaStore(
                    context, extractor, format, mime, durationUs, rango, fileName, titulo,
                    isCancelled, onProgress
                )
            } else {
                escribirEnCarpetaApp(
                    context, extractor, format, mime, durationUs, rango, fileName, titulo,
                    isCancelled, onProgress
                )
            }
            // Siempre se libera el extractor
        } finally {
            extractor.release()
        }
    }

    // Se toma el cuadro del segundo 1 y, si no existe, el primero.
    /** Un cuadro del video para usarlo como portada del audio. */
    fun videoFrame(context: Context, uri: Uri): Bitmap? = try {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: r.getFrameAtTime(0)
        } finally {
            r.release()
        }
    } catch (e: Exception) {
        Log.w(TAG, "No se pudo obtener un cuadro del video", e)
        null
    }

    // Se crea el archivo "pendiente" (IS_PENDING = 1) para que otras apps no lo vean a medias;
    // al terminar de convertir se marca como listo. Si algo falla, se borra el archivo incompleto.
    // ---------- Android 10+: Música/Cuicatl ----------
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun escribirConMediaStore(
        context: Context, extractor: MediaExtractor, format: MediaFormat, mime: String,
        durationUs: Long, rango: Rango, fileName: String, titulo: String,
        isCancelled: () -> Boolean, onProgress: (Int) -> Unit
    ): String {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Cuicatl")
            put(MediaStore.Audio.Media.TITLE, titulo)
            put(MediaStore.Audio.Media.ARTIST, ARTISTA)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("No se pudo crear el archivo")

        try {
            val salida = resolver.openOutputStream(uri)
                ?: throw IOException("No se pudo escribir el archivo")
            salida.use {
                transcodificar(
                    extractor, format, mime, durationUs, rango,
                    BufferedOutputStream(it, 64 * 1024), titulo, isCancelled, onProgress
                )
            }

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

    // Carpeta Música propia de la app; si el nombre ya existe se agrega " (1)", " (2)"... y al final se avisa al escáner de medios.
    // ---------- Android 9 o menor: carpeta privada de la app ----------
    private fun escribirEnCarpetaApp(
        context: Context, extractor: MediaExtractor, format: MediaFormat, mime: String,
        durationUs: Long, rango: Rango, fileName: String, titulo: String,
        isCancelled: () -> Boolean, onProgress: (Int) -> Unit
    ): String {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        dir.mkdirs()
        var file = File(dir, fileName)
        var i = 1
        while (file.exists()) {
            file = File(dir, fileName.removeSuffix(".mp3") + " ($i).mp3")
            i++
        }
        try {
            FileOutputStream(file).use { fos ->
                transcodificar(
                    extractor, format, mime, durationUs, rango,
                    BufferedOutputStream(fos, 64 * 1024), titulo, isCancelled, onProgress
                )
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        MediaScannerConnection.scanFile(
            context, arrayOf(file.absolutePath), arrayOf("audio/mpeg"), null
        )
        return file.absolutePath
    }

    /**
     * Audio -> PCM (MediaCodec) -> MP3 (LAME) -> [out]. Solo se conserva lo que cae dentro de [rango].
     */
    private fun transcodificar(
        extractor: MediaExtractor, format: MediaFormat, mime: String, durationUs: Long,
        rango: Rango, out: OutputStream, titulo: String,
        isCancelled: () -> Boolean, onProgress: (Int) -> Unit
    ) {
        // Decodificador que corresponda al formato del audio (AAC, MP3, etc.); si el teléfono no lo tiene, se avisa con un mensaje claro
        val decoder = try {
            MediaCodec.createDecoderByType(mime)
        } catch (e: Exception) {
            throw IOException("Tu teléfono no puede decodificar el audio de este video («$mime»).", e)
        }

        // El codificador LAME se crea cuando llega el primer bloque de audio, porque hasta entonces no se conoce la frecuencia ni los canales reales
        var lame: AndroidLame? = null
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            var entradaLista = false
            var salidaLista = false
            var canales = 2
            var rate = 44100
            // Base del porcentaje: el fragmento, o la duración total si se convierte todo
            // Base para calcular el porcentaje: el largo del fragmento, o la duración total si se convierte todo
            val span = if (rango.finUs != Long.MAX_VALUE) rango.finUs - rango.inicioUs else durationUs
            var mp3buf = ByteArray(0)
            var ultimo = -1

            while (!salidaLista) {
                if (isCancelled()) throw CancelledException()

                // 1) Alimentar el decodificador con audio comprimido
                if (!entradaLista) {
                    val i = decoder.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = decoder.getInputBuffer(i)
                            ?: throw IOException("No se pudo leer el audio del video")
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0 || extractor.sampleTime > rango.finUs) {
                            decoder.queueInputBuffer(
                                i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            entradaLista = true
                        } else {
                            val t = extractor.sampleTime
                            decoder.queueInputBuffer(i, 0, size, t, 0)
                            if (span > 0) {
                                val pct = ((t - rango.inicioUs) * 100 / span).toInt().coerceIn(0, 99)
                                if (pct != ultimo) {
                                    ultimo = pct
                                    onProgress(pct)
                                }
                            }
                            extractor.advance()
                        }
                    }
                }

                // 2) Tomar el PCM decodificado y pasarlo a MP3
                val o = decoder.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    if (info.size > 0) {
                        var enc = lame
                        if (enc == null) {
                            // El formato real de salida se conoce al recibir el primer bloque
                            val of = decoder.outputFormat
                            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            canales = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            if (of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                                of.getInteger(MediaFormat.KEY_PCM_ENCODING) != AudioFormat.ENCODING_PCM_16BIT
                            ) {
                                throw IOException("El audio de este video usa un formato PCM no compatible.")
                            }
                            enc = crearLame(rate, if (canales == 1) 1 else 2, titulo)
                            lame = enc
                        }

                        val bb = decoder.getOutputBuffer(o)
                        if (bb != null) {
                            bb.position(info.offset)
                            bb.limit(info.offset + info.size)
                            val pcm = ShortArray(info.size / 2)
                            bb.order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)

                            val porCanal = pcm.size / canales
                            // El decoder arranca antes de A: se descarta lo anterior a A y lo posterior a B
                            val pts = info.presentationTimeUs
                            val desde = if (pts < rango.inicioUs)
                                ((rango.inicioUs - pts) * rate / 1_000_000L).toInt().coerceAtMost(porCanal)
                            else 0
                            val hasta = if (rango.finUs == Long.MAX_VALUE) porCanal
                            else ((rango.finUs - pts) * rate / 1_000_000L)
                                .coerceIn(desde.toLong(), porCanal.toLong()).toInt()
                            val n = hasta - desde

                            if (n > 0) {
                                // Tamaño recomendado por LAME para el búfer de salida: 1.25 x muestras + 7200 bytes
                                val necesario = n * 5 / 4 + 7200
                                if (mp3buf.size < necesario) mp3buf = ByteArray(necesario)

                                // Según los canales: mono, estéreo, o más de 2 (de esos solo se usan los dos frontales)
                                val bytes = when (canales) {
                                    1 -> {
                                        val mono = if (rango.completo) pcm else pcm.copyOfRange(desde, hasta)
                                        enc.encode(mono, mono, n, mp3buf)
                                    }
                                    2 -> {
                                        val est = if (rango.completo) pcm
                                        else pcm.copyOfRange(desde * 2, hasta * 2)
                                        enc.encodeBufferInterLeaved(est, n, mp3buf)
                                    }
                                    else -> {
                                        // Más de 2 canales: se usan solo los frontales (izq. y der.)
                                        val estereo = ShortArray(n * 2)
                                        for (k in 0 until n) {
                                            val base = (desde + k) * canales
                                            estereo[2 * k] = pcm[base]
                                            estereo[2 * k + 1] = pcm[base + 1]
                                        }
                                        enc.encodeBufferInterLeaved(estereo, n, mp3buf)
                                    }
                                }
                                // LAME devuelve un número negativo si falló; 0 significa que aún no tiene nada que escribir
                                if (bytes < 0) throw IOException("Error al codificar el MP3 (código $bytes)")
                                if (bytes > 0) out.write(mp3buf, 0, bytes)
                            }
                        }
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) salidaLista = true
                }
            }

            // 3) Vaciar lo que LAME tenga pendiente
            val enc = lame ?: throw IOException("No se pudo obtener audio de este video")
            if (mp3buf.size < 7200) mp3buf = ByteArray(7200)
            val resto = enc.flush(mp3buf)
            if (resto > 0) out.write(mp3buf, 0, resto)
            out.flush()
            onProgress(100)
        } finally {
            try {
                lame?.close()
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo cerrar LAME", e)
            }
            try {
                decoder.stop()
            } catch (e: Exception) {
                Log.w(TAG, "El decodificador ya estaba detenido", e)
            }
            decoder.release()
        }
    }

    /**
     * Configura LAME: 192 kbps, calidad 3, modo mono o estéreo y etiquetas ID3 (título y artista).
     */
    private fun crearLame(sampleRate: Int, canalesSalida: Int, titulo: String): AndroidLame {
        val salida = if (sampleRate in SAMPLE_RATES_MP3) sampleRate else 44100
        return LameBuilder()
            .setInSampleRate(sampleRate)
            .setOutSampleRate(salida)
            .setOutChannels(canalesSalida)
            .setMode(if (canalesSalida == 1) LameBuilder.Mode.MONO else LameBuilder.Mode.JSTEREO)
            .setOutBitrate(192)
            .setQuality(3)
            .setId3tagTitle(titulo)
            .setId3tagArtist(ARTISTA)
            .build()
    }

    /**
     * Quita caracteres no permitidos en nombres de archivo, quita una extensión previa y agrega siempre ".mp3".
     */
    private fun limpiarNombre(raw: String): String {
        var n = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trimEnd('.')
        if (n.isBlank()) n = "audio_${System.currentTimeMillis()}"
        val ext = n.substringAfterLast('.', "")
        if (ext.length in 2..4 && ext.all { it.isLetterOrDigit() }) n = n.substringBeforeLast('.')
        return "$n.mp3"
    }
}