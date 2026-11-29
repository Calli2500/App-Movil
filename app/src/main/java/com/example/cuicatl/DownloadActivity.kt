package com.example.cuicatl

import android.content.ClipboardManager
import androidx.core.net.toUri
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView

/**
 * Pantalla "Descargas": el usuario pega un enlace https de un archivo de audio y la app lo descarga.
 * Cada descarga aparece como una tarjeta con título, porcentaje, barra y estado.
 * Desde aquí también se llega a la búsqueda gratuita (Jamendo) y a la extracción de audio de un video.
 */
class DownloadActivity : AppCompatActivity() {

    // Campo donde se pega el enlace y contenedor donde se van agregando las tarjetas de descarga
    private lateinit var etUrl: EditText
    private lateinit var container: LinearLayout

    /** Las vistas de una tarjeta de descarga, juntas para actualizarlas fácilmente. */
    private class DlCard(
        val title: TextView,
        val percent: TextView,
        val bar: ProgressBar,
        val status: TextView
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_download)

        // Deja espacio para la barra de estado y la de navegación (pantalla de borde a borde)
        findViewById<View>(R.id.content_root_download).applySystemBarInsets()

        etUrl = findViewById(R.id.etUrl)
        container = findViewById(R.id.containerDownloads)

        // ----- Menú lateral: lleva a las otras pantallas -----
        val drawerLayout = findViewById<DrawerLayout>(R.id.drawerLayoutDownload)
        val navView = findViewById<NavigationView>(R.id.nav_view_download)
        DrawerHeader.enlazar(drawerLayout, navView)
        findViewById<ImageView>(R.id.btnMenu).setOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }
        navView.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                R.id.nav_inicio -> {
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                }
                R.id.nav_favoritos -> {
                    startActivity(Intent(this, FavoritesActivity::class.java))
                    finish()
                }
                R.id.nav_reproductor -> {
                    startActivity(Intent(this, PlayerActivity::class.java))
                    finish()
                }
                // Playlists vive en la biblioteca: abrimos MainActivity directo en la pestaña 2
                R.id.nav_playlists -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_TAB, 2)
                    )
                    finish()
                }
                // Videos ocultos también vive en MainActivity: le pedimos que abra ese diálogo al entrar
                R.id.nav_videos_ocultos -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_TAB, 1)
                            .putExtra(MainActivity.EXTRA_VIDEOS_OCULTOS, true)
                    )
                    finish()
                }
                // Cuenta y Acerca de se abren encima, sin cerrar esta pantalla
                R.id.nav_cuenta -> startActivity(Intent(this, AccountActivity::class.java))
                // El selector de tema solo necesita una Activity para mostrar su diálogo
                R.id.nav_tema -> ThemeHelper.mostrarDialogo(this)
                R.id.nav_acerca -> startActivity(Intent(this, AboutActivity::class.java))
            }
            drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        // ----- Accesos a las otras formas de agregar música -----
        findViewById<Button>(R.id.btnSearchFree).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }

        findViewById<Button>(R.id.btnExtractAudio).setOnClickListener {
            startActivity(Intent(this, ExtractAudioActivity::class.java))
        }

        // ----- Botón "pegar": copia el texto del portapapeles al campo del enlace -----
        findViewById<ImageView>(R.id.btnPaste).setOnClickListener {
            val cm = getSystemService(ClipboardManager::class.java)
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "El portapapeles está vacío", Toast.LENGTH_SHORT).show()
            } else {
                etUrl.setText(text.trim())
                etUrl.setSelection(etUrl.text.length)
            }
        }

        // ----- Botón "descargar" -----
        findViewById<Button>(R.id.btnDownloadMp3).setOnClickListener { iniciarDescarga() }
    }

    /** Valida el enlace, crea la tarjeta de la descarga y la inicia. */
    private fun iniciarDescarga() {
        var url = etUrl.text.toString().trim()
        if (url.isEmpty()) {
            Toast.makeText(this, "Pega primero un enlace", Toast.LENGTH_SHORT).show()
            return
        }
        // Seguridad: solo se aceptan enlaces cifrados. Si no trae esquema, se asume https
        if (url.startsWith("http://", ignoreCase = true)) {
            Toast.makeText(this, "Solo se permiten enlaces https://", Toast.LENGTH_SHORT).show()
            return
        }
        if (!url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }

        // Se crea la tarjeta visual de esta descarga y se coloca arriba de las anteriores
        val view = LayoutInflater.from(this).inflate(R.layout.item_download, container, false)
        val card = DlCard(
            view.findViewById(R.id.tvDlTitle),
            view.findViewById(R.id.tvDlPercent),
            view.findViewById(R.id.pbDl),
            view.findViewById(R.id.tvDlStatus)
        )
        card.title.text = url.toUri().host ?: url
        container.addView(view, 0)
        etUrl.setText("")

        descargar(url, card)
    }

    // Descarga fuera del hilo principal; los cambios de pantalla se mandan con Background.ui
    private fun descargar(url: String, card: DlCard) {
        Background.run {
            try {
                Downloader.download(
                    context = applicationContext,
                    url = url,
                    onStart = { name ->
                        Background.ui {
                            card.title.text = name
                            card.status.text = getString(R.string.dl_downloading)
                        }
                    },
                    onProgress = { done, total ->
                        Background.ui {
                            if (total > 0) {
                                val p = (done * 100 / total).toInt()
                                card.bar.progress = p
                                card.percent.text = getString(R.string.percent_format, p)
                                card.status.text = getString(
                                    R.string.dl_progress_of, formatSize(done), formatSize(total)
                                )
                            } else {
                                card.bar.isIndeterminate = true
                                card.status.text = formatSize(done)
                            }
                        }
                    }
                )
                Background.ui {
                    card.bar.isIndeterminate = false
                    card.bar.progress = 100
                    card.percent.text = getString(R.string.dl_done)
                    card.status.text = getString(R.string.dl_saved)
                }
            } catch (e: Exception) {
                Background.ui {
                    card.bar.isIndeterminate = false
                    card.percent.text = getString(R.string.dl_error)
                    card.status.text = e.message ?: getString(R.string.dl_failed)
                }
            }
        }
    }
}