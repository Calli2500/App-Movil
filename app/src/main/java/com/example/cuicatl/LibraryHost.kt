package com.example.cuicatl

import android.view.View

// Contratos entre las pestañas (fragments) y la pantalla principal (MainActivity).
// Los fragments no saben nada de reproducción ni de permisos: solo piden cosas por estas interfaces.
// (Antes VideoHost estaba dentro de Video.kt.)

/** Lo que los fragments de la biblioteca le piden a la activity que los contiene (pestaña MP3). */
interface LibraryHost {
    fun onSongClick(songs: List<Song>, index: Int)
    fun onSongOptions(anchor: View, song: Song)

    /** Alterna el favorito y devuelve el estado nuevo (true = quedó como favorita). */
    fun onFavoriteClick(song: Song): Boolean
}

/** Lo que el fragment de videos le pide a la activity (pestaña Videos). */
interface VideoHost {
    /** Toque corto: reproducir el video. */
    fun onVideoClick(video: VideoItem)

    /** Toque largo: menú para renombrar, restaurar el nombre u ocultar. */
    fun onVideoLongClick(video: VideoItem)
}