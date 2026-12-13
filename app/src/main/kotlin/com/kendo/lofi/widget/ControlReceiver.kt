package com.kendo.lofi.widget

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import androidx.media3.session.MediaButtonReceiver
import com.kendo.lofi.playback.PlaybackService

/**
 * Botones del widget y de la ventana MINI. El MediaButtonReceiver de Media3 solo acepta "play" en
 * Android 8+, así que anterior/siguiente/pausa van directo al reproductor (mismo proceso).
 * Si el servicio no está corriendo, "play" lo arranca por la vía de Media3.
 */
class ControlReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val player = PlaybackService.player
        if (player == null) {
            if (intent.action == PLAY_PAUSE) {
                context.sendBroadcast(
                    Intent(Intent.ACTION_MEDIA_BUTTON)
                        .setComponent(ComponentName(context, MediaButtonReceiver::class.java))
                        .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)),
                )
            }
            return
        }
        when (intent.action) {
            PREVIOUS -> player.seekToPrevious()
            NEXT -> player.seekToNextMediaItem()
            PLAY_PAUSE ->
                when {
                    player.isPlaying -> player.pause()
                    // Servicio vivo pero sin cola (recién abierta la app): retomar lo último
                    player.mediaItemCount == 0 -> PlaybackService.instance?.resumeLast()
                    else -> player.play()
                }
            SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            LIKE -> PlaybackService.instance?.toggleLike()
        }
    }

    companion object {
        const val PREVIOUS = "com.kendo.lofi.PREVIOUS"
        const val PLAY_PAUSE = "com.kendo.lofi.PLAY_PAUSE"
        const val NEXT = "com.kendo.lofi.NEXT"
        const val SHUFFLE = "com.kendo.lofi.SHUFFLE"
        const val LIKE = "com.kendo.lofi.LIKE"

        fun pendingIntent(
            context: Context,
            action: String,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                action.hashCode(),
                Intent(action).setClass(context, ControlReceiver::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
