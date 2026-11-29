package com.example.cuicatl

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView
import com.google.android.material.snackbar.Snackbar
import java.util.Locale
import kotlin.math.abs

/**
 * Pantalla del reproductor: portada, título, controles, barra de progreso y volumen.
 *
 * - NO reproduce nada por sí misma: el audio vive en [MusicService]. Esta pantalla se enlaza al
 *   servicio, le manda órdenes (play, siguiente...) y se redibuja cuando el servicio avisa cambios.
 * - Extras: velocidad de reproducción, bucle A-B, favoritos, editar datos de la canción y
 *   deslizar a la derecha para cerrar.
 */
class PlayerActivity : AppCompatActivity() {

    // ---------- Ayudantes ----------
    private lateinit var gestureDetector: GestureDetector
    private lateinit var optionsHelper: SongOptionsHelper


    // ---------- Vistas ----------
    private lateinit var root: View
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var tvTimeCurrent: TextView
    private lateinit var tvTimeTotal: TextView
    private lateinit var btnPlayPause: ImageView
    private lateinit var btnRepeat: ImageView
    private lateinit var ivAlbumArt: ImageView
    private lateinit var seekBar: SeekBar
    private lateinit var btnSpeed: TextView
    private lateinit var btnLoopA: TextView
    private lateinit var btnLoopB: TextView
    private lateinit var btnClearAB: TextView

    private lateinit var btnPlayerFavorite: ImageView

    // ---------- Estado ----------
    private var musicService: MusicService? = null
    private var serviceBound = false          // true mientras estemos enlazados al servicio
    private var userSeeking = false           // true mientras el dedo arrastra la barra de progreso
    private var hadSong = false               // para cerrar la pantalla si la música se detiene sola
    private var ignoreSwipe = false           // el toque empezó sobre una barra: no es "deslizar para cerrar"
    private var lastCoverPath: String? = null // evita recargar la portada si la canción no cambió
    private val uiHandler = Handler(Looper.getMainLooper())

    /** Velocidades de reproducción disponibles en el selector. */
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

    /** El servicio nos llama a esto cuando algo cambia (canción, play/pausa, bucle...). */
    private val serviceListener: () -> Unit = { actualizarUI() }

    /** Cada 500 ms mueve la barra de progreso y el tiempo actual (salvo si el usuario la arrastra). */
    private val progressRunnable = object : Runnable {
        override fun run() {
            val s = musicService
            if (s != null && s.currentSong != null && !userSeeking) {
                seekBar.max = s.duration
                seekBar.progress = s.position
                tvTimeCurrent.text = formatTime(s.position)
            }
            uiHandler.postDelayed(this, 500)
        }
    }

    /** Conexión con el servicio de música. */
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as MusicService.LocalBinder).getService()
            musicService?.addListener(serviceListener)
            musicService?.refreshMeta() // vuelve a leer título/portada (también en la notificación)
            actualizarUI()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    /** Cambia el corazón (lleno/vacío) y su descripción según si la canción es favorita. */
    private fun actualizarIconoFavorito(esFavorita: Boolean) {
        btnPlayerFavorite.setImageResource(
            if (esFavorita) {
                R.drawable.baseline_favorite_24
            } else {
                R.drawable.baseline_favorite_border_24
            }
        )

        btnPlayerFavorite.contentDescription =
            getString(if (esFavorita) R.string.cd_remove_favorite else R.string.cd_add_favorite)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // El tema (claro/oscuro) se aplica antes de crear la pantalla
        ThemeHelper.aplicar(this)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_player)

        // Deja espacio para las barras del sistema (pantalla de borde a borde)
        root = findViewById(R.id.content_root_player)
        root.applySystemBarInsets()

        // Ayudante del menú de tres puntos; al borrar una canción también se quita de la cola
        optionsHelper = SongOptionsHelper(this) { song -> musicService?.removeSong(song.path) }

        // Se enlazan las vistas del diseño
        tvTitle = findViewById(R.id.tvPlayerSongTitle)
        tvArtist = findViewById(R.id.tvPlayerArtist)
        tvTimeCurrent = findViewById(R.id.tvTimeCurrent)
        tvTimeTotal = findViewById(R.id.tvTimeTotal)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnRepeat = findViewById(R.id.btnRepeat)
        ivAlbumArt = findViewById(R.id.ivAlbumArt)
        seekBar = findViewById(R.id.seekBarSong)
        btnSpeed = findViewById(R.id.btnSpeed)
        btnLoopA = findViewById(R.id.btnLoopA)
        btnLoopB = findViewById(R.id.btnLoopB)
        btnClearAB = findViewById(R.id.btnClearAB)
        btnPlayerFavorite = findViewById(R.id.btnPlayerFavorite)

        // ----- Controles principales: play/pausa, siguiente, anterior, repetir, aleatorio -----
        btnPlayPause.setOnClickListener { musicService?.togglePlayPause() }
        findViewById<ImageView>(R.id.btnNext).setOnClickListener { musicService?.next() }
        findViewById<ImageView>(R.id.btnPrevious).setOnClickListener { musicService?.previous() }
        btnRepeat.setOnClickListener {
            musicService?.let { it.setLoop(!it.loopEnabled) }
        }
        findViewById<ImageView>(R.id.btnShuffle).setOnClickListener {
            musicService?.let { it.setShuffle(!it.shuffleEnabled) }
        }
        // ----- Favoritos: alterna el corazón de la canción actual -----
        btnPlayerFavorite.setOnClickListener {
            val song = musicService?.currentSong

            if (song != null) {
                val ahoraEsFavorita = FavoritesManager.alternarFavorito(
                    this,
                    song
                )

                actualizarIconoFavorito(ahoraEsFavorita)

                val mensaje = getString(
                    if (ahoraEsFavorita) R.string.fav_added else R.string.fav_removed
                )

                Snackbar.make(root, mensaje, Snackbar.LENGTH_SHORT).show()
            }
        }

        // ----- Velocidad, bucle A-B y editar canción -----
        btnSpeed.setOnClickListener { musicService?.let { mostrarVelocidades(it) } }
        btnLoopA.setOnClickListener { marcarA() }
        btnLoopB.setOnClickListener { marcarB() }
        btnClearAB.setOnClickListener { musicService?.clearAB() }
        findViewById<TextView>(R.id.btnEditInfo).setOnClickListener {
            musicService?.currentSong?.let { startActivity(EditSongActivity.intentFor(this, it)) }
        }

        // ----- Tres puntos: nombre, imagen, temporizador, bucle -----
        findViewById<ImageView>(R.id.btnOptions).setOnClickListener { anchor ->
            musicService?.let { service ->
                optionsHelper.showPlayerMenu(anchor, service) {
                    lastCoverPath = null
                    actualizarUI()
                }
            }
        }


        // ----- Barra de progreso: arrastrar para saltar a otro punto de la canción -----
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) tvTimeCurrent.text = formatTime(progress)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                userSeeking = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                userSeeking = false
                musicService?.seekTo(sb?.progress ?: 0)
            }
        })

        // ----- Volumen del sistema (la barra sigue el volumen de música del teléfono) -----
        val audio = getSystemService(AudioManager::class.java)
        val seekVolume = findViewById<SeekBar>(R.id.seekBarVolume)
        seekVolume.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        seekVolume.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        seekVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // ----- Menú lateral (bloqueado: choca con el gesto de deslizar para cerrar) -----
        val drawerLayout = findViewById<DrawerLayout>(R.id.drawerLayoutPlayer)
        val navView = findViewById<NavigationView>(R.id.nav_view_player)
        DrawerHeader.enlazar(drawerLayout, navView)
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)

        // Cada opción lleva a otra pantalla (las que viven en MainActivity
        // se abren con un "extra" que le indica qué mostrar al llegar)
        navView.setNavigationItemSelectedListener { menuItem ->
            when (menuItem.itemId) {
                // Ya estamos en el reproductor: solo se cierra el menú (abajo)
                R.id.nav_reproductor -> Unit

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
                R.id.nav_favoritos -> {
                    startActivity(Intent(this, FavoritesActivity::class.java))
                    finish()
                }
                R.id.nav_descargas -> {
                    startActivity(Intent(this, DownloadActivity::class.java))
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

        // ----- Deslizar a la derecha para cerrar la pantalla -----
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            private val SWIPE_THRESHOLD = 100
            private val SWIPE_VELOCITY_THRESHOLD = 100

            override fun onFling(
                e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float
            ): Boolean {
                if (e1 != null) {
                    val diffX = e2.x - e1.x
                    val diffY = e2.y - e1.y
                    if (abs(diffX) > abs(diffY) && abs(diffX) > SWIPE_THRESHOLD &&
                        abs(velocityX) > SWIPE_VELOCITY_THRESHOLD && diffX > 0
                    ) {
                        finish()
                        return true
                    }
                }
                return false
            }
        })
    }

    // ---------- Ciclo de vida ----------
    // El estado vive en el servicio: al volver a la pantalla se vuelve a enlazar y se redibuja todo.
    override fun onStart() {
        super.onStart()
        lastCoverPath = null
        serviceBound = bindService(
            Intent(this, MusicService::class.java), connection, BIND_AUTO_CREATE
        )
        uiHandler.post(progressRunnable)
    }

    /** Al salir de la pantalla se deja de actualizar la barra y se suelta el servicio. */
    override fun onStop() {
        super.onStop()
        uiHandler.removeCallbacks(progressRunnable)
        musicService?.removeListener(serviceListener)
        if (serviceBound) {
            unbindService(connection)
            serviceBound = false
        }
        musicService = null
    }

    // ---------- Velocidad ----------
    /** Diálogo con las velocidades; la actual aparece marcada. */
    private fun mostrarVelocidades(service: MusicService) {
        val labels = speeds.map { formatSpeed(it) }.toTypedArray()
        val actual = speeds.indexOfFirst { it == service.speed }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.speed_title)
            .setSingleChoiceItems(labels, actual) { dialog, which ->
                service.setSpeed(speeds[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    // ---------- Bucle A-B ----------
    /** Marca el inicio (A) del bucle en la posición actual. */
    private fun marcarA() {
        val s = musicService ?: return
        if (s.currentSong == null) return
        s.setLoopA()
        Snackbar.make(root, getString(R.string.loop_a_marked, formatTime(s.loopA)), Snackbar.LENGTH_SHORT).show()
    }

    /** Marca el final (B) del bucle; exige que A exista y que B vaya después. */
    private fun marcarB() {
        val s = musicService ?: return
        if (s.currentSong == null) return
        when {
            s.loopA < 0 ->
                Snackbar.make(root, getString(R.string.loop_need_a), Snackbar.LENGTH_SHORT).show()
            !s.setLoopB() ->
                Snackbar.make(root, getString(R.string.loop_b_invalid), Snackbar.LENGTH_SHORT).show()
            else ->
                Snackbar.make(
                    root,
                    getString(R.string.loop_repeating, formatTime(s.loopA), formatTime(s.loopB)),
                    Snackbar.LENGTH_LONG
                )
                    .setAction(R.string.loop_remove) { s.clearAB() }
                    .setActionTextColor(ContextCompat.getColor(this, R.color.snack_action))
                    .show()
        }
    }

    /** Resalta el botón (velocidad, A o B) cuando está activo y lo deja neutro si no. */
    private fun estilo(tv: TextView, activo: Boolean) {
        if (activo) {
            tv.setBackgroundColor(ContextCompat.getColor(this, R.color.accent))
            tv.setTextColor(ContextCompat.getColor(this, R.color.on_accent))
        } else {
            tv.setBackgroundColor(ContextCompat.getColor(this, R.color.chip_bg))
            tv.setTextColor(ContextCompat.getColor(this, R.color.text_dark))
        }
    }

    // ---------- Pantalla ----------
    /** Redibuja toda la pantalla con el estado actual del servicio. */
    private fun actualizarUI() {
        val service = musicService ?: return
        val song = service.currentSong

        if (song == null) {
            // Si ya había música y se detuvo (temporizador), cerramos la pantalla
            if (hadSong) {
                finish()
            } else {
                tvTitle.text = getString(R.string.player_idle)
                tvArtist.text = ""
            }
            return
        }
        hadSong = true

        tvTitle.text = SongStore.displayTitle(this, song)
        tvArtist.text = SongStore.displayArtist(this, song)
        // Actualizar estado del corazón
        val esFavorita = FavoritesManager.esFavorita(this, song)
        actualizarIconoFavorito(esFavorita)
        btnPlayPause.setImageResource(
            if (service.isPlaying) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        )
        btnRepeat.alpha = if (service.loopEnabled) 1f else 0.4f
        findViewById<ImageView>(R.id.btnShuffle).alpha = if (service.shuffleEnabled) 1f else 0.4f
        seekBar.max = service.duration
        tvTimeTotal.text = formatTime(service.duration)

        // Velocidad y bucle A-B
        btnSpeed.text = formatSpeed(service.speed)
        estilo(btnSpeed, service.speed != 1f)
        btnLoopA.text = if (service.loopA >= 0) getString(R.string.loop_a_time, formatTime(service.loopA)) else getString(R.string.loop_a)
        btnLoopB.text = if (service.loopB >= 0) getString(R.string.loop_b_time, formatTime(service.loopB)) else getString(R.string.loop_b)
        estilo(btnLoopA, service.loopA >= 0)
        estilo(btnLoopB, service.loopB >= 0)
        btnClearAB.visibility =
            if (service.loopA >= 0 || service.loopB >= 0) View.VISIBLE else View.GONE

        if (song.path != lastCoverPath) {
            lastCoverPath = song.path
            val bmp = SongStore.loadCover(this, song)
            if (bmp != null) {
                ivAlbumArt.imageTintList = null
                ivAlbumArt.scaleType = ImageView.ScaleType.CENTER_CROP
                ivAlbumArt.setImageBitmap(bmp)
            } else {
                ivAlbumArt.scaleType = ImageView.ScaleType.CENTER_INSIDE
                ivAlbumArt.setImageResource(android.R.drawable.ic_menu_gallery)
                ivAlbumArt.imageTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_dark))
            }
        }
    }

    /** Milisegundos → "m:ss". */
    private fun formatTime(ms: Int): String =
        String.format(Locale.US, "%d:%02d", ms / 60000, (ms / 1000) % 60)

    /** 1f → "1x", 1.5f → "1.5x". */
    private fun formatSpeed(s: Float): String =
        (if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString()) + "x"

    // ---------- Gestos ----------
    /** Pasa cada toque al detector de gestos, salvo si empezó sobre una barra. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            // Si el toque empieza sobre una barra, no se interpreta como "deslizar para cerrar"
            ignoreSwipe = touchesView(seekBar, ev) ||
                    touchesView(findViewById(R.id.seekBarVolume), ev)
        }
        if (!ignoreSwipe) gestureDetector.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    /** ¿El toque cae sobre la vista (con 16 dp de margen extra)? */
    private fun touchesView(v: View, ev: MotionEvent): Boolean {
        val r = Rect()
        if (!v.getGlobalVisibleRect(r)) return false
        val pad = (16 * resources.displayMetrics.density).toInt()
        r.inset(-pad, -pad)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }
}