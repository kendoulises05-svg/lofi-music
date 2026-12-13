package com.kendo.lofi

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.kendo.lofi.playback.PlaybackService
import com.kendo.lofi.playback.TestHooks
import com.kendo.lofi.playback.toMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import timber.log.Timber

/**
 * Solo en la versión de depuración: pruebas desde adb.
 *
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.PLAY --es q "yuragi" --ei n 20 --ez shuffle true
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.FORBID --ei n 3
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.NEXT
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.SHUFFLE --ez on true
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.STATE
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.SPECTRUM --ei n 15
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.ART --es url "https://i.ytimg.com/vi/ID/hqdefault.jpg" --ei px 720
 *   adb shell am broadcast -n com.kendo.lofi/.DebugReceiver -a com.kendo.lofi.debug.RESOLVE --es id VIDEO_ID --ei itag 140
 *
 * Lo que pasa queda en logcat con la etiqueta `LofiTest`.
 */
class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as LofiApplication
        when (intent.action) {
            ACTION_FORBID -> {
                TestHooks.forcedForbidden.set(intent.getIntExtra("n", 1))
                Timber.tag(TAG).i("Los próximos %d pedidos de audio darán 403", TestHooks.forcedForbidden.get())
                return
            }
        }
        if (intent.action == ACTION_ART) {
            // Carga una carátula con el cargador de la app (con VideoArt) y anota de qué tamaño quedó
            app.scope.launch {
                val url = intent.getStringExtra("url") ?: return@launch
                val px = intent.getIntExtra("px", 720)
                val request = coil3.request.ImageRequest.Builder(context).data(url).size(px).build()
                val result = coil3.SingletonImageLoader.get(context).execute(request)
                val image = result.image
                Timber.tag(TAG).i("ART %s px=%d → %s %sx%s", url, px, result::class.simpleName, image?.width, image?.height)
            }
            return
        }
        if (intent.action == ACTION_SPECTRUM) {
            // Mira el visualizador unos segundos (como si Sonando estuviera abierto) y anota las barras
            app.scope.launch {
                val stop = com.kendo.lofi.playback.Spectrum.watch()
                val out = FloatArray(com.kendo.lofi.playback.Spectrum.BANDS)
                repeat(intent.getIntExtra("n", 15)) {
                    kotlinx.coroutines.delay(200)
                    val has = com.kendo.lofi.playback.Spectrum.current(true, out)
                    Timber.tag(TAG).i("SPECTRUM %s %s", if (has) "on " else "off", out.joinToString("") { v -> " ▁▂▃▄▅▆▇█"[(v * 8).toInt().coerceIn(0, 8)].toString() })
                }
                stop()
            }
            return
        }
        if (intent.action == ACTION_RESOLVE) {
            // Como lo pide Descargas: formato fijo (140/141 = AAC .m4a). Solo pide la URL, no baja nada
            app.scope.launch {
                val id = intent.getStringExtra("id") ?: return@launch
                val itag = intent.getIntExtra("itag", 140)
                val started = System.currentTimeMillis()
                runCatching { com.kendo.lofi.playback.AudioResolver.get(context).resolve(id, itag) }
                    .onSuccess { Timber.tag(TAG).i("RESOLVE %s itag=%d → formato %d %s (%d ms)", id, itag, it.formatId, it.mimeType, System.currentTimeMillis() - started) }
                    .onFailure { Timber.tag(TAG).e(it, "RESOLVE %s itag=%d falló", id, itag) }
            }
            return
        }
        app.scope.launch {
            runCatching { handle(context.applicationContext, intent) }
                .onFailure { Timber.tag(TAG).e(it, "Falló %s", intent.action) }
        }
    }

    private suspend fun handle(
        context: Context,
        intent: Intent,
    ) {
        val songs =
            if (intent.action == ACTION_PLAY) {
                val query = intent.getStringExtra("q") ?: "yuragi"
                YouTube
                    .search(query, YouTube.SearchFilter.FILTER_SONG)
                    .getOrThrow()
                    .items
                    .filterIsInstance<SongItem>()
                    .take(intent.getIntExtra("n", 20))
            } else {
                emptyList()
            }
        withContext(Dispatchers.Main) {
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val future = MediaController.Builder(context, token).buildAsync()
            val controller =
                suspendCancellableCoroutine { cont ->
                    future.addListener({ cont.resumeWith(runCatching { future.get() }) }, ContextCompat.getMainExecutor(context))
                }
            try {
                when (intent.action) {
                    ACTION_PLAY -> {
                        controller.shuffleModeEnabled = intent.getBooleanExtra("shuffle", false)
                        controller.setMediaItems(songs.map { it.toMediaItem() }, 0, 0L)
                        controller.prepare()
                        controller.play()
                        Timber.tag(TAG).i("PLAY %d canciones: %s", songs.size, songs.joinToString { it.id })
                    }
                    ACTION_NEXT -> {
                        controller.seekToNextMediaItem()
                        controller.play()
                        Timber.tag(TAG).i("NEXT → %s", controller.currentMediaItem?.mediaId)
                    }
                    ACTION_SHUFFLE -> {
                        controller.shuffleModeEnabled = intent.getBooleanExtra("on", !controller.shuffleModeEnabled)
                        Timber.tag(TAG).i("SHUFFLE %s", controller.shuffleModeEnabled)
                    }
                    ACTION_STATE ->
                        Timber.tag(TAG).i(
                            "STATE state=%d playing=%s item=%s idx=%d/%d pos=%d error=%s shuffle=%s",
                            controller.playbackState,
                            controller.isPlaying,
                            controller.currentMediaItem?.mediaId,
                            controller.currentMediaItemIndex,
                            controller.mediaItemCount,
                            controller.currentPosition,
                            controller.playerError?.errorCodeName,
                            controller.shuffleModeEnabled,
                        )
                }
            } finally {
                controller.release()
            }
        }
    }

    private companion object {
        const val TAG = "LofiTest"
        const val ACTION_PLAY = "com.kendo.lofi.debug.PLAY"
        const val ACTION_FORBID = "com.kendo.lofi.debug.FORBID"
        const val ACTION_NEXT = "com.kendo.lofi.debug.NEXT"
        const val ACTION_SHUFFLE = "com.kendo.lofi.debug.SHUFFLE"
        const val ACTION_STATE = "com.kendo.lofi.debug.STATE"
        const val ACTION_RESOLVE = "com.kendo.lofi.debug.RESOLVE"
        const val ACTION_SPECTRUM = "com.kendo.lofi.debug.SPECTRUM"
        const val ACTION_ART = "com.kendo.lofi.debug.ART"
    }
}
