package com.example.cuicatl

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.provider.MediaStore
import android.view.View
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar

/**
 * Detalle de una playlist: lista sus canciones y permite reproducir, mezclar (aleatorio),
 * agregar o quitar canciones, renombrar y eliminar la playlist.
 *
 * Implementa [LibraryHost] para reutilizar [SongAdapter] (las mismas filas de la biblioteca):
 * el adaptador avisa aquí cuando se toca una canción, sus tres puntos o su corazón.
 */
class PlaylistDetailActivity : AppCompatActivity(), LibraryHost {

    companion object {
        /** Clave del extra con el id de la playlist a mostrar. */
        private const val EXTRA_ID = "playlist_id"

        /** Forma correcta de abrir esta pantalla: siempre hay que indicar qué playlist. */
        fun intentFor(context: Context, id: String): Intent =
            Intent(context, PlaylistDetailActivity::class.java).putExtra(EXTRA_ID, id)
    }

    // ---------- Datos y vistas ----------
    private lateinit var playlistId: String
    private lateinit var optionsHelper: SongOptionsHelper
    private lateinit var adapter: SongAdapter
    private lateinit var tvName: TextView
    private lateinit var tvCount: TextView
    private lateinit var tvEmpty: TextView

    /** Canciones de la playlist que existen actualmente en el teléfono. */
    private var songs: List<Song> = emptyList()
    private var musicService: MusicService? = null
    private var serviceBound = false

    /** Si se pide reproducir antes de que el servicio conecte, se guarda aquí y se ejecuta al conectar. */
    private var pendingPlay: Triple<List<Song>, Int, Boolean?>? = null

