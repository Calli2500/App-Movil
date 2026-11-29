package com.example.cuicatl

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView

/** Pestaña de videos MP4. Reutiliza fragment_song_list (lista + texto de "vacío"). */
class VideoListFragment : Fragment(R.layout.fragment_song_list) {

    // ViewModel compartido con MainActivity: de ahí llega la lista de videos ya filtrada y ordenada
    private val vm: LibraryViewModel by lazy {
        ViewModelProvider(requireActivity())[LibraryViewModel::class.java]
    }
    // Se guarda para poder liberarlo en onDestroyView
    private var adapter: VideoAdapter? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val rv = view.findViewById<RecyclerView>(R.id.rvSongs)
        val tvEmpty = view.findViewById<TextView>(R.id.tvEmpty)

        // La pantalla que contiene este fragment debe implementar VideoHost (MainActivity lo hace)
        val videoAdapter = VideoAdapter(requireActivity() as VideoHost)
        adapter = videoAdapter
        rv.adapter = videoAdapter
        rv.itemAnimator = null

        // Cada vez que cambia la lista se redibuja, y se elige el mensaje de "vacío" según haya o no búsqueda
        vm.videos.observe(viewLifecycleOwner) { videos ->
            videoAdapter.submitList(videos)
            tvEmpty.isVisible = videos.isEmpty()
            tvEmpty.setText(
                if (vm.consulta.isEmpty()) R.string.lib_sin_videos else R.string.lib_sin_resultados
            )
        }
    }

    // Se detienen los hilos de las miniaturas al destruir la vista
    override fun onDestroyView() {
        adapter?.cerrar()
        adapter = null
        super.onDestroyView()
    }
}