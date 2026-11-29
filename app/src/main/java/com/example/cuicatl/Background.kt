package com.example.cuicatl

import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Único lugar donde la app pasa trabajo pesado a segundo plano.
 *
 * Antes cada pantalla creaba su propio `Thread` y su propio `Handler`. Ahora:
 *  - [run] ejecuta algo fuera del hilo principal (red, disco, MediaStore, conversión de audio).
 *  - [ui] devuelve un resultado al hilo principal para tocar las vistas.
 *  - [enSegundoPlano] une las dos y además descarta el resultado si la pantalla ya se cerró.
 */
object Background {

    // Reutiliza hilos: se crea uno por tarea si hace falta (varias descargas a la vez) y se liberan solos
    private val pool: ExecutorService = Executors.newCachedThreadPool()
    // Manejador del hilo principal: por aquí se regresan los resultados para tocar las vistas
    private val main = Handler(Looper.getMainLooper())

    /** Ejecuta [trabajo] fuera del hilo principal. */
    fun run(trabajo: () -> Unit) {
        pool.execute(trabajo)
    }

    /** Ejecuta [bloque] en el hilo principal (el único que puede modificar vistas). */
    fun ui(bloque: () -> Unit) {
        main.post(bloque)
    }
}

/**
 * Hace [trabajo] en segundo plano y entrega el resultado a [alTerminar] en el hilo principal.
 * Si la pantalla se está cerrando o ya se destruyó, [alTerminar] no se ejecuta (evita fallos
 * por tocar vistas que ya no existen). Los errores llegan dentro del `Result`.
 */
fun <T> AppCompatActivity.enSegundoPlano(trabajo: () -> T, alTerminar: (Result<T>) -> Unit) {
    Background.run {
        // runCatching atrapa cualquier error del trabajo y lo entrega dentro del Result (no cierra la app)
        val resultado = runCatching(trabajo)
        // Solo se entrega el resultado si la pantalla sigue viva
        Background.ui { if (!isFinishing && !isDestroyed) alTerminar(resultado) }
    }
}