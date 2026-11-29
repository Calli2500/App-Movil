package com.example.cuicatl

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.provider.MediaStore
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView

/**
 * Pantalla "Favoritos": muestra solo las canciones marcadas con el corazón.
 *
 * - Lee de [FavoritesManager] las rutas favoritas y las busca en MediaStore.
 * - Al tocar una canción, la reproduce (con toda la lista de favoritos como cola) y abre el reproductor.
 * - Tocar el corazón la quita de favoritos y la lista se redibuja.
 * - Tiene el mismo menú lateral que las demás pantallas.
 */
class FavoritesActivity : AppCompatActivity() {

    // ---------- Vistas ----------
    private lateinit var layoutFavoritesList: LinearLayout   // contenedor donde se agregan las filas
    private lateinit var tvEmptyFavorites: TextView          // mensaje "no tienes favoritos"
    private lateinit var drawerLayout: DrawerLayout          // menú lateral
    private lateinit var btnMenu: ImageView                  // botón que abre el menú
    private lateinit var navigationView: NavigationView      // contenido del menú

    // ---------- Datos ----------
    /** Canciones favoritas que se están mostrando ahora. */
    private val favoriteSongs = mutableListOf<Song>()

    // ---------- Conexión con el servicio de música ----------
    private var musicService: MusicService? = null
    private var isBound = false

    /** Se llama cuando el servicio de música se conecta o se desconecta. */
    private val serviceConnection = object : ServiceConnection {

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            // Guardamos el servicio para poder reproducir al tocar una canción
            musicService = (service as MusicService.LocalBinder).getService()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    /** Se conecta al servicio de música (lo crea si todavía no existe). */
    private fun conectarServicio() {
        isBound = bindService(
            Intent(this, MusicService::class.java),
            serviceConnection,
            BIND_AUTO_CREATE
        )
    }

    // =====================================================================
    //  CICLO DE VIDA
    // =====================================================================

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_favorites)

        // ----- Menú lateral -----
        drawerLayout = findViewById(R.id.drawerLayoutFavorites)
        navigationView = findViewById(R.id.nav_view_favorites)
        btnMenu = findViewById(R.id.btnMenu)

        // El botón de las tres rayas abre el menú
        btnMenu.setOnClickListener { drawerLayout.openDrawer(GravityCompat.START) }

        // Cada opción del menú lleva a otra pantalla (las que viven en MainActivity
        // se abren con un "extra" que le indica qué mostrar al llegar)
        navigationView.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                // Ya estamos en Favoritos: solo se cierra el menú (abajo)
                R.id.nav_favoritos -> Unit

