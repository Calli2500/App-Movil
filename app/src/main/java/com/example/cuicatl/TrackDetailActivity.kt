package com.example.cuicatl

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.util.Log
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.google.android.material.snackbar.Snackbar

/**
 * Detalle de una canción de Jamendo: carátula, artista, álbum, duración y licencia.
 * Permite descargarla a la biblioteca (con confirmación) y abrir el texto de su licencia.
 * Recibe todos los datos por Intent (ver [intentFor]).
 */
class TrackDetailActivity : AppCompatActivity() {

    companion object {
        // Claves de los datos que viajan en el Intent
        const val EXTRA_NAME = "track_name"
        const val EXTRA_ARTIST = "track_artist"
        const val EXTRA_ALBUM = "track_album"
        const val EXTRA_DURATION = "track_duration"
        const val EXTRA_IMAGE = "track_image"
        const val EXTRA_DOWNLOAD = "track_download"
        const val EXTRA_ALLOWED = "track_allowed"
        const val EXTRA_LICENSE = "track_license"

        const val EXTRA_ID = "track_id"

        /** Arma el Intent con los datos de la canción (putExtra). */
        fun intentFor(context: Context, t: JamendoTrack): Intent =
            Intent(context, TrackDetailActivity::class.java).apply {
                putExtra(EXTRA_NAME, t.name)
                putExtra(EXTRA_ARTIST, t.artist)
                putExtra(EXTRA_ALBUM, t.album)
                putExtra(EXTRA_DURATION, t.durationSec)
                putExtra(EXTRA_IMAGE, t.imageUrl)
                putExtra(EXTRA_DOWNLOAD, t.downloadUrl)
                putExtra(EXTRA_ALLOWED, t.downloadAllowed)
                putExtra(EXTRA_LICENSE, t.licenseUrl)
                putExtra(EXTRA_ID, t.id)
            }
    }

    // "cancelled" lo lee el hilo de descarga; se activa si el usuario sale de la pantalla
    @Volatile private var cancelled = false
    private var downloading = false // evita iniciar dos descargas a la vez

    // Vistas principales
    private lateinit var root: View
    private lateinit var btnDownload: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvStatus: TextView

    // Datos de la canción recibidos por Intent
    private var name = ""

