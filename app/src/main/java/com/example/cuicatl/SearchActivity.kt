package com.example.cuicatl

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.snackbar.Snackbar

/**
 * Búsqueda gratuita de música en Jamendo (canciones con licencia Creative Commons).
 * Muestra los resultados por páginas de 20; al tocar uno se abre su detalle para descargarlo.
 */
class SearchActivity : AppCompatActivity() {

    private lateinit var root: View
    private lateinit var etQuery: EditText
    private lateinit var container: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var btnMore: Button

    // Paginación: cuántos resultados por página, qué se buscó y cuántos llevamos
    private val pageSize = 20
    private var currentQuery = ""
    private var offset = 0

    // Se incrementa en cada petición; sirve para ignorar respuestas viejas si el usuario buscó otra cosa
    private var requestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_search)

        // Vistas y márgenes del sistema
        root = findViewById(R.id.content_root_search)
        root.applySystemBarInsets()

        etQuery = findViewById(R.id.etQuery)
        container = findViewById(R.id.containerResults)
        progress = findViewById(R.id.progressSearch)
        tvStatus = findViewById(R.id.tvSearchStatus)
        btnMore = findViewById(R.id.btnLoadMore)

        // Botones: volver, buscar (lupa o tecla "buscar" del teclado) y "cargar más"
        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<ImageView>(R.id.btnDoSearch).setOnClickListener { buscar() }
        btnMore.setOnClickListener { cargarPagina() }
        etQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                buscar()
                true
            } else false
        }

        buscar() // al abrir: lo más popular de la semana
    }

    /** Empieza una búsqueda nueva: limpia la lista anterior y pide la primera página. */
    private fun buscar() {
        currentQuery = etQuery.text.toString().trim()
        offset = 0
        container.removeAllViews()
        tvStatus.text = ""
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etQuery.windowToken, 0)
        cargarPagina()
    }

    /** Pide a Jamendo la siguiente página de resultados (en segundo plano). */
    private fun cargarPagina() {
        val miId = ++requestId
        val q = currentQuery
        val off = offset
        progress.visibility = View.VISIBLE
        btnMore.visibility = View.GONE

        // Búsqueda en segundo plano; si la pantalla se cerró, el resultado se descarta solo
        enSegundoPlano({ Jamendo.search(q, off, pageSize) }) { resultado ->
            // Si el usuario lanzó otra búsqueda mientras tanto, esta respuesta ya no sirve
            if (miId != requestId) return@enSegundoPlano
            resultado
                .onSuccess { mostrar(it) }
                .onFailure { mostrarError(it) }
        }
    }

    /** Dibuja los resultados recibidos y decide si se muestra el botón "cargar más". */
    private fun mostrar(tracks: List<JamendoTrack>) {
        progress.visibility = View.GONE
        if (offset == 0) {
            tvStatus.text = when {
                tracks.isEmpty() -> "Sin resultados para «$currentQuery»"
                currentQuery.isEmpty() -> "Populares de la semana"
                else -> "Resultados para «$currentQuery»"
            }
        }
        tracks.forEach { agregarVista(it) }
        offset += tracks.size
        btnMore.visibility = if (tracks.size == pageSize) View.VISIBLE else View.GONE
    }

    /** Muestra el fallo (por ejemplo sin internet) con un botón para reintentar. */
    private fun mostrarError(e: Throwable) {
        progress.visibility = View.GONE
        if (offset == 0) tvStatus.text = getString(R.string.search_error)
        Snackbar.make(root, e.message ?: "Error de conexión", Snackbar.LENGTH_LONG)
            .setAction("REINTENTAR") { cargarPagina() }
            .setActionTextColor(ContextCompat.getColor(this, R.color.snack_action))
            .show()
    }

    /** Crea la fila de una canción (título, artista, duración y carátula) y la agrega a la lista. */
    private fun agregarVista(t: JamendoTrack) {
        val v = LayoutInflater.from(this).inflate(R.layout.item_track, container, false)
        v.findViewById<TextView>(R.id.tvTrackTitle).text = t.name
        v.findViewById<TextView>(R.id.tvTrackArtist).text =
            if (t.album.isBlank()) t.artist else "${t.artist} · ${t.album}"
        v.findViewById<TextView>(R.id.tvTrackDuration).text = formatDuration(t.durationSec)
        ImageLoader.load(t.imageUrl, v.findViewById<ImageView>(R.id.ivTrackCover))

        // Intent explícito + putExtra (ver TrackDetailActivity.intentFor)
        v.setOnClickListener { startActivity(TrackDetailActivity.intentFor(this, t)) }
        container.addView(v)
    }
}