                R.id.nav_inicio -> {
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                }
                // Playlists es la pestaña 2 de la biblioteca
                R.id.nav_playlists -> {
                    startActivity(
                        Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, 2)
                    )
                    finish()
                }
                // Videos ocultos: pestaña 1 y se pide abrir el diálogo al terminar de cargar
                R.id.nav_videos_ocultos -> {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .putExtra(MainActivity.EXTRA_TAB, 1)
                            .putExtra(MainActivity.EXTRA_VIDEOS_OCULTOS, true)
                    )
                    finish()
                }
                R.id.nav_descargas -> {
                    startActivity(Intent(this, DownloadActivity::class.java))
                    finish()
                }
                R.id.nav_reproductor -> {
                    startActivity(Intent(this, PlayerActivity::class.java))
                    finish()
                }
                // Cuenta, tema y acerca de se abren encima sin cerrar esta pantalla
                R.id.nav_cuenta -> startActivity(Intent(this, AccountActivity::class.java))
                R.id.nav_tema -> ThemeHelper.mostrarDialogo(this)
                R.id.nav_acerca -> startActivity(Intent(this, AboutActivity::class.java))
            }
            drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        // ----- Pantalla de borde a borde -----
        // Deja espacio para la barra de estado y la de navegación del sistema
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.favoritesRoot)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        layoutFavoritesList = findViewById(R.id.layoutFavoritesList)
        tvEmptyFavorites = findViewById(R.id.tvEmptyFavorites)

        conectarServicio()
        cargarFavoritos()
    }

    /** Al volver a esta pantalla se recarga la lista (por si se cambió algún favorito). */
    override fun onResume() {
        super.onResume()
        if (::layoutFavoritesList.isInitialized) {
            cargarFavoritos()
        }
    }

    /** Se suelta el servicio de música al destruir la pantalla. */
    override fun onDestroy() {
        if (isBound) {
            unbindService(serviceConnection)
            isBound = false
        }
        super.onDestroy()
    }

    // =====================================================================
    //  DATOS: leer los favoritos desde MediaStore
    // =====================================================================

    /** Busca en MediaStore las canciones cuya ruta está guardada como favorita. */
    private fun cargarFavoritos() {
        favoriteSongs.clear()

        // Rutas que el usuario marcó con el corazón
        val rutasFavoritas = FavoritesManager.obtenerFavoritos(this)

        val projection = arrayOf(
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DATA
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"

        contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { cursor ->
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val pathColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)

            while (cursor.moveToNext()) {
                val title = cursor.getString(titleColumn) ?: getString(R.string.unknown_title)
                val artist = cursor.getString(artistColumn) ?: getString(R.string.unknown_artist)
                val path = cursor.getString(pathColumn) ?: continue

                // Solo nos quedamos con las que están en favoritos
                if (rutasFavoritas.contains(path)) {
                    favoriteSongs.add(Song(path = path, originalTitle = title, artist = artist))
                }
            }
        }

        mostrarFavoritos()
    }

    // =====================================================================
    //  INTERFAZ: dibujar la lista
    // =====================================================================

    /** Dibuja una fila por cada favorita, o el mensaje de "vacío" si no hay ninguna. */
    private fun mostrarFavoritos() {
        layoutFavoritesList.removeAllViews()

        if (favoriteSongs.isEmpty()) {
            tvEmptyFavorites.visibility = View.VISIBLE
            return
        }
        tvEmptyFavorites.visibility = View.GONE

        favoriteSongs.forEachIndexed { index, song ->
            // Se reutiliza el mismo diseño de fila que la biblioteca
            val itemView = layoutInflater.inflate(R.layout.item_song, layoutFavoritesList, false)

            val tvTitle = itemView.findViewById<TextView>(R.id.tvSongTitle)
            val tvArtist = itemView.findViewById<TextView>(R.id.tvSongArtist)
            val btnFavorite = itemView.findViewById<ImageButton>(R.id.btnFavorite)
            val btnOptions = itemView.findViewById<ImageView>(R.id.btnSongOptions)

            // Título y artista (respetan los nombres que el usuario haya editado)
            tvTitle.text = SongStore.displayTitle(this, song)
            tvArtist.text = SongStore.displayArtist(this, song)
            itemView.findViewById<TextView>(R.id.tvSongFormat).text = getString(R.string.format_mp3)

            // Aquí todas son favoritas: corazón lleno
            btnFavorite.setImageResource(R.drawable.baseline_favorite_24)
            btnFavorite.contentDescription = getString(R.string.cd_remove_favorite)

            // Los tres puntos no se usan en esta pantalla
            btnOptions.visibility = View.GONE

            // Tocar la fila: reproducir desde esta canción y abrir el reproductor
            itemView.setOnClickListener {
                val service = musicService
                if (service != null) {
                    service.playQueue(favoriteSongs.toList(), index)
                    startActivity(Intent(this, PlayerActivity::class.java))
                } else {
                    // El servicio aún no terminó de conectarse
                    Toast.makeText(this, R.string.player_not_ready, Toast.LENGTH_SHORT).show()
                }
            }

            // Tocar el corazón: quitar de favoritos y redibujar la lista
            btnFavorite.setOnClickListener {
                FavoritesManager.alternarFavorito(this, song)
                favoriteSongs.remove(song)
                mostrarFavoritos()
            }

            layoutFavoritesList.addView(itemView)
        }
    }
}