    private var trackId = ""
    private var artist = ""
    private var imageUrl = ""
    private var downloadUrl = ""
    private var allowed = false
    private var licenseUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_track_detail)

        root = findViewById(R.id.content_root_detail)
        root.applySystemBarInsets()

        // Recibimos los datos con getExtra
        name = intent.getStringExtra(EXTRA_NAME) ?: run { finish(); return }
        trackId = intent.getStringExtra(EXTRA_ID) ?: ""
        artist = intent.getStringExtra(EXTRA_ARTIST) ?: ""
        val album = intent.getStringExtra(EXTRA_ALBUM) ?: ""
        val duration = intent.getIntExtra(EXTRA_DURATION, 0)
        imageUrl = intent.getStringExtra(EXTRA_IMAGE) ?: ""
        downloadUrl = intent.getStringExtra(EXTRA_DOWNLOAD) ?: ""
        allowed = intent.getBooleanExtra(EXTRA_ALLOWED, false)
        licenseUrl = intent.getStringExtra(EXTRA_LICENSE) ?: ""

        btnDownload = findViewById(R.id.btnDownloadTrack)
        progressBar = findViewById(R.id.pbDetail)
        tvStatus = findViewById(R.id.tvDetailStatus)

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvDetailTitle).text = name
        findViewById<TextView>(R.id.tvDetailArtist).text = artist
        findViewById<TextView>(R.id.tvDetailMeta).text =
            listOf(album, formatDuration(duration)).filter { it.isNotBlank() }.joinToString(" · ")
        ImageLoader.load(imageUrl, findViewById<ImageView>(R.id.ivDetailCover))

        // Licencia: texto subrayado que abre el enlace oficial
        val tvLicense = findViewById<TextView>(R.id.tvDetailLicense)
        tvLicense.text = getString(R.string.td_license, licenciaCorta())
        tvLicense.paintFlags = tvLicense.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        tvLicense.setOnClickListener { abrirLicencia() }

        // Si el autor no permite descargar, el botón se desactiva y se explica por qué
        if (!allowed || downloadUrl.isBlank()) {
            btnDownload.isEnabled = false
            tvStatus.text = getString(R.string.td_not_allowed)
        }
        btnDownload.setOnClickListener { confirmarDescarga() }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Ciclo de vida: si el usuario sale de la pantalla, se cancela la descarga en curso
        if (isFinishing) cancelled = true
    }

    /** Pregunta antes de descargar, mostrando la licencia de la canción. */
    private fun confirmarDescarga() {
        AlertDialog.Builder(this)
            .setTitle("Descargar canción")
            .setMessage("«$name» de $artist\n\nLicencia: ${licenciaCorta()}\n\n¿Guardarla en tu biblioteca?")
            .setPositiveButton("Descargar") { _, _ -> iniciarDescarga() }
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Ver licencia") { _, _ -> abrirLicencia() }
            .show()
    }

    /** Descarga el MP3, le pone el nombre y la carátula de Jamendo y lo deja en la biblioteca. */
    private fun iniciarDescarga() {
        if (downloading) return
        downloading = true
        btnDownload.isEnabled = false
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        tvStatus.text = getString(R.string.td_connecting)

        // Descarga fuera del hilo principal; la pantalla se actualiza con Background.ui
        Background.run {
            try {
                val path = Downloader.download(
                    context = this@TrackDetailActivity,
                    url = Jamendo.fileUrl(trackId),
                    fileName = "$artist - $name.mp3",
                    isCancelled = { cancelled },
                    onProgress = { done, total ->
                        Background.ui {
                            if (total > 0) {
                                progressBar.isIndeterminate = false
                                progressBar.progress = (done * 100 / total).toInt()
                            }
                            tvStatus.text = if (total > 0)
                                getString(R.string.td_progress, formatSize(done), formatSize(total))
                            else formatSize(done)
                        }
                    }
                )

                // Nombre original y portada de Jamendo para la biblioteca
                val song = Song(path, name, artist)
                SongStore.setCustomTitle(this@TrackDetailActivity, song, name)
                SongStore.setCustomArtist(this@TrackDetailActivity, song, artist)
                ImageLoader.loadBlocking(imageUrl)?.let {
                    SongStore.saveBitmap(this@TrackDetailActivity, song, it)
                }

                Background.ui { terminado() }
            } catch (e: Downloader.CancelledException) {
                Log.d("CuicatlDetail", "Descarga cancelada", e)
            } catch (e: Exception) {
                Background.ui { if (!isDestroyed) fallo(e) }
            }
        }
    }

    /** Descarga lista: restablece la pantalla y ofrece ir a la biblioteca. */
    private fun terminado() {
        if (isDestroyed) return
        downloading = false
        progressBar.visibility = View.GONE
        tvStatus.text = getString(R.string.td_saved)
        btnDownload.isEnabled = true

        Snackbar.make(root, "Descargada: $name", Snackbar.LENGTH_LONG)
            .setAction("VER BIBLIOTECA") {
                val i = Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                startActivity(i)
            }
            .setActionTextColor(ContextCompat.getColor(this, R.color.snack_action))
            .show()
    }

    /** Descarga fallida: muestra el motivo y permite reintentar. */
    private fun fallo(e: Exception) {
        downloading = false
        progressBar.visibility = View.GONE
        btnDownload.isEnabled = true
        tvStatus.text = ""
        AlertDialog.Builder(this)
            .setTitle("No se pudo descargar")
            .setMessage(e.message ?: "Error desconocido")
            .setPositiveButton("Reintentar") { _, _ -> iniciarDescarga() }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /** "http://creativecommons.org/licenses/by-nc-nd/3.0/" -> "CC BY-NC-ND 3.0" */
    private fun licenciaCorta(): String {
        val m = Regex("licenses/([a-z\\-]+)/([0-9.]+)").find(licenseUrl)
            ?: return "Creative Commons"
        return "CC ${m.groupValues[1].uppercase()} ${m.groupValues[2]}"
    }

    /** Abre la licencia en el navegador (solo enlaces http/https). */
    private fun abrirLicencia() {
        if (licenseUrl.isBlank()) return
        // Seguridad: el enlace viene de internet; solo se abren esquemas http/https
        val uri = licenseUrl.toUri()
        if (uri.scheme != "https" && uri.scheme != "http") return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            Log.w("CuicatlDetail", "No hay navegador para abrir la licencia", e)
            Snackbar.make(root, "No hay un navegador para abrir el enlace", Snackbar.LENGTH_SHORT).show()
        }
    }
}