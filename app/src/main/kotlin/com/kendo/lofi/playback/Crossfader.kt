package com.kendo.lofi.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import com.kendo.lofi.data.NowPlayingInfo
import com.kendo.lofi.data.Settings
import timber.log.Timber

/**
 * Transición suave (crossfade). El reproductor principal (el de la sesión, la cola, la
 * notificación) salta a la siguiente al empezar el fundido y sube de volumen; un segundo
 * reproductor "cola" toca el final de la que se va y baja hasta apagarse.
 *
 * Para que no se note el cambio, la cola se prepara unos segundos antes, ya puesta en el punto
 * donde empieza el fundido y en pausa; el cambio se hace justo en ese momento.
 */
class Crossfader(
    private val context: Context,
    private val player: ExoPlayer,
    private val sources: MediaSource.Factory,
    /** Volumen de la principal mientras sube (0–1; el servicio le aplica PAREJO encima). */
    private val setMainFade: (Float) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var tail: ExoPlayer? = null
    private var armedId: String? = null
    private var armedIndex = C.INDEX_UNSET
    private var fading = false
    private var handover: Runnable? = null
    private var ramp: Runnable? = null

    /** Lo llama el servicio cada ~200 ms mientras suena. */
    fun tick() {
        if (fading) return
        if (!Settings.crossfade.value || !shouldFadeIntoNext()) return disarm()
        val fadeMs = Settings.crossfadeSeconds.value * 1000L
        val duration = player.duration
        val position = player.currentPosition
        val remaining = duration - position
        val startAt = duration - fadeMs
        val current = player.currentMediaItem ?: return disarm()
        // Unos segundos antes: preparar la cola en pausa, ya en el punto del fundido
        if (remaining <= fadeMs + PREPARE_AHEAD_MS && armedId != current.mediaId && remaining > fadeMs) arm(current, startAt)
        val armed = tail ?: return
        if (armedId != current.mediaId || armedIndex != player.currentMediaItemIndex) return disarm()
        // Ya cerca: el cambio se agenda para el momento exacto
        if (handover == null && remaining <= fadeMs + TICK_MS * 2) {
            val delay = (startAt - position).coerceAtLeast(0L)
            handover = Runnable { startFade(armed, current, fadeMs) }.also { handler.postDelayed(it, delay) }
        }
    }

    /** ¿Toca fundir con la siguiente? No con REPETIR una, DORMIR al terminar, canciones cortas ni álbumes seguidos. */
    private fun shouldFadeIntoNext(): Boolean {
        if (!player.isPlaying || !player.hasNextMediaItem()) return false
        if (player.repeatMode == Player.REPEAT_MODE_ONE || player.pauseAtEndOfMediaItems) return false
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration < Settings.crossfadeSeconds.value * 1000L * 3) return false
        if (Settings.crossfadeSkipAlbum.value && sameAlbum()) return false
        return true
    }

    private fun sameAlbum(): Boolean {
        val now = player.currentMediaItem?.mediaMetadata ?: return false
        val next = player.getMediaItemAt(player.nextMediaItemIndex).mediaMetadata
        val album = now.albumTitle?.toString()?.takeIf(String::isNotBlank) ?: return false
        return album == next.albumTitle?.toString() && now.artist?.toString() == next.artist?.toString()
    }

    private fun arm(
        item: MediaItem,
        startAt: Long,
    ) {
        disarm()
        armedId = item.mediaId
        armedIndex = player.currentMediaItemIndex
        tail =
            newTail().apply {
                setMediaItem(item, startAt)
                volume = 0f
                playWhenReady = false
                prepare()
            }
    }

    private fun startFade(
        tailPlayer: ExoPlayer,
        from: MediaItem,
        fadeMs: Long,
    ) {
        handover = null
        if (tailPlayer.playbackState != Player.STATE_READY || !player.isPlaying || player.currentMediaItem?.mediaId != from.mediaId) {
            Timber.tag(TAG).d("Transición: la cola no estaba lista; pasa normal")
            return disarm()
        }
        fading = true
        tail = null
        armedId = null
        val startVolume = player.volume
        tailPlayer.volume = startVolume
        tailPlayer.play()
        setMainFade(0f)
        player.seekToNextMediaItem()
        NowPlayingInfo.setFadingFrom(label(from))
        Timber.tag(TAG).d("Transición de %d s: %s → %s", fadeMs / 1000, from.mediaMetadata.title, player.currentMediaItem?.mediaMetadata?.title)
        runRamp(tailPlayer, startVolume, fadeMs)
    }

    /**
     * Fundido corto al saltar (▶▶, ◀◀ o elegir otra): la que suena sigue 1 s bajando en la cola
     * mientras la nueva sube. Lo llama el reproductor de la sesión justo antes de saltar.
     */
    fun beforeSkip() {
        if (!Settings.crossfade.value || !Settings.crossfadeOnSkip.value || !player.isPlaying) return
        val item = player.currentMediaItem ?: return
        disarm()
        stopFade()
        fading = true
        val startVolume = player.volume
        val tailPlayer =
            newTail().apply {
                setMediaItem(item, player.currentPosition)
                volume = startVolume
                playWhenReady = true
                prepare()
            }
        setMainFade(0f)
        NowPlayingInfo.setFadingFrom(label(item))
        Timber.tag(TAG).d("Fundido corto al saltar desde %s", item.mediaMetadata.title)
        runRamp(tailPlayer, startVolume, SKIP_FADE_MS)
    }

    private fun runRamp(
        tailPlayer: ExoPlayer,
        startVolume: Float,
        fadeMs: Long,
    ) {
        val start = SystemClock.elapsedRealtime()
        tail = tailPlayer
        ramp =
            object : Runnable {
                override fun run() {
                    // Este fundido ya terminó o lo reemplazó otro: no tocar un reproductor soltado
                    if (ramp !== this || tail !== tailPlayer) return
                    val t = ((SystemClock.elapsedRealtime() - start).toFloat() / fadeMs).coerceIn(0f, 1f)
                    // Curva de igual potencia: el total no baja a la mitad del fundido
                    tailPlayer.volume = startVolume * kotlin.math.cos(t * Math.PI / 2).toFloat()
                    setMainFade(kotlin.math.sin(t * Math.PI / 2).toFloat())
                    if (t < 1f) handler.postDelayed(this, RAMP_STEP_MS) else stopFade()
                }
            }.also { handler.post(it) }
    }

    /** Termina el fundido (o lo corta si se pausó): suelta la cola y deja la principal a su volumen. */
    fun stopFade() {
        ramp?.let(handler::removeCallbacks)
        ramp = null
        if (fading) {
            tail?.run {
                stop()
                release()
            }
            tail = null
        }
        fading = false
        setMainFade(1f)
        NowPlayingInfo.setFadingFrom(null)
    }

    /** Suelta lo preparado (cambió la canción, se apagó la transición…). */
    fun disarm() {
        handover?.let(handler::removeCallbacks)
        handover = null
        if (!fading) {
            tail?.run {
                stop()
                release()
            }
            tail = null
        }
        armedId = null
        armedIndex = C.INDEX_UNSET
    }

    fun release() {
        disarm()
        stopFade()
    }

    private fun newTail(): ExoPlayer =
        ExoPlayer
            .Builder(context)
            .setMediaSourceFactory(sources)
            // Sin foco de audio propio: el que manda es el principal
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            .setLoadControl(wholeSongLoadControl())
            .build()

    private fun label(item: MediaItem) = listOfNotNull(item.mediaMetadata.title, item.mediaMetadata.artist).joinToString(" · ")

    companion object {
        private const val TAG = "Crossfader"
        const val TICK_MS = 200L
        private const val PREPARE_AHEAD_MS = 4_000L
        private const val RAMP_STEP_MS = 50L
        private const val SKIP_FADE_MS = 1_000L
    }
}
