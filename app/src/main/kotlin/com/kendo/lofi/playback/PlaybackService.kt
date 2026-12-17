package com.kendo.lofi.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.CommandButton
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.datasource.DataSourceBitmapLoader
import android.os.Bundle
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.data.Likes
import com.kendo.lofi.data.Titles
import com.kendo.lofi.lastfm.LastFm
import androidx.media3.session.MediaSession
import androidx.media3.common.ForwardingPlayer
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.kendo.lofi.MainActivity
import com.kendo.lofi.R
import com.kendo.lofi.data.Genres
import com.kendo.lofi.data.History
import com.kendo.lofi.data.NowPlayingInfo
import com.kendo.lofi.data.Play
import com.kendo.lofi.data.QueueHistory
import com.kendo.lofi.ui.toMediaItem
import com.kendo.lofi.ui.toRecentSong
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.SleepTimer
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.widget.LofiWidget
import android.graphics.Bitmap
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.kendo.lofi.block.withoutBlockedGenresInChunks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Reproductor en segundo plano: notificación, pantalla de bloqueo, auriculares y Bluetooth
 * vienen de la MediaSession. Cuando la cola está por acabarse, sigue con RADIO (`next` de YouTube),
 * siempre sin géneros bloqueados.
 */
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var resolver: AudioResolver
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null

    private var radioSeed: String? = null
    private var radioContinuation: String? = null
    private var radioJob: Job? = null
    // Escucha actual (para el historial de Estadísticas)
    private var listening: MediaItem? = null
    private var listenedMs = 0L
    private var playingSince = 0L
    private var moodJob: Job? = null
    private var recordedTs: Long? = null // escucha ya guardada (pasó de 30 s)
    private var listenStartedAt = 0L // segundos Unix: cuándo empezó (para Last.fm)
    private var scrobbledItem: MediaItem? = null
    private var listenJob: Job? = null

    private var forbiddenMediaId: String? = null
    private var forbiddenRetries = 0

    /** La que suena, para [UpcomingShuffleOrder] (se lee fuera del reproductor). */
    @Volatile
    private var shuffleAnchor = 0

    /** Canciones saltadas seguidas por error: con varias, el problema no es la canción y se detiene. */
    private var failedInARow = 0

    /** Cuándo se pidió la canción actual (para medir cuánto tarda en sonar). */
    private var waitingSince = 0L

    private lateinit var cache: SimpleCache
    private lateinit var cachedFactory: CacheDataSource.Factory
    private lateinit var crossfader: Crossfader

    /** Volumen de PAREJO y factor del fundido (transición suave): el del reproductor es el producto. */
    private var evenVolume = 1f
    private var fadeFactor = 1f
    private var crossfadeJob: Job? = null
    private var prefetchJob: Job? = null
    private var prefetchedIds: List<String> = emptyList()
    private var enhancer: LoudnessEnhancer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        resolver = AudioResolver.get(this)
        cache = SimpleCache(File(cacheDir, "audio"), LeastRecentlyUsedCacheEvictor(AUDIO_CACHE_BYTES), StandaloneDatabaseProvider(this))
        player =
            ExoPlayer
                .Builder(this, SpectrumRenderers(this))
                .setMediaSourceFactory(mediaSourceFactory(dataSourceFactory().also { cachedFactory = it }))
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    true,
                ).setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .setLoadControl(wholeSongLoadControl())
                .build()
        player.addListener(PlayerEvents())
        Companion.player = player
        instance = this
        // ALEATORIO y REPETIR se recuerdan entre sesiones
        resetShuffleOrder()
        player.shuffleModeEnabled = Settings.shuffle
        player.repeatMode = Settings.repeatMode
        scope.launch { Settings.even.collect { applyEven() } }
        scope.launch { SleepTimer.mode.collect(::onSleepMode) }

        val openApp =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        session =
            MediaSession
                .Builder(this, SkipFadingPlayer(player))
                .setSessionActivity(openApp)
                .setCallback(SessionCallback())
                .setBitmapLoader(CtosBitmapLoader(this, CacheBitmapLoader(DataSourceBitmapLoader(this))))
                .setMediaButtonPreferences(mediaButtons())
                .build()
        crossfader =
            Crossfader(this, player, mediaSourceFactory(cachedFactory)) { factor ->
                fadeFactor = factor
                player.volume = evenVolume * fadeFactor
            }
        // ♡ y ⤮ de la notificación y el widget siguen a la cuenta, al mood y a lo que suena
        scope.launch { Likes.ids.collect { refreshControls() } }
        scope.launch { AuthStore.account.collect { refreshControls() } } // el ♡ aparece al iniciar sesión
        scope.launch { NowPlayingInfo.mood.collect { updateWidget() } }
        scope.launch { AuthStore.account.collect { refreshControls() } }
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.small_icon) },
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Si no está sonando nada, cerrar todo al quitar la app de recientes (libera RAM)
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Con música sonando o en cola, QuickJS se queda: soltarlo hacía que la siguiente canción tardara
        // varios segundos en volver a arrancarlo. Solo si Android está por cerrar la app.
        val busy = player.playWhenReady && player.mediaItemCount > 0
        if (!busy || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) resolver.trimMemory(level)
    }

    override fun onDestroy() {
        stopWaitingForNetwork()
        saveResume()
        Companion.player = null
        instance = null
        finishListening()
        scope.cancel()
        crossfader.release()
        enhancer?.release()
        session?.run {
            player.release()
            release()
        }
        session = null
        cache.release()
        super.onDestroy()
    }

    /**
     * Un 403 del servidor de audio no se arregla reintentando la misma URL (ExoPlayer lo hacía 3 veces
     * con esperas: ~5 s perdidos al elegir una canción). Así falla al momento y [onPlayerError] pide
     * tokens nuevos y otra URL.
     */
    private fun mediaSourceFactory(dataSources: CacheDataSource.Factory) =
        DefaultMediaSourceFactory(dataSources).setLoadErrorHandlingPolicy(
            object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
                override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                    return if (isRejectedUrl(info.exception) || isFinalResolveFailure(info.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(info)
                }
            },
        )

    private fun dataSourceFactory(): CacheDataSource.Factory {
        val client =
            OkHttpClient
                .Builder()
                .proxy(YouTube.streamOkHttpProxy)
                .dns(YouTube.dns)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val request = chain.request()
                    // Pruebas (versión de depuración): un 403 a propósito
                    if (request.url.host.endsWith("googlevideo.com") && TestHooks.takeForcedForbidden()) {
                        Timber.tag(TAG).w("Audio 403 a propósito (prueba)")
                        okhttp3.Response
                            .Builder()
                            .request(request)
                            .protocol(okhttp3.Protocol.HTTP_1_1)
                            .code(403)
                            .message("Forbidden (prueba)")
                            .body(okhttp3.ResponseBody.create(null, ByteArray(0)))
                            .build()
                    } else {
                        chain.proceed(request)
                    }
                }.addNetworkInterceptor { chain ->
                    val request = chain.request()
                    val response = chain.proceed(request)
                    if (response.code in 400..499 && request.url.host.endsWith("googlevideo.com")) {
                        Timber.tag(TAG).w(
                            "Audio ${response.code} c=%s pot=%s n=%s nError=%s ua=%s origin=%s range=%s",
                            request.url.queryParameter("c"),
                            !request.url.queryParameter("pot").isNullOrBlank(),
                            !request.url.queryParameter("n").isNullOrBlank(),
                            request.url.queryParameter("n")?.startsWith("enhanced_except_") == true,
                            request.header("User-Agent")?.take(40),
                            request.header("Origin"),
                            request.header("Range"),
                        )
                    }
                    // Ahorro de datos: cuánto audio se baja con datos móviles este mes
                    if (response.isSuccessful && request.url.host.endsWith("googlevideo.com")) DataSaver.countMobile(response.body.contentLength())
                    response
                }.build()
        val http = OkHttpDataSource.Factory(client)
        val chunked = DataSource.Factory { ChunkedDataSource(http.createDataSource(), CHUNK_LENGTH) }
        val resolving = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, chunked), ::resolveDataSpec)
        // Caché de audio: lo que ya sonó se vuelve a tocar sin bajarlo (ni resolver la URL)
        return CacheDataSource
            .Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(resolving)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** Cambia `lofi-yt://videoId` por la URL real del audio (en el hilo del cargador). */
    private fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        if (dataSpec.uri.scheme != YOUTUBE_SCHEME) return dataSpec
        val videoId = dataSpec.uri.host ?: return dataSpec
        // Descargada: se reproduce desde el archivo (sirve sin internet)
        Downloads.uriFor(videoId)?.let { return dataSpec.buildUpon().setUri(it).build() }
        val stream =
            try {
                runBlocking { resolver.resolve(videoId) }
            } catch (e: CancellationException) {
                throw IOException("Cancelado", e)
            } catch (e: LoginRequiredException) {
                throw DataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
            } catch (e: IOException) {
                throw e
            } catch (e: Throwable) {
                throw DataSourceException("No se pudo obtener el audio", e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
        mainHandler.post { applyEven() } // ya se sabe su volumen (PAREJO)
        val resolved =
            dataSpec
                .buildUpon()
                .setUri(stream.url)
                .setHttpRequestHeaders(dataSpec.httpRequestHeaders + stream.requestHeaders)
                .build()
        val contentLength = stream.contentLength.takeIf { it > 0L } ?: return resolved
        if (dataSpec.position >= contentLength) return resolved.buildUpon().setLength(C.LENGTH_UNSET.toLong()).build()
        val remaining = contentLength - dataSpec.position
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) remaining else minOf(dataSpec.length, remaining)
        return resolved.subrange(0L, length)
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands =
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(CMD_LIKE)
                    .add(CMD_SHUFFLE)
                    .build()
            return MediaSession.ConnectionResult
                .AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(mediaButtons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_LIKE -> toggleLike()
                ACTION_SHUFFLE -> player.shuffleModeEnabled = !player.shuffleModeEnabled
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(mediaItems.map { it.withPlayableUri() }.toMutableList())

        /** ▶ con la app cerrada (widget, audífonos, notificación tras reiniciar): retomar lo último. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val (songs, index, position) =
                QueueHistory.resume() ?: return Futures.immediateFailedFuture(UnsupportedOperationException("Nada que retomar"))
            val items = songs.map { it.toMediaItem() }
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(items, index, position))
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Cola nueva: la radio empieza otra vez desde lo que se eligió
            radioJob?.cancel()
            radioSeed = null
            radioContinuation = null
            return super.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)
        }
    }

    private inner class PlayerEvents : Player.Listener {
        override fun onMediaItemTransition(
            mediaItem: MediaItem?,
            reason: Int,
        ) {
            waitingSince = SystemClock.elapsedRealtime()
            shuffleAnchor = player.currentMediaItemIndex
            // Cola nueva: el aleatorio empieza por la que suena (si no, se brincaba las que quedaban «antes»)
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && player.shuffleModeEnabled) resetShuffleOrder()
            finishListening()
            startListening(mediaItem)
            applyEven()
            saveResume()
            maybeExtendWithRadio()
            prefetchNext()
        }

        override fun onTimelineChanged(
            timeline: androidx.media3.common.Timeline,
            reason: Int,
        ) {
            shuffleAnchor = player.currentMediaItemIndex
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) {
                // Cola de una sola canción (◎ radio en Sonando): la radio empieza otra vez desde ella
                if (player.mediaItemCount == 1) {
                    radioJob?.cancel()
                    radioSeed = null
                    radioContinuation = null
                }
                maybeExtendWithRadio()
                prefetchNext() // la radio pudo agregar la siguiente
            }
        }

        override fun onEvents(
            player: Player,
            events: Player.Events,
        ) {
            // También al adelantar (el tiempo del widget) y al cambiar la cola (la siguiente)
            if (events.containsAny(
                    Player.EVENT_MEDIA_METADATA_CHANGED,
                    Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_MEDIA_ITEM_TRANSITION,
                    Player.EVENT_POSITION_DISCONTINUITY,
                    Player.EVENT_TIMELINE_CHANGED,
                )
            ) {
                updateWidget()
            }
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) session?.setMediaButtonPreferences(mediaButtons())
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffleModeEnabled) resetShuffleOrder()
            Settings.saveShuffle(shuffleModeEnabled)
            refreshControls()
            // Cambió cuál sigue: adelantar esas (antes quedaba lista la equivocada)
            maybeExtendWithRadio()
            prefetchNext()
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            Settings.saveRepeat(repeatMode)
            prefetchNext()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            // El ecualizador del sistema (cajón › Ecualizador) se engancha a esta sesión
            sendBroadcast(
                Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, audioSessionId)
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
                    .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC),
            )
            enhancer?.release()
            enhancer = runCatching { LoudnessEnhancer(audioSessionId) }.getOrNull()
            applyEven()
        }

        override fun onPlayWhenReadyChanged(
            playWhenReady: Boolean,
            reason: Int,
        ) {
            // Pausa de verdad (no un instante cargando): la transición suave se corta
            if (!playWhenReady) {
                crossfader.disarm()
                crossfader.stopFade()
            }
            // DORMIR "al terminar": ExoPlayer pausó al final de la canción
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && SleepTimer.mode.value == SleepTimer.Mode.EndOfSong) {
                SleepTimer.off()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            crossfadeJob?.cancel()
            if (isPlaying) {
                // Transición suave: revisa cuánto falta para la siguiente
                crossfadeJob =
                    scope.launch {
                        while (true) {
                            crossfader.tick()
                            delay(Crossfader.TICK_MS)
                        }
                    }
            }
            if (isPlaying && waitingSince > 0) {
                Timber.tag(TAG).i("Suena %s tras %d ms", player.currentMediaItem?.mediaId, SystemClock.elapsedRealtime() - waitingSince)
                waitingSince = 0
            }
            if (isPlaying) {
                failedInARow = 0
                forbiddenMediaId = null // sonó: la próxima vez vuelve a tener sus reintentos
                if (listening == null) startListening(player.currentMediaItem)
                playingSince = SystemClock.elapsedRealtime()
                prefetchNext()
            } else if (playingSince > 0) {
                listenedMs += SystemClock.elapsedRealtime() - playingSince
                playingSince = 0
            }
            saveResume()
        }

        override fun onPlayerError(error: PlaybackException) {
            val current = player.currentMediaItem ?: return
            Timber.tag(TAG).w(error, "Error al reproducir %s", current.mediaId)
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) return // falta sesión: lo muestra la UI
            // 403 y compañía (401, 407, 410…): la URL o el token ya no sirven. Se reintenta de menos a más
            // costoso (otra URL → otra sesión → otro generador de tokens) y si nada sirve, la siguiente
            if (isRejectedUrl(error.cause)) {
                if (forbiddenMediaId != current.mediaId) {
                    forbiddenMediaId = current.mediaId
                    forbiddenRetries = 0
                }
                if (forbiddenRetries < MAX_FORBIDDEN_RETRIES) {
                    forbiddenRetries++
                    val attempt = forbiddenRetries
                    Timber.tag(TAG).i("403 en %s: reintento %d", current.mediaId, attempt)
                    scope.launch {
                        resolver.refreshAfterForbidden(current.mediaId, attempt)
                        // Mientras tanto se pudo cambiar de canción o pausar a mano
                        if (player.currentMediaItem?.mediaId != current.mediaId || player.playerError == null) return@launch
                        player.prepare()
                    }
                    return
                }
            }
            skipFailed(current, error)
        }
    }

    /**
     * Esta canción no se pudo reproducir (403 tras todos los reintentos, sin formato, borrada…): nunca
     * quedarse detenida. Se avisa y se pasa a la siguiente; sin red no se salta (se espera a que vuelva).
     */
    private fun skipFailed(
        item: MediaItem,
        error: PlaybackException,
    ) {
        forbiddenMediaId = null
        // Sin red, YouTube no contesta y todo «falla»: saltar se comería la cola entera
        val offline =
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                !isOnline()
        if (offline) {
            Timber.tag(TAG).i("Sin red en %s: se espera a que vuelva", item.mediaId)
            waitForNetwork()
            return
        }
        val title = item.mediaMetadata.title?.toString() ?: "La canción"
        resolver.invalidate(item.mediaId)
        failedInARow++
        // Varias seguidas: es YouTube (o la cuenta), no la canción. Saltar se comería toda la cola
        if (failedInARow > MAX_FAILED_IN_A_ROW) {
            Timber.tag(TAG).w("%d canciones seguidas fallaron: se detiene", failedInARow)
            failedInARow = 0
            notices.tryEmit("YouTube no está dando el audio ahora. Prueba ▶ en un momento")
            return
        }
        Timber.tag(TAG).i("Saltada %s (%s)", item.mediaId, error.errorCodeName)
        if (!player.hasNextMediaItem()) {
            notices.tryEmit("«$title» no se pudo reproducir")
            return
        }
        notices.tryEmit("«$title» no se pudo reproducir · sigue la siguiente")
        player.seekToNextMediaItem()
        player.prepare()
        player.play()
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private fun isOnline(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Sin internet: al volver la red se reintenta la misma canción donde iba. */
    private fun waitForNetwork() {
        if (networkCallback != null) return
        val connectivity = getSystemService(ConnectivityManager::class.java) ?: return
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                // Solo con internet de verdad (validada): con una red sin salida se volvería a fallar en bucle
                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    caps: android.net.NetworkCapabilities,
                ) {
                    if (!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                    mainHandler.post {
                        if (networkCallback !== this) return@post
                        stopWaitingForNetwork()
                        if (player.playerError != null) {
                            Timber.tag(TAG).i("Volvió la red: se reintenta")
                            player.prepare()
                        }
                    }
                }
            }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }.onFailure { networkCallback = null }
    }

    private fun stopWaitingForNetwork() {
        val callback = networkCallback ?: return
        networkCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
    }

    /** Empieza a contar la escucha y busca su género y mood (Last.fm) para el panel. */
    private fun startListening(item: MediaItem?) {
        listening = item
        listenedMs = 0
        recordedTs = null
        listenStartedAt = System.currentTimeMillis() / 1000
        scrobbledItem = null
        playingSince = if (player.isPlaying) SystemClock.elapsedRealtime() else 0
        item ?: return
        // Se guarda en cuanto pasa de 30 s (si Android cierra la app después, no se pierde)
        listenJob?.cancel()
        listenJob =
            scope.launch {
                lastFmTrack(item)?.let(LastFm::nowPlaying)
                while (recordedTs == null || scrobbledItem !== item) {
                    delay(5_000)
                    if (listening !== item) return@launch
                    if (recordedTs == null && listenedNow() >= MIN_LISTEN_MS) recordListening(item, (listenedNow() / 1000).toInt())
                    maybeScrobble(item)
                }
            }
        moodJob?.cancel()
        moodJob =
            scope.launch {
                val meta = item.mediaMetadata
                val mood = Genres.lookup(this@PlaybackService, meta.artist?.toString().orEmpty(), meta.title?.toString().orEmpty())
                NowPlayingInfo.set(item.mediaId, mood)
            }
    }

    /**
     * Last.fm: se anota una vez por canción si dura más de 30 s y ya se escuchó la mitad o 4 min
     * (lo que pase primero), como pide Last.fm.
     */
    private fun maybeScrobble(item: MediaItem) {
        if (scrobbledItem === item || LastFm.user.value == null) return
        val duration = player.duration.takeIf { it != C.TIME_UNSET && player.currentMediaItem === item } ?: return
        if (duration <= LastFm.MIN_TRACK_MS) return
        if (listenedNow() < minOf(duration / 2, LastFm.MAX_NEEDED_MS)) return
        scrobbledItem = item
        lastFmTrack(item)?.let { LastFm.scrobble(item.mediaId, it, listenStartedAt) }
    }

    private fun lastFmTrack(item: MediaItem): LastFm.Track? {
        val meta = item.mediaMetadata
        val title = Titles.clean(meta.title?.toString().orEmpty()).takeIf(String::isNotBlank) ?: return null
        val artist = Titles.cleanArtist(meta.artist?.toString().orEmpty()).takeIf(String::isNotBlank) ?: return null
        val seconds = (player.duration.takeIf { it != C.TIME_UNSET && player.currentMediaItem === item } ?: 0L) / 1000
        return LastFm.Track(artist, title, meta.albumTitle?.toString(), seconds.toInt().takeIf { it > 0 })
    }

    private fun listenedNow() = listenedMs + if (playingSince > 0) SystemClock.elapsedRealtime() - playingSince else 0

    /** Guarda la escucha (una vez por canción) con su género y mood. */
    private fun recordListening(
        item: MediaItem,
        seconds: Int,
    ) {
        val ts = System.currentTimeMillis() / 1000
        recordedTs = ts
        val meta = item.mediaMetadata
        val known = NowPlayingInfo.mood.value?.takeIf { it.first == item.mediaId }?.second
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val mood = known ?: Genres.lookup(applicationContext, meta.artist?.toString().orEmpty(), meta.title?.toString().orEmpty())
            History.record(
                applicationContext,
                Play(
                    ts = ts,
                    id = item.mediaId,
                    title = meta.title?.toString().orEmpty(),
                    artist = meta.artist?.toString().orEmpty(),
                    genre = mood.genre,
                    moods = mood.moods,
                    seconds = seconds,
                    art = meta.artworkUri?.toString(),
                ),
            )
        }
    }

    /** Al dejar la canción: guarda la escucha si pasó de 30 s, o actualiza sus segundos si ya estaba guardada. */
    private fun finishListening() {
        val item = listening ?: return
        val listened = listenedNow()
        playingSince = 0
        listening = null
        listenJob?.cancel()
        val seconds = (listened / 1000).toInt()
        val ts = recordedTs
        when {
            ts != null -> CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { History.updateSeconds(applicationContext, ts, item.mediaId, seconds) }
            listened >= MIN_LISTEN_MS -> recordListening(item, seconds)
        }
    }

    /**
     * PAREJO: todas las canciones a un volumen parecido con el dato de volumen de YouTube.
     * Las fuertes se bajan (volumen del reproductor); las bajitas se suben (LoudnessEnhancer, máx. +6 dB).
     */
    private fun applyEven() {
        val id = player.currentMediaItem?.mediaId
        val db = if (Settings.even.value && id != null) resolver.loudness[id] else null
        val gainDb = (-(db ?: 0.0)).coerceIn(-20.0, MAX_BOOST_DB)
        evenVolume = if (gainDb < 0) Math.pow(10.0, gainDb / 20).toFloat() else 1f
        player.volume = evenVolume * fadeFactor
        Timber.tag(TAG).d("Parejo %s: volumen YouTube %s dB → ganancia %.1f dB", if (Settings.even.value) "on" else "off", db, gainDb)
        enhancer?.runCatching {
            setTargetGain(if (gainDb > 0) (gainDb * 100).toInt() else 0)
            enabled = gainDb > 0
        }
    }

    private fun saveResume() {
        if (player.mediaItemCount == 0) return
        QueueHistory.saveResume(
            (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toRecentSong() },
            player.currentMediaItemIndex,
            player.currentPosition,
        )
    }

    /** ▶ del widget con la cola vacía: lo último que sonaba, desde donde iba. */
    fun resumeLast() {
        val (songs, index, position) = QueueHistory.resume() ?: return
        player.setMediaItems(songs.map { it.toMediaItem().withPlayableUri() }, index, position)
        player.prepare()
        player.play()
    }

    /** ¿Se puede dar ♡ a lo que suena? Solo canciones de YouTube con sesión (como en Sonando). */
    private fun likeableId(): String? {
        val id = player.currentMediaItem?.mediaId ?: return null
        if (id.startsWith("content://") || AuthStore.account.value == null) return null
        return id
    }

    /** ♡ desde la notificación o el widget: marca o quita en tu cuenta (la canción que suena). */
    fun toggleLike() {
        val id = likeableId() ?: return
        val meta = player.currentMediaItem?.mediaMetadata
        scope.launch { Likes.toggle(id, meta?.title?.toString(), meta?.artist?.toString()) }
    }

    /** Notificación opción B: ⤮ a un lado y ♡ al otro de ◀◀ ❚❚ ▶▶. */
    private fun mediaButtons(): List<CommandButton> {
        if (!::player.isInitialized) return emptyList()
        val shuffle =
            CommandButton
                .Builder(if (player.shuffleModeEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
                .setDisplayName(if (player.shuffleModeEnabled) "Aleatorio: sí" else "Aleatorio: no")
                .setSessionCommand(CMD_SHUFFLE)
                .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build()
        val id = likeableId() ?: return listOf(shuffle)
        val liked = id in Likes.ids.value
        val like =
            CommandButton
                .Builder(if (liked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(if (liked) "Quitar de me gusta" else "Me gusta")
                .setSessionCommand(CMD_LIKE)
                .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
                .build()
        return listOf(shuffle, like)
    }

    private fun refreshControls() {
        if (!::player.isInitialized) return
        session?.setMediaButtonPreferences(mediaButtons())
        updateWidget()
    }

    /** Widget: título, artista, ▶/❚❚ y la carátula en chico. */
    private var widgetArtUrl: String? = null
    private var widgetArt: Bitmap? = null
    private var widgetJob: Job? = null

    private fun updateWidget() {
        if (!::player.isInitialized) return
        val item = player.currentMediaItem
        val meta = item?.mediaMetadata
        val mood = NowPlayingInfo.mood.value?.takeIf { it.first == item?.mediaId }?.second
        val nextIndex = player.nextMediaItemIndex
        val next = if (nextIndex == C.INDEX_UNSET) null else player.getMediaItemAt(nextIndex).mediaMetadata
        val state =
            LofiWidget.State(
                title = meta?.title?.toString(),
                artist = meta?.artist?.toString(),
                playing = player.isPlaying,
                genre = mood?.genre?.takeIf { it != Genres.UNKNOWN },
                mood = mood?.moods?.firstOrNull(),
                next = next?.let { listOfNotNull(it.title, it.artist).joinToString(" · ") },
                liked = likeableId()?.let { it in Likes.ids.value },
                shuffle = player.shuffleModeEnabled,
                positionMs = player.currentPosition.coerceAtLeast(0),
                durationMs =
                    player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                        ?: (meta?.extras?.getInt(EXTRA_DURATION)?.takeIf { it > 0 }?.times(1000L) ?: 0L),
            )
        val url = meta?.artworkUri?.toString()
        if (url == widgetArtUrl && widgetArt != null) return LofiWidget.update(this, state, widgetArt)
        widgetJob?.cancel()
        widgetJob =
            scope.launch {
                val art =
                    url?.let {
                        runCatching {
                            val request = ImageRequest.Builder(this@PlaybackService).data(it).size(320).allowHardware(false).build() // el widget no acepta bitmaps de hardware
                            SingletonImageLoader.get(this@PlaybackService).execute(request).image?.toBitmap()
                        }.getOrNull()
                    } ?: CtosArt.bitmap(this@PlaybackService, 240) // sin carátula: la ctOS
                widgetArtUrl = url
                widgetArt = art
                LofiWidget.update(this@PlaybackService, state, art)
            }
    }

    /** DORMIR: cuenta los minutos o pausa al final de la canción. */
    private var sleepJob: Job? = null

    private fun onSleepMode(mode: SleepTimer.Mode) {
        sleepJob?.cancel()
        player.pauseAtEndOfMediaItems = mode == SleepTimer.Mode.EndOfSong
        if (mode is SleepTimer.Mode.Minutes) {
            sleepJob =
                scope.launch {
                    delay((mode.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0))
                    player.pause()
                    SleepTimer.off()
                }
        }
    }

    /**
     * Deja lista la siguiente canción mientras suena la actual: su URL (token de BotGuard + firma)
     * y, con wifi, su primer MB en la caché de audio. Así ▶▶ o el cambio solo empiezan casi al instante.
     */
    private fun prefetchNext() {
        if (!player.isPlaying) return
        val ids =
            upcomingIndices(PREFETCH_AHEAD)
                .map { player.getMediaItemAt(it).mediaId }
                .filter { !it.startsWith("content://") && Downloads.uriFor(it) == null }
        if (ids.isEmpty()) return
        if (ids == prefetchedIds && prefetchJob?.isActive == true) return
        prefetchJob?.cancel()
        prefetchedIds = ids
        prefetchJob =
            scope.launch(Dispatchers.IO) {
                delay(PREFETCH_DELAY_MS) // que la actual tome primero la red
                ids.forEach { resolver.prefetch(it) }
                // La siguiente inmediata: su primer MB en la caché de audio (solo con wifi)
                val id = ids.first()
                val connectivity = getSystemService(ConnectivityManager::class.java)
                if (connectivity?.isActiveNetworkMetered != false || DataSaver.active) return@launch
                val writer =
                    CacheWriter(
                        cachedFactory.createDataSource(),
                        DataSpec.Builder().setUri(youtubeUri(id)).setKey(id).setLength(PRECACHE_BYTES).build(),
                        null,
                        null,
                    )
                try {
                    runInterruptible { writer.cache() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).d("No se pudo adelantar el audio de %s: %s", id, e.message)
                }
            }
    }

    /** Orden aleatorio nuevo que empieza por la que suena (ver [UpcomingShuffleOrder]). */
    private fun resetShuffleOrder() {
        shuffleAnchor = player.currentMediaItemIndex
        val order = UpcomingShuffleOrder.startingAt(player.currentMediaItemIndex, player.mediaItemCount, { shuffleAnchor })
        player.setShuffleOrder(order)
        Timber.tag(TAG).d("Orden aleatorio nuevo desde %d (%d canciones): siguiente %d", player.currentMediaItemIndex, player.mediaItemCount, player.nextMediaItemIndex)
    }

    /** Las siguientes [count] canciones en el orden en que van a sonar (con aleatorio, el de aleatorio). */
    private fun upcomingIndices(count: Int): List<Int> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val result = mutableListOf<Int>()
        var index = player.currentMediaItemIndex
        // Con «repetir todo» la cola da la vuelta; con «repetir una» la siguiente es la misma (no se adelanta)
        val repeat = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        while (result.size < count) {
            index = timeline.getNextWindowIndex(index, repeat, player.shuffleModeEnabled)
            if (index == C.INDEX_UNSET || index == player.currentMediaItemIndex || index in result) break
            result += index
        }
        return result
    }

    private fun maybeExtendWithRadio() {
        val count = player.mediaItemCount
        if (count == 0 || radioJob?.isActive == true) return
        // Cuántas faltan en el orden real (con aleatorio no es el de la lista)
        if (upcomingIndices(RADIO_LOOKAHEAD + 1).size > RADIO_LOOKAHEAD) return
        val lastId = player.getMediaItemAt(count - 1).mediaId
        if (lastId.startsWith("content://")) return
        radioJob =
            scope.launch {
                val seed = radioSeed ?: lastId
                val endpoint = WatchEndpoint(videoId = seed)
                val result = YouTube.next(endpoint, radioContinuation.takeIf { radioSeed != null }).getOrNull() ?: return@launch
                radioSeed = seed
                radioContinuation = result.continuation
                if (result.continuation == null) radioSeed = null // la siguiente vuelta siembra con la última canción
                val queued = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toMutableSet()
                val songs = result.items.filter { it.id !in queued }.distinctBy { it.id }
                // Lo de artistas conocidos entra ya; lo demás conforme Last.fm confirma que no es un género bloqueado
                songs.withoutBlockedGenresInChunks(this@PlaybackService) { allowed ->
                    val fresh = allowed.filter { queued.add(it.id) }
                    Timber.tag(TAG).d("Radio: %d canciones nuevas", fresh.size)
                    if (fresh.isNotEmpty()) player.addMediaItems(fresh.map { it.toMediaItem().markedAsRadio() })
                }
            }
    }

    /**
     * El reproductor que ve la sesión (app, notificación, audífonos): antes de saltar a otra
     * canción deja que la que suena se apague en 1 s (fundido corto al saltar).
     */
    private inner class SkipFadingPlayer(
        player: Player,
    ) : ForwardingPlayer(player) {
        override fun seekToNext() {
            crossfader.beforeSkip()
            super.seekToNext()
        }

        override fun seekToNextMediaItem() {
            crossfader.beforeSkip()
            super.seekToNextMediaItem()
        }

        override fun seekToPrevious() {
            crossfader.beforeSkip()
            super.seekToPrevious()
        }

        override fun seekToPreviousMediaItem() {
            crossfader.beforeSkip()
            super.seekToPreviousMediaItem()
        }

        override fun seekTo(
            mediaItemIndex: Int,
            positionMs: Long,
        ) {
            if (mediaItemIndex != currentMediaItemIndex) crossfader.beforeSkip()
            super.seekTo(mediaItemIndex, positionMs)
        }

        override fun setMediaItems(
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ) {
            crossfader.beforeSkip()
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }
    }

    companion object {
        /** El reproductor mientras el servicio corre (para el widget y la ventana MINI). */
        var player: ExoPlayer? = null
            private set

        /** El servicio en marcha (el ♡ del widget lo usa). */
        var instance: PlaybackService? = null
            private set

        /** Avisos para la pantalla («no se pudo reproducir…»). */
        val notices = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)

        const val ACTION_LIKE = "com.kendo.lofi.session.LIKE"
        const val ACTION_SHUFFLE = "com.kendo.lofi.session.SHUFFLE"
        private val CMD_LIKE = SessionCommand(ACTION_LIKE, Bundle.EMPTY)
        private val CMD_SHUFFLE = SessionCommand(ACTION_SHUFFLE, Bundle.EMPTY)

        private const val TAG = "PlaybackService"
        const val CHUNK_LENGTH = 8 * 1024 * 1024L
        const val RADIO_LOOKAHEAD = 2
        const val MAX_FORBIDDEN_RETRIES = 3
        const val MAX_FAILED_IN_A_ROW = 3
        const val MIN_LISTEN_MS = 30_000L
        const val AUDIO_CACHE_BYTES = 300L * 1024 * 1024
        const val MAX_BOOST_DB = 6.0
        const val PREFETCH_DELAY_MS = 3_000L
        const val PREFETCH_AHEAD = 2
        const val PRECACHE_BYTES = 1024 * 1024L
    }
}

/**
 * No se pudo obtener la URL por algo que reintentar igual no arregla (YouTube la rechazó, la canción no
 * existe, falta sesión): falla al momento y [PlaybackService] decide (otro intento escalonado o la siguiente).
 * Los errores de red sí se reintentan.
 */
internal fun isFinalResolveFailure(error: Throwable?): Boolean {
    var cause = error
    while (cause != null) {
        if (cause is LoginRequiredException) return true
        if (cause is moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException) {
            return cause.kind != moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind.NETWORK &&
                cause.kind != moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind.TIMEOUT
        }
        cause = cause.cause
    }
    return false
}

/**
 * El servidor de audio rechazó la URL (403 casi siempre; a ratos 401, 407 o 410): se arregla con tokens y
 * URL nuevos, no reintentando la misma ni saltando a la siguiente canción.
 */
internal fun isRejectedUrl(error: Throwable?): Boolean =
    (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode in setOf(401, 403, 407, 410)

/**
 * La canción entera al buffer (una canción son ~4 MB): antes se bajaban solo 50 s por delante, la conexión quedaba
 * quieta, YouTube la cerraba y a media canción había que volver a pedir (a veces con un 403 y una pausa). Al
 * terminar de bajar la actual, ExoPlayer sigue con la siguiente, así el cambio no espera a la red.
 */
internal fun wholeSongLoadControl(): androidx.media3.exoplayer.LoadControl =
    androidx.media3.exoplayer.DefaultLoadControl
        .Builder()
        .setBufferDurationsMs(
            // mínimo, máximo, para empezar, para seguir tras quedarse sin audio
            10 * 60_000,
            15 * 60_000,
            1_500,
            3_000,
        ).setTargetBufferBytes(48 * 1024 * 1024)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()