    /** Conexión con el servicio de música. */
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as MusicService.LocalBinder).getService()
            // Si había una reproducción pendiente, se ejecuta ahora
            pendingPlay?.let { (lista, index, aleatorio) ->
                pendingPlay = null
                reproducir(lista, index, aleatorio)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_playlist_detail)
        findViewById<View>(R.id.playlistRoot).applySystemBarInsets()

        // Sin id no hay playlist que mostrar: se cierra la pantalla
        val id = intent.getStringExtra(EXTRA_ID)
        if (id == null) {
            finish()
            return
        }
        playlistId = id

        optionsHelper = SongOptionsHelper(this)
        tvName = findViewById(R.id.tvPlaylistName)
        tvCount = findViewById(R.id.tvPlaylistCount)
        tvEmpty = findViewById(R.id.tvPlaylistEmpty)

        // Lista de canciones (el adaptador es el mismo de la biblioteca)
        adapter = SongAdapter(null, this)
        val rv = findViewById<RecyclerView>(R.id.rvPlaylistSongs)
        rv.adapter = adapter
        rv.itemAnimator = null

        // ----- Botones: volver, menú, reproducir, agregar y aleatorio -----
        findViewById<View>(R.id.btnPlaylistBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnPlaylistMenu).setOnClickListener { mostrarMenuPlaylist(it) }
        findViewById<View>(R.id.btnPlaylistPlay).setOnClickListener {
            if (songs.isNotEmpty()) reproducir(songs, 0, false)
        }
        findViewById<View>(R.id.btnPlaylistAdd).setOnClickListener { elegirCanciones() }
        findViewById<View>(R.id.btnPlaylistShuffle).setOnClickListener {
            if (songs.isNotEmpty()) reproducir(songs, songs.indices.random(), true)
        }
    }

    // ---------- Ciclo de vida ----------
    override fun onStart() {
        super.onStart()
        serviceBound = bindService(
            Intent(this, MusicService::class.java), connection, BIND_AUTO_CREATE
        )
    }

    /** Al volver a la pantalla se vuelve a leer la playlist (pudo cambiar en otra parte). */
    override fun onResume() {
        super.onResume()
        refrescar()
    }

    override fun onStop() {
        super.onStop()
        if (serviceBound) {
            unbindService(connection)
            serviceBound = false
        }
        musicService = null
    }

    // ---------- Pantalla ----------
    /** Relee la playlist y redibuja nombre, contador, lista y mensaje de "vacía". */
    private fun refrescar() {
        val p = PlaylistStore.get(this, playlistId)
        if (p == null) {
            finish() // la playlist ya no existe
            return
        }
        tvName.text = p.name
        songs = cargarCanciones(p.paths)
        adapter.submitList(songs)
        tvCount.text = resources.getQuantityString(R.plurals.playlist_songs, songs.size, songs.size)
        tvEmpty.isVisible = songs.isEmpty()
    }

    /**
     * Busca en MediaStore las canciones de la playlist. Las que ya no existen en el teléfono se omiten,
     * y se conserva el orden en que están guardadas en la playlist.
     */
    private fun cargarCanciones(paths: List<String>): List<Song> {
        if (paths.isEmpty()) return emptyList()
        val pedidas = paths.toSet()
        val porRuta = mutableMapOf<String, Song>()
        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DATA
            ),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            null
        )?.use {
            val titulo = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artista = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val ruta = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (it.moveToNext()) {
                val path = it.getString(ruta) ?: continue
                if (path in pedidas) {
                    porRuta[path] = Song(
                        path,
                        it.getString(titulo) ?: getString(R.string.unknown_title),
                        it.getString(artista) ?: getString(R.string.unknown_title)
                    )
                }
            }
        }
        return paths.mapNotNull { porRuta[it] }
    }

    // ---------- Agregar canciones desde la propia playlist ----------
    /** Diálogo con casillas para elegir canciones que todavía no están en la playlist. */
    private fun elegirCanciones() {
        val enPlaylist = songs.map { it.path }.toSet()
        val disponibles = cargarTodas().filter { it.path !in enPlaylist }
        if (disponibles.isEmpty()) {
            mensaje(getString(R.string.pl_none_to_add))
            return
        }
        val marcadas = BooleanArray(disponibles.size)
        AlertDialog.Builder(this)
            .setTitle(R.string.pl_add_title)
            .setMultiChoiceItems(
                disponibles.map { SongStore.displayTitle(this, it) }.toTypedArray(), marcadas
            ) { _, i, checked -> marcadas[i] = checked }
            .setPositiveButton(R.string.btn_add) { _, _ ->
                var n = 0
                disponibles.forEachIndexed { i, s ->
                    if (marcadas[i] && PlaylistStore.addSong(this, playlistId, s.path)) n++
                }
                refrescar()
                if (n > 0) mensaje(getString(R.string.pl_added, n))
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    /** Lee todas las canciones de música del teléfono, ordenadas por título. */
    private fun cargarTodas(): List<Song> {
        val lista = mutableListOf<Song>()
        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DATA
            ),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        )?.use {
            val titulo = it.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artista = it.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val ruta = it.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (it.moveToNext()) {
                val path = it.getString(ruta) ?: continue
                lista += Song(
                    path,
                    it.getString(titulo) ?: getString(R.string.unknown_title),
                    it.getString(artista) ?: getString(R.string.unknown_title)
                )
            }
        }
        return lista
    }

    /** Muestra un mensaje corto abajo en la pantalla. */
    private fun mensaje(texto: String) {
        Snackbar.make(findViewById(android.R.id.content), texto, Snackbar.LENGTH_SHORT).show()
    }

    // ---------- Reproducción ----------
    /** aleatorio: true/false fija el modo; null lo deja como esté. */
    private fun reproducir(lista: List<Song>, index: Int, aleatorio: Boolean?) {
        val service = musicService
        if (service == null) {
            pendingPlay = Triple(lista, index, aleatorio)
            mensaje(getString(R.string.pl_connecting))
            return
        }
        if (aleatorio != null) service.setShuffle(aleatorio)
        service.playQueue(lista, index)
        startActivity(Intent(this, PlayerActivity::class.java))
    }

    // ---------- Menú de la playlist ----------
    /** Menú de tres puntos de la playlist: cambiar nombre o eliminarla. */
    private fun mostrarMenuPlaylist(anchor: View) {
        val p = PlaylistStore.get(this, playlistId) ?: return
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.pl_rename)
            menu.add(0, 2, 1, R.string.pl_delete)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> PlaylistDialogs.pedirNombre(
                        this@PlaylistDetailActivity, getString(R.string.pl_rename), p.name
                    ) { nombre ->
                        PlaylistStore.rename(this@PlaylistDetailActivity, playlistId, nombre)
                        refrescar()
                    }
                    2 -> confirmarEliminar(p)
                }
                true
            }
            show()
        }
    }

    /** Pide confirmación antes de borrar la playlist (las canciones NO se borran del teléfono). */
    private fun confirmarEliminar(p: Playlist) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pl_delete_title)
            .setMessage(getString(R.string.pl_delete_msg, p.name))
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                PlaylistStore.delete(this, p.id)
                finish()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    // ---------- LibraryHost: lo que piden las filas de canciones ----------
    /** Tocar una canción: reproducir la lista desde esa posición. */
    override fun onSongClick(songs: List<Song>, index: Int) = reproducir(songs, index, null)

    /** Tres puntos de una canción: quitarla de la playlist, agregarla a otra o compartirla. */
    override fun onSongOptions(anchor: View, song: Song) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, R.string.pl_song_remove)
            menu.add(0, 2, 1, R.string.pl_song_add_other)
            menu.add(0, 3, 2, R.string.pl_song_share)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> {
                        PlaylistStore.removeSong(this@PlaylistDetailActivity, playlistId, song.path)
                        refrescar()
                        mensaje(getString(R.string.pl_song_removed))
                    }
                    2 -> optionsHelper.agregarAPlaylist(song)
                    3 -> optionsHelper.compartir(song)
                }
                true
            }
            show()
        }
    }

    /** Corazón de una canción: alterna favorito y devuelve el nuevo estado para que la fila se actualice. */
    override fun onFavoriteClick(song: Song): Boolean {
        val esFavorita = FavoritesManager.alternarFavorito(this, song)
        mensaje(getString(if (esFavorita) R.string.fav_added else R.string.fav_removed))
        return esFavorita
    }
}