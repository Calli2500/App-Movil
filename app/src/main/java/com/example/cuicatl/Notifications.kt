package com.example.cuicatl

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Canales y avisos de la app.
 *
 * - CHANNEL_PLAYER: notificación con los controles de la música (importancia baja: no suena ni vibra).
 * - CHANNEL_EXTRACT: aviso cuando termina de extraerse el audio de un video.
 */
object AppNotifications {

    // Identificadores de los canales (no cambian aunque cambie el texto que ve el usuario)
    const val CHANNEL_EXTRACT = "channel_extract"
    const val CHANNEL_PLAYER = "channel_player"
    // Número de la notificación de extracción (si se repite, se reemplaza la anterior)
    private const val EXTRACT_NOTIFICATION_ID = 2001

    // Los canales solo existen desde Android 8 (API 26)
    /**
     * Crea los canales si no existen (llamarla varias veces no hace daño).
     */
    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_EXTRACT, "Extracción de audio", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Avisa cuando termina de extraerse el audio de un video" }
        )

        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PLAYER, "Reproductor", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controles de la música en reproducción"
                setShowBadge(false)
            }
        )
    }

    /**
     * Muestra "Audio extraído"; al tocarla abre la biblioteca.
     */
    fun notifyExtractionDone(context: Context, title: String) {
        ensureChannels(context)

        // Al tocar la notificación se abre MainActivity. FLAG_IMMUTABLE = nadie más puede modificar este intent (más seguro)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_EXTRACT)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Audio extraído")
            .setContentText(title)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()

        // Sin permiso (Android 13+) simplemente no se muestra
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        NotificationManagerCompat.from(context).notify(EXTRACT_NOTIFICATION_ID, notification)
    }
}