package com.kendo.lofi.ui

import com.kendo.lofi.playback.isFromRadio
import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.kendo.lofi.data.RecentSong
import com.kendo.lofi.data.QueueEntry
import com.kendo.lofi.data.QueueHistory
import com.kendo.lofi.data.Recents
import com.kendo.lofi.playback.EXTRA_DURATION
import com.kendo.lofi.playback.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Estado del reproductor para la UI, leído del PlaybackService a través de un MediaController. */
class PlayerConnection(
    context: Context,
    private val scope: CoroutineScope,
) : Player.Listener {
    private var controller: MediaController? = null
    private var ticker: Job? = null

    // Cola actual para el Historial de Sonando (se actualiza mientras la radio la alarga)
    private var queueTitle: String? = null
    private var queueStart = 0
    private var savedQueueSize = 0

    var current by mutableStateOf<MediaMetadata?>(null)
        private set
    var currentId by mutableStateOf<String?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set

    /** ¿Suena la RADIO? (se eligió ◎ radio, o la cola se acabó y siguió con similares) */
    var inRadio by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    /** Hasta dónde está cargado el audio (para el indicador CARGANDO). */
    var bufferedMs by mutableLongStateOf(0L)
        private set
    var queue by mutableStateOf<List<MediaItem>>(emptyList())
        private set
    var currentIndex by mutableIntStateOf(-1)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    var error by mutableStateOf<PlaybackException?>(null)
        private set

    /** Velocidad (1 = normal), como la de Stellio. */
    var speed by mutableFloatStateOf(1f)
        private set

    init {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener(
            {
                controller = future.get().also {
                    it.addListener(this)
                    refresh(it)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    fun release() {
        ticker?.cancel()
        controller?.release()
        controller = null
    }

    /** Pone una cola nueva; con [title] queda en el Historial de Sonando. */
    fun play(
        items: List<MediaItem>,
        startIndex: Int = 0,
        title: String? = null,
    ) {
        val c = controller ?: return
        if (items.isEmpty()) return
        queueTitle = title
        queueStart = startIndex
        savedQueueSize = 0
        c.setMediaItems(items, startIndex, 0L)
        c.prepare()
        c.play()
    }

    fun addToQueue(items: List<MediaItem>) {
        val c = controller ?: return
        c.addMediaItems(items)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    /** "Reproducir a continuación": justo después de la que suena. */
    fun playNext(items: List<MediaItem>) {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return play(items)
        c.addMediaItems(c.currentMediaItemIndex + 1, items)
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
    }

    fun move(
        from: Int,
        to: Int,
    ) {
        val c = controller ?: return
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount && from != to) c.moveMediaItem(from, to)
    }

    /** Vaciar la cola: se detiene la música. */
    fun clearQueue() {
        controller?.run {
            stop()
            clearMediaItems()
        }
    }

    fun playAt(index: Int) {
        val c = controller ?: return
        c.seekTo(index, 0L)
        c.prepare()
        c.play()
    }

    /**
     * RADIO sin cortar: deja solo la canción que suena (sigue donde va) y el servicio,
     * al ver la cola de una sola canción, la continúa con similares.
     */
    fun keepOnlyCurrent(title: String) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        if (index < 0) return
        queueTitle = title
        queueStart = 0
        savedQueueSize = 0
        if (index + 1 < c.mediaItemCount) c.removeMediaItems(index + 1, c.mediaItemCount)
        if (index > 0) c.removeMediaItems(0, index)
    }

    fun removeAt(index: Int) {
        controller?.takeIf { index in 0 until it.mediaItemCount }?.removeMediaItem(index)
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() = skip { it.seekToNextMediaItem() }

    fun previous() = skip { it.seekToPrevious() }

    /** Tras un error el reproductor queda detenido: al cambiar de canción se vuelve a preparar. */
    private fun skip(move: (MediaController) -> Unit) {
        val c = controller ?: return
        val stopped = c.playbackState == Player.STATE_IDLE
        move(c)
        if (stopped) {
            c.prepare()
            c.play()
        }
    }

    fun seekToFraction(fraction: Float) {
        val c = controller ?: return
        if (durationMs > 0) c.seekTo((durationMs * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    /** 1× → 1.25× → 1.5× → 0.75× → 1× (el tono se mantiene). */
    fun cycleSpeed() {
        val c = controller ?: return
        val next = SPEEDS.getOrNull(SPEEDS.indexOfFirst { it == c.playbackParameters.speed } + 1) ?: SPEEDS.first()
        c.setPlaybackSpeed(next)
    }

    fun cycleRepeat() {
        controller?.let {
            it.repeatMode =
                when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
        }
    }

    override fun onEvents(
        player: Player,
        events: Player.Events,
    ) {
        refresh(player)
    }

    private fun refresh(player: Player) {
        val item = player.currentMediaItem
        // Guardar en RECIENTES cuando de verdad suena
        if (item != null && player.isPlaying) {
            val meta = item.mediaMetadata
            Recents.addSong(item.toRecentSong())
        }
        current = player.currentMediaItem?.mediaMetadata
        currentId = player.currentMediaItem?.mediaId
        isPlaying = player.isPlaying
        isLoading = player.playbackState == Player.STATE_BUFFERING
        durationMs = player.duration.coerceAtLeast(0L)
        positionMs = player.currentPosition
        bufferedMs = player.bufferedPosition
        queue = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        queueTitle?.let { title ->
            if (queue.size >= 2 && queue.size != savedQueueSize) {
                savedQueueSize = queue.size
                QueueHistory.push(QueueEntry(title, queue.map(MediaItem::toRecentSong), queueStart, System.currentTimeMillis()))
            }
        }
        currentIndex = player.currentMediaItemIndex
        inRadio = queueTitle?.startsWith("radio") == true || player.currentMediaItem?.isFromRadio == true
        shuffle = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        speed = player.playbackParameters.speed
        error = player.playerError
        if (isPlaying || isLoading) startTicker() else ticker?.cancel()
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker =
            scope.launch {
                while (isActive) {
                    controller?.let {
                        positionMs = it.currentPosition
                        durationMs = it.duration.coerceAtLeast(0L)
                        bufferedMs = it.bufferedPosition
                    }
                    delay(if (isLoading) 150 else 500)
                }
            }
    }
}

private val SPEEDS = listOf(1f, 1.25f, 1.5f, 0.75f)

fun MediaItem.toRecentSong() =
    RecentSong(
        id = mediaId,
        title = mediaMetadata.title?.toString().orEmpty(),
        artist = mediaMetadata.artist?.toString().orEmpty(),
        artworkUri = mediaMetadata.artworkUri?.toString(),
        durationSeconds = mediaMetadata.extras?.getInt(EXTRA_DURATION)?.takeIf { it > 0 },
    )
