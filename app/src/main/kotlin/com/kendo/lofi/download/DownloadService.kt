package com.kendo.lofi.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kendo.lofi.MainActivity
import com.kendo.lofi.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Mantiene viva la app mientras hay descargas en la cola (Android cierra lo que no se ve) y muestra el
 * avance en una notificación. Se detiene sola cuando la cola queda vacía.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_STOP) {
            Downloads.remove(Downloads.queued.value)
            stop()
            return START_NOT_STICKY
        }
        val ok =
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    build(Downloads.progress.value, Downloads.jobs.value),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
                )
            }.onFailure { Timber.w("Descargas sin servicio en primer plano: %s", it.message) }.isSuccess
        if (!ok) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            scope.launch {
                combine(Downloads.progress, Downloads.jobs) { progress, jobs -> progress to jobs }
                    .distinctUntilChanged()
                    // A lo mucho una vez por segundo: Android ignora las que llegan más seguido
                    .sample(1_000)
                    .collect { (progress, jobs) ->
                        if (jobs.none { it.state != JobState.FAILED }) {
                            stop()
                        } else {
                            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(progress, jobs))
                        }
                    }
            }
        }
        return START_NOT_STICKY
    }

    /** Android 15 corta el tipo «sincronizar datos» a las 6 h: la cola sigue al volver a la app. */
    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        stop()
    }

    private fun stop() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun build(
        progress: DownloadProgress?,
        jobs: List<DownloadJob>,
    ): Notification {
        val waiting = jobs.firstOrNull { it.state == JobState.NETWORK }
        val failed = jobs.count { it.state == JobState.FAILED }
        val open =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val cancel =
            PendingIntent.getService(
                this,
                1,
                Intent(this, DownloadService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        // Lo importante va en el título: con barra, Android a veces no muestra el texto de abajo
        val title =
            when {
                waiting != null -> if (com.kendo.lofi.data.Settings.wifiOnly.value) "Esperando wifi · ${waiting.request.title}" else "Esperando internet · ${waiting.request.title}"
                progress == null -> "Preparando descargas…"
                else -> "↓ ${progress.title}"
            }
        val text =
            buildString {
                if (progress != null) append("${minOf(progress.done + 1, progress.total)} de ${progress.total} · ${progress.percent}%")
                if (failed > 0) append(" · $failed con error")
            }
        return NotificationCompat
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.small_icon)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText("Descargas")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setProgress(100, progress?.percent ?: 0, progress == null || waiting != null)
            .addAction(0, "Cancelar todo", cancel)
            .build()
    }

    companion object {
        private const val CHANNEL = "descargas"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "com.kendo.lofi.download.STOP"

        private const val DONE_ID = 8

        /** «✓ 10 canciones descargadas · 1 con error»; al tocarlo abre Descargas. Se quita sola al tocarla. */
        fun notifyFinished(
            context: Context,
            ok: Int,
            failed: Int,
        ) {
            ensureChannel(context)
            val open =
                PendingIntent.getActivity(
                    context,
                    2,
                    Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            val title =
                when {
                    ok == 0 -> "No se pudo descargar ${if (failed == 1) "la canción" else "ninguna de las $failed"}"
                    ok == 1 -> "✓ 1 canción descargada"
                    else -> "✓ $ok canciones descargadas"
                }
            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.small_icon)
                    .setContentTitle(title)
                    .setContentText(if (failed > 0) "$failed con error · toca para reintentar" else "Ya se oyen sin internet")
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setContentIntent(open)
                    .build()
            runCatching { context.getSystemService(NotificationManager::class.java).notify(DONE_ID, notification) }
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Descargas", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Avance de las canciones que se están bajando"
                        setShowBadge(false)
                    },
                )
            }
        }

        /** Arranca (o despierta) el servicio. Desde segundo plano Android puede no dejar: la cola sigue igual. */
        fun start(context: Context) {
            ensureChannel(context)
            // Lo de «terminó» de la vez pasada ya no vale
            context.getSystemService(NotificationManager::class.java).cancel(DONE_ID)
            runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
                .onFailure { Timber.w("No se pudo arrancar el servicio de descargas: %s", it.message) }
        }
    }
}
