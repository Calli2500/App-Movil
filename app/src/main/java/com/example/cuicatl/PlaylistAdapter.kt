package com.example.cuicatl

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView

/**
 * Lista de playlists (una fila con el nombre y la cantidad de canciones).
 * Tocar una fila avisa con [onClick] cuál playlist se eligió.
 * Usa DiffUtil (ListAdapter): al recibir una lista nueva solo se redibuja lo que cambió.
 */
class PlaylistAdapter(
    private val onClick: (Playlist) -> Unit
) : ListAdapter<Playlist, PlaylistAdapter.VH>(Diff) {

    // Las vistas de una fila, guardadas para no buscarlas cada vez
    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvPlaylistItemName)
        val tvCount: TextView = view.findViewById(R.id.tvPlaylistItemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_playlist, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val p = getItem(position)
        // El texto de la cantidad usa plurales ("1 canción" / "2 canciones")
        val n = p.paths.size
        holder.tvName.text = p.name
        holder.tvCount.text =
            holder.itemView.resources.getQuantityString(R.plurals.playlist_songs, n, n)
        holder.itemView.setOnClickListener { onClick(p) }
    }

    // Dos playlists son "la misma" si tienen el mismo id; su contenido cambió si cambia cualquier dato
    private object Diff : DiffUtil.ItemCallback<Playlist>() {
        override fun areItemsTheSame(old: Playlist, new: Playlist) = old.id == new.id
        override fun areContentsTheSame(old: Playlist, new: Playlist) = old == new
    }
}