package com.example.cuicatl

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Formulario para editar una canción: título, artista y portada (todo se guarda solo dentro de la app,
 * el archivo de audio no se modifica).
 *
 * Flujo: aquí se escribe -> CONTINUAR abre ConfirmSongActivity -> si ahí se acepta, esta pantalla se cierra;
 * si ahí se pulsa EDITAR, se regresa aquí con lo escrito intacto.
 */
class EditSongActivity : AppCompatActivity() {

    companion object {
        // Claves de los datos que se mandan a esta pantalla (y STATE_IMAGE para recordar la imagen al girar)
        private const val EXTRA_PATH = "path"
        private const val EXTRA_ORIGINAL = "original"
        private const val EXTRA_ARTIST = "artist"
        private const val STATE_IMAGE = "image"

        /**
         * Forma correcta de abrir esta pantalla: manda la ruta, el título original y el artista de la canción.
         */
        fun intentFor(context: Context, song: Song): Intent =
            Intent(context, EditSongActivity::class.java)
                .putExtra(EXTRA_PATH, song.path)
                .putExtra(EXTRA_ORIGINAL, song.originalTitle)
                .putExtra(EXTRA_ARTIST, song.artist)
    }

    // Canción que se está editando y vistas del formulario
    private lateinit var song: Song
    private lateinit var etTitle: EditText
    private lateinit var etArtist: EditText
    private lateinit var ivCover: ImageView
    // Imagen nueva elegida por el usuario (null = se conserva la actual)
    private var pickedImage: Uri? = null

    // Selector de imágenes del sistema (no pide permisos): al elegir una, se muestra como portada.
    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                pickedImage = uri
                mostrarPortada()
            }
        }

    // Si la pantalla de confirmación dice "Aceptar" (RESULT_OK), este formulario ya cumplió y se cierra.
    // Si dice "Editar" (RESULT_CANCELED), el formulario sigue aquí con todo lo que escribiste.
    private val confirmar =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_edit_song)
        findViewById<android.view.View>(R.id.content_root_edit).applySystemBarInsets()

        // getExtra: recibimos la canción que viene del reproductor o de la lista
        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) {
            finish()
            return
        }
        song = Song(
            path,
            intent.getStringExtra(EXTRA_ORIGINAL) ?: "",
            intent.getStringExtra(EXTRA_ARTIST) ?: ""
        )

        // Se enlazan las vistas y se muestran los datos originales de la canción
        etTitle = findViewById(R.id.etTitle)
        etArtist = findViewById(R.id.etArtist)
        ivCover = findViewById(R.id.ivEditCover)
        findViewById<TextView>(R.id.tvOriginalTitle).text =
            "Título original: ${song.originalTitle}\nArtista original: ${song.artist}"

        // Solo la primera vez se rellenan los campos; al girar la pantalla se conserva lo que el usuario ya escribió
        if (savedInstanceState == null) {
            etTitle.setText(SongStore.displayTitle(this, song))
            etArtist.setText(SongStore.displayArtist(this, song))
        }
        // Si se giró la pantalla, se recupera la imagen que se había elegido
        pickedImage = savedInstanceState?.getString(STATE_IMAGE)?.let { Uri.parse(it) }
        mostrarPortada()

        // Botones del formulario
        findViewById<Button>(R.id.btnPickImage).setOnClickListener { pickImage.launch("image/*") }
        findViewById<Button>(R.id.btnContinue).setOnClickListener { continuar() }
        findViewById<Button>(R.id.btnCancelEdit).setOnClickListener { salir() }

        // Reemplazo moderno de onBackPressed()
        onBackPressedDispatcher.addCallback(this) { salir() }
    }

    // Guarda la imagen elegida para no perderla al girar la pantalla
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pickedImage?.let { outState.putString(STATE_IMAGE, it.toString()) }
    }

    // ¿El usuario cambió algo respecto a lo guardado? (título, artista o imagen)
    private fun hayCambios(): Boolean =
        etTitle.text.toString().trim() != SongStore.displayTitle(this, song) ||
                etArtist.text.toString().trim() != SongStore.displayArtist(this, song) ||
                pickedImage != null

    // Botón CANCELAR y botón atrás: misma lógica
    private fun salir() {
        if (hayCambios()) confirmarSalida() else finish()
    }

    // Pregunta si de verdad se quiere descartar lo escrito
    private fun confirmarSalida() {
        AlertDialog.Builder(this)
            .setTitle("¿Descartar cambios?")
            .setMessage("Si sales ahora, se perderá lo que escribiste.")
            .setPositiveButton("Descartar") { _, _ -> finish() }
            .setNegativeButton("Seguir editando", null)
            .show()
    }

    // Valida que haya título y manda los datos a la pantalla de confirmación
    private fun continuar() {
        val title = etTitle.text.toString().trim()
        if (title.isEmpty()) {
            etTitle.error = "Escribe un título"
            return
        }
        val artist = etArtist.text.toString().trim()
        // putExtra: mandamos lo capturado a la pantalla de confirmación
        confirmar.launch(ConfirmSongActivity.intentFor(this, song, title, artist, pickedImage))
    }

    // Muestra la imagen elegida, o la portada guardada; si no hay ninguna, un icono genérico con el color del tema
    private fun mostrarPortada() {
        val bmp = pickedImage?.let { decodeScaled(it) } ?: SongStore.loadCover(this, song)
        if (bmp != null) {
            ivCover.imageTintList = null
            ivCover.scaleType = ImageView.ScaleType.CENTER_CROP
            ivCover.setImageBitmap(bmp)
        } else {
            ivCover.scaleType = ImageView.ScaleType.CENTER_INSIDE
            ivCover.setImageResource(android.R.drawable.ic_menu_gallery)
            ivCover.imageTintList =
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_dark))
        }
    }
}