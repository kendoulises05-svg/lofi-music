package com.kendo.lofi.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.kendo.lofi.MainActivity
import com.kendo.lofi.R
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.data.Settings
import com.kendo.lofi.playback.AudioResolver.Engine
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Prueba diaria de los motores del audio: resuelve una canción de control con cada uno (sin reproducirla, solo
 * revisa 1 byte), lo guarda en el registro y avisa con una notificación si un motor que servía se cayó.
 */
class EngineCheckWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    companion object {
        private const val TAG = "EngineCheck"
        private const val DAILY = "engine-check-daily"
        private const val NOW = "engine-check-now"
        private const val CHANNEL = "engines"
        private const val NOTIFICATION_ID = 4107

        /** Con el ahorro de datos activo (en cualquier nivel), solo con wifi sin límite. */
        private fun constraints() =
            Constraints
                .Builder()
                .setRequiredNetworkType(
                    if (Settings.dataSaver.value == DataSaver.Level.NEVER) NetworkType.CONNECTED else NetworkType.UNMETERED,
                ).build()

        /** Al abrir la app: programa (o actualiza) la prueba de cada día. */
        fun schedule(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<EngineCheckWorker>(1, TimeUnit.DAYS)
                    .setConstraints(constraints())
                    .setInitialDelay(1, TimeUnit.HOURS)
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Ajustes › registro › «probar motores». */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<EngineCheckWorker>().setConstraints(constraints()).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        }
    }

    override suspend fun doWork(): Result {
        val resolver = AudioResolver.get(applicationContext)
        val videoId = resolver.controlVideoId
        val before = Engine.entries.associateWith { EngineHealth[it].working }
        Timber.tag(TAG).i("Prueba de motores con %s", videoId)
        val results = resolver.checkEngines(videoId)
        results.forEach { (engine, error) ->
            EngineHealth.recordCheck(engine, error == null, error)
            if (error == null) {
                Timber.tag(TAG).i("✓ %s", engine.label)
            } else {
                Timber.tag(TAG).w("✕ %s: %s", engine.label, EngineHealth.describe(error))
            }
        }
        val fell = results.filter { (engine, error) -> error != null && before[engine] == true }.keys
        val allDown = results.values.all { it != null }
        if (fell.isNotEmpty() || allDown) notify(fell, allDown)
        return Result.success()
    }

    private fun notify(
        fell: Set<Engine>,
        allDown: Boolean,
    ) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Motores de audio", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Aviso si un motor del audio deja de funcionar (prueba diaria)"
                },
            )
        }
        val title = if (allDown) "Ningún motor de audio funciona" else "Se cayó un motor de audio"
        val text =
            if (allDown) {
                "YouTube cambió algo: la música de YouTube puede no sonar. Revisa Ajustes › registro."
            } else {
                fell.joinToString { it.label } + " dejó de funcionar; la app usa los otros. Detalle en Ajustes › registro."
            }
        val open =
            PendingIntent.getActivity(
                applicationContext,
                0,
                Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            android.app.Notification
                .Builder(applicationContext, CHANNEL)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}
