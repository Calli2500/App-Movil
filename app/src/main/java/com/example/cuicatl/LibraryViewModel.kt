package com.example.cuicatl

import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel

/**
 * Datos compartidos entre MainActivity y los fragments de las pestañas.
 * MainActivity lee el teléfono, filtra y ordena; cada fragment solo dibuja su lista.
 */
class LibraryViewModel : ViewModel() {
    // Lista de canciones que se muestra (ya filtrada y ordenada).
    // Es un LiveData: cuando MainActivity cambia el valor, el fragment se entera y redibuja solo.
    val mp3 = MutableLiveData<List<Song>>(emptyList())
    // Lo mismo, para los videos MP4
    val videos = MutableLiveData<List<VideoItem>>(emptyList())

    /** Texto de búsqueda actual (sirve para decir "Sin resultados" o "Sin archivos"). */
    var consulta: String = ""
}