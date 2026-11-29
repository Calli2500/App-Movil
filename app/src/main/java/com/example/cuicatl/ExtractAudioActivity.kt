package com.example.cuicatl

import android.Manifest
import android.content.ComponentName
import android.util.Log
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Extrae el audio de un video del teléfono y lo guarda como MP3 en la biblioteca.
 * Flujo: elegir video -> vista previa -> poner nombre -> convertir (con progreso y cancelación).
 * La vista previa usa Media3 (ExoPlayer + PlayerView), el mismo reproductor de la pestaña Videos.
 */
class ExtractAudioActivity : AppCompatActivity() {

    // "cancelled" lo lee el hilo de conversión; @Volatile asegura que vea el cambio hecho desde la pantalla
    @Volatile private var cancelled = false
    private var working = false      // true mientras se convierte (evita lanzar dos extracciones)
    private var videoUri: Uri? = null // video elegido por el usuario

    // Vistas de la pantalla
    private lateinit var root: View
    private lateinit var group: View
    private lateinit var tvVideoName: TextView
    private lateinit var tvVideoMeta: TextView
    private lateinit var etOutputName: EditText
    private lateinit var btnExtract: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    // Vista previa del video: el reproductor se crea al elegir un video y se libera al salir
    private lateinit var pvPreview: PlayerView
    private var player: ExoPlayer? = null

    // Conexión con el servicio de música: sirve para reproducir el audio recién extraído
    private var musicService: MusicService? = null
    private var serviceBound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as MusicService.LocalBinder).getService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    // Selector de video del sistema (no necesita permisos)
    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) videoElegido(uri)
    }

    // Permiso de notificaciones (Android 13+). Se extrae el audio aunque se rechace.
    private val askNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { comenzarExtraccion() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_extract_audio)

        // ----- Vistas y márgenes del sistema -----
        root = findViewById(R.id.content_root_extract)
        root.applySystemBarInsets()

        group = findViewById(R.id.groupVideo)
        tvVideoName = findViewById(R.id.tvVideoName)
        tvVideoMeta = findViewById(R.id.tvVideoMeta)
        etOutputName = findViewById(R.id.etOutputName)
        btnExtract = findViewById(R.id.btnExtract)
        progressBar = findViewById(R.id.pbExtract)
        tvStatus = findViewById(R.id.tvExtractStatus)
        pvPreview = findViewById(R.id.pvPreview)

        // ----- Botones -----
        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.btnPickVideo).setOnClickListener {
            if (!working) pickVideo.launch("video/*")
        }
        btnExtract.setOnClickListener { pedirPermisoYExtraer() }

        // Canal de notificaciones listo desde el principio
        AppNotifications.ensureChannels(this)
    }

    // El servicio se conecta mientras la pantalla está visible y se suelta al salir
    override fun onStart() {
        super.onStart()
        serviceBound = bindService(
            Intent(this, MusicService::class.java), connection, BIND_AUTO_CREATE
        )
    }

    override fun onStop() {
        super.onStop()
        player?.pause() // la vista previa no sigue sonando en segundo plano
        if (serviceBound) {
            unbindService(connection)
            serviceBound = false
        }
        musicService = null
    }

    override fun onDestroy() {
        super.onDestroy()
        // Se libera el reproductor de la vista previa (si no, seguiría usando memoria y el decodificador)
        pvPreview.player = null
        player?.release()
        player = null
        // Si el usuario cierra la pantalla, se avisa al hilo de conversión para que se detenga
        if (isFinishing) cancelled = true
    }

    // ---------- Selección del video ----------
    /** Se llama al elegir un video: lee su nombre y duración y muestra el formulario. */
    private fun videoElegido(uri: Uri) {
        videoUri = uri
        val nombre = nombreDe(uri)

        var duracionMs = 0L
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(this, uri)
                duracionMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
            } finally {
                r.release()
            }
        } catch (e: Exception) {
            Log.w("CuicatlExtract", "No se pudo leer la duración del video", e)
        }

        tvVideoName.text = nombre
        tvVideoMeta.text = if (duracionMs > 0) {
            "Duración: ${formatDuration((duracionMs / 1000).toInt())}"
        } else "Video seleccionado"
        etOutputName.setText(nombre.substringBeforeLast('.', nombre))
        group.visibility = View.VISIBLE
        prepararVistaPrevia(uri)
        progressBar.visibility = View.GONE
        tvStatus.text = ""
    }

    /**
     * Crea el reproductor de la vista previa. Queda en pausa (playWhenReady = false) y muestra
     * el primer cuadro del video; el usuario decide si lo reproduce con los controles.
     */
    private fun prepararVistaPrevia(uri: Uri) {
        player?.release() // si ya había un video elegido antes, se descarta su reproductor

        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true // maneja el foco de audio: si suena la vista previa, la música se pausa sola
            )
            .build()

        // Si el video no se puede mostrar, se oculta la vista previa; la extracción sigue disponible
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                pvPreview.visibility = View.GONE
            }
        })

        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        pvPreview.player = exo
        pvPreview.visibility = View.VISIBLE
        player = exo
    }

    /** Nombre del archivo según el sistema; si no lo da, se usa el último tramo de la dirección. */
    private fun nombreDe(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) {
                val n = it.getString(0)
                if (!n.isNullOrBlank()) return n
            }
        }
        return uri.lastPathSegment ?: "video"
    }

    // ---------- Extracción ----------
    /** Pide el permiso de notificaciones (Android 13+) y después empieza; si lo rechazan, extrae igual. */
    private fun pedirPermisoYExtraer() {
        if (working || videoUri == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            comenzarExtraccion()
        }
    }

    /** Prepara la pantalla (barra, botón) y lanza la conversión del audio en segundo plano. */
    private fun comenzarExtraccion() {
        val uri = videoUri ?: return
        if (working) return
        val nombre = etOutputName.text.toString().trim().ifBlank { "audio" }

        working = true
        player?.pause()
        btnExtract.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        tvStatus.text = getString(R.string.extract_converting)

        // La conversión puede tardar: se hace fuera del hilo principal
        Background.run {
            try {
                val path = AudioExtractor.extract(
                    context = this@ExtractAudioActivity,
                    source = uri,
                    name = nombre,
                    isCancelled = { cancelled },
                    onProgress = { pct ->
                        Background.ui {
                            progressBar.isIndeterminate = false
                            progressBar.progress = pct
                            tvStatus.text = getString(R.string.extract_converting_pct, pct)
                        }
                    }
                )

                // Nombre y portada (un cuadro del video) para la biblioteca
                val song = Song(path, nombre, "Cuicatl")
                SongStore.setCustomTitle(this@ExtractAudioActivity, song, nombre)
                SongStore.setCustomArtist(this@ExtractAudioActivity, song, song.artist)
                AudioExtractor.videoFrame(this@ExtractAudioActivity, uri)?.let {
                    SongStore.saveBitmap(this@ExtractAudioActivity, song, it)
                }

                Background.ui { terminado(song) }
            } catch (e: AudioExtractor.CancelledException) {
                Log.d("CuicatlExtract", "Extracción cancelada", e)
            } catch (e: Exception) {
                Background.ui { if (!isDestroyed) fallo(e) }
            }
        }
    }

    /** La conversión terminó bien: avisa con notificación y ofrece reproducir el audio. */
    private fun terminado(song: Song) {
        working = false
        if (isDestroyed) {
            AppNotifications.notifyExtractionDone(applicationContext, song.originalTitle)
            return
        }
        btnExtract.isEnabled = true
        progressBar.visibility = View.GONE
        tvStatus.text = getString(R.string.extract_saved)

        AppNotifications.notifyExtractionDone(this, song.originalTitle)

        Snackbar.make(root, "Audio extraído: ${song.originalTitle}", Snackbar.LENGTH_LONG)
            .setAction("REPRODUCIR") { reproducir(song) }
            .setActionTextColor(ContextCompat.getColor(this, R.color.snack_action))
            .show()
    }

    /** La conversión falló: restablece la pantalla y muestra el motivo. */
    private fun fallo(e: Exception) {
        working = false
        btnExtract.isEnabled = true
        progressBar.visibility = View.GONE
        tvStatus.text = ""
        AlertDialog.Builder(this)
            .setTitle("No se pudo extraer el audio")
            .setMessage(e.message ?: "Error desconocido")
            .setPositiveButton("Entendido", null)
            .show()
    }

    /** Manda el audio extraído al reproductor y abre la pantalla del reproductor. */
    private fun reproducir(song: Song) {
        val service = musicService
        if (service == null) {
            Snackbar.make(root, "Reproductor no listo, intenta de nuevo", Snackbar.LENGTH_SHORT).show()
            return
        }
        service.playQueue(listOf(song), 0)
        startActivity(Intent(this, PlayerActivity::class.java))
    }
}