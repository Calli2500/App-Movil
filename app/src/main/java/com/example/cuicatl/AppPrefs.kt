package com.example.cuicatl

/**
 * Lista central de los archivos de preferencias (SharedPreferences) de la app.
 *
 * Antes cada clase escribía el nombre de su archivo a mano y era fácil repetir uno por error.
 * Ahora todos están aquí, con una nota de quién los usa y qué guardan.
 *
 * ¡IMPORTANTE! No cambies estos textos: los datos del usuario (favoritos, playlists, nombres
 * editados...) ya están guardados bajo estos nombres y se perderían.
 *
 * Dentro de cada archivo, las claves se definen en la clase que lo usa.
 */
object AppPrefs {

    /** [SongStore]: nombre, artista e imagen personalizados de cada canción (clave = ruta). */
    const val SONGS = "song_store"

    /** [FavoritesManager] (favoritos) y MainActivity (orden elegido en la lista). */
    const val LIBRARY = "library_prefs"

    /** MusicService: velocidad de reproducción y última cola, canción y posición. */
    const val PLAYER = "player_prefs"

    /** [PlaylistStore]: todas las playlists, guardadas como JSON. */
    const val PLAYLISTS = "playlists"

    /** [ThemeHelper]: tema elegido (sistema, claro u oscuro). */
    const val SETTINGS = "settings_prefs"

    /** [VideoPrefs]: nombres personalizados y videos ocultos. */
    const val VIDEOS = "video_prefs"
}