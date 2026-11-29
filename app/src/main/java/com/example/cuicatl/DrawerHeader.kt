package com.example.cuicatl

import android.view.View
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.navigation.NavigationView
import com.google.firebase.auth.FirebaseAuth

/**
 * Cabecera del menú lateral (nav_header.xml): separa el logo de la barra de estado y muestra
 * el nombre del usuario cuando hay una sesión iniciada. Se reutiliza en todas las pantallas con menú.
 */
object DrawerHeader {

    /**
     * Se llama una vez desde cada pantalla con menú.
     * Además de preparar la cabecera, la vuelve a actualizar cada vez que se abre o se mueve el menú,
     * por si el usuario inició o cerró sesión en otra pantalla.
     */
    fun enlazar(drawer: DrawerLayout, nav: NavigationView) {
        actualizar(nav)
        separarDeBarraDeEstado(nav)
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerStateChanged(newState: Int) {
                // Mientras el menú se está abriendo o cerrando, se refresca el usuario
                if (newState != DrawerLayout.STATE_IDLE) actualizar(nav)
            }
        })
    }

    /** Agrega a la cabecera un relleno superior igual al alto de la barra de estado. */
    private fun separarDeBarraDeEstado(nav: NavigationView) {
        val header = nav.getHeaderView(0) ?: return
        nav.post {
            // Se espera a que la vista esté dibujada (post) para poder leer el alto real de la barra de estado.
            // Si no se puede leer, no se agrega relleno.
            val top = ViewCompat.getRootWindowInsets(nav)
                ?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
            header.setPadding(header.paddingLeft, top, header.paddingRight, header.paddingBottom)
        }
    }

    /**
     * Muestra el nombre (o el correo) del usuario con sesión; si no hay sesión, oculta esa línea.
     */
    fun actualizar(nav: NavigationView) {
        val tv = nav.getHeaderView(0)?.findViewById<TextView>(R.id.tvNavUsuario) ?: return
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            tv.visibility = View.GONE
            return
        }
        tv.text = user.displayName?.takeIf { it.isNotBlank() } ?: user.email.orEmpty()
        tv.visibility = View.VISIBLE
    }
}