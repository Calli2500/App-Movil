package com.example.cuicatl

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView

/**
 * Pestaña con una lista de canciones. Solo dibuja: los datos los lee, filtra y ordena MainActivity
 * y llegan por el LibraryViewModel compartido.
 */
class SongListFragment : Fragment(R.layout.fragment_song_list) {

    companion object {
        // Etiqueta que se muestra en las filas (FORMATO_OTRO ya no se usa desde que se quitó la pestaña "Otros")
        const val FORMATO_MP3 = "MP3"
        const val FORMATO_OTRO = "OTRO"
        private const val ARG_FORMATO = "formato"

        // Forma correcta de crear el fragment: manda el formato como argumento
        fun nuevo(formato: String) = SongListFragment().apply {
            arguments = Bundle().apply { putString(ARG_FORMATO, formato) }
        }
    }

    // ViewModel compartido con MainActivity (mismo dueño: la activity)
    private val vm: LibraryViewModel by lazy {
        ViewModelProvider(requireActivity())[LibraryViewModel::class.java]
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // La pantalla que contiene este fragment debe implementar LibraryHost (MainActivity lo hace)
        val formato = requireArguments().getString(ARG_FORMATO) ?: FORMATO_MP3
        val host = requireActivity() as LibraryHost

        val rv = view.findViewById<RecyclerView>(R.id.rvSongs)
        val tvEmpty = view.findViewById<TextView>(R.id.tvEmpty)

        val adapter = SongAdapter(formato, host)
        rv.adapter = adapter
        rv.itemAnimator = null

        // Cada vez que cambia la lista se redibuja, y se elige el mensaje de "vacío" según haya o no búsqueda
        val datos = vm.mp3
        datos.observe(viewLifecycleOwner) { songs ->
            adapter.submitList(songs)
            tvEmpty.isVisible = songs.isEmpty()
            tvEmpty.setText(
                if (vm.consulta.isEmpty()) R.string.lib_sin_archivos else R.string.lib_sin_resultados
            )
        }
    }
}