/*
 * Basado en ArchiveTune (2026): YTPlayerUtils.ensureYoutubeiPoTokensForPlayback,
 * YoutubeiStreamRepository y ResolveAudioStreamUseCase.
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package com.kendo.lofi.playback

import android.content.Context
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.potoken.BotGuardTokenGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.innertube.NewPipeUtils
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiAudioQuality
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiFailureKind
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiNetworkConfiguration
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiResolutionPriority
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiResolvedStream
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiResolver
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiStreamRequest
import com.kendo.lofi.potoken.PoTokenResult
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/** La sesión de YouTube falta o venció: hay que iniciar sesión otra vez. */
class LoginRequiredException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Convierte un videoId en la URL del audio: token de BotGuard (WebView) + youtubei.js en QuickJS,
 * que descifra la firma y el parámetro `n`. Guarda las URLs hasta poco antes de que venzan.
 */
class AudioResolver private constructor(context: Context) {
    companion object {
        @Volatile
        private var instance: AudioResolver? = null

        /** Uno por proceso: el reproductor y las descargas comparten el motor (QuickJS + BotGuard). */
        fun get(context: Context): AudioResolver =
            instance ?: synchronized(this) { instance ?: AudioResolver(context.applicationContext).also { instance = it } }

        private const val TAG = "AudioResolver"
        private const val EXPIRY_MARGIN_MS = 60_000L
        private const val MAX_CACHE = 64
        private const val PROBE_TIMEOUT_SECONDS = 10L
        private const val MAX_TOKEN_GENERATORS = 2
        private const val FALLBACK_CLIENT = "VISIONOS"
        private const val NORMAL_RETRY_MS = 10 * 60_000L
        private const val KEY_PREFERRED = "preferred_engine"
        private const val KEY_CONTROL = "control_video"

        // Canción de control de la prueba diaria si el usuario aún no reprodujo nada (una de su música)
        private const val DEFAULT_CONTROL = "GeowgcUdtwo"
        private const val CHECK_TIMEOUT_MS = 90_000L
        private const val LOW_BITRATE_KBPS = 70
    }

    /** Los motores del audio, en el orden en que se prueban si el preferido falla. */
    enum class Engine(val label: String) {
        NORMAL("normal (youtubei.js + tokens PO)"),
        NEWPIPE("NewPipe"),
        VISIONOS("respaldo visionOS"),
    }

    private val resolver =
        YoutubeiResolver(
            context = context,
            diagnostics = { Timber.tag(TAG).d(it) },
        ) {
            YoutubeiNetworkConfiguration(
                proxy = YouTube.proxy,
                proxyUsername = YouTube.proxyUsername,
                proxyPassword = YouTube.proxyPassword,
                dns = YouTube.dns,
            )
        }
    private val cache = ConcurrentHashMap<String, YoutubeiResolvedStream>()

    // Resoluciones en curso: el reproductor y el adelanto comparten la misma si piden la misma canción
    private val pending = ConcurrentHashMap<String, Deferred<YoutubeiResolvedStream>>()
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Volumen de cada canción según YouTube (dB respecto a su referencia), para PAREJO. */
    val loudness = ConcurrentHashMap<String, Double>()
    private val visitorMutex = Mutex()
    private var sessionFingerprint: String? = null

    private val prefs = context.getSharedPreferences("audio_resolver", Context.MODE_PRIVATE)

    /**
     * El motor que funcionó la última vez: lo que pide el usuario va primero a ese, y si falla se prueban los
     * demás en orden ([Engine]); el primero que funcione queda como preferido (se recuerda entre aperturas).
     * Así el usuario no espera a que falle un motor roto en cada canción.
     */
    @Volatile
    var preferred: Engine = prefs.getString(KEY_PREFERRED, null)?.let { runCatching { Engine.valueOf(it) }.getOrNull() } ?: Engine.NORMAL
        private set(value) {
            if (field == value) return
            field = value
            prefs.edit().putString(KEY_PREFERRED, value.name).apply()
        }

    /** Cuándo el adelanto puede volver a probar el modo normal (no gastar tokens en cada canción). */
    @Volatile
    private var normalRetryAt = if (preferred != Engine.NORMAL) System.currentTimeMillis() + NORMAL_RETRY_MS else 0L

    /** Canción para la prueba diaria de motores: la última que el usuario reprodujo bien. */
    val controlVideoId: String get() = prefs.getString(KEY_CONTROL, null) ?: DEFAULT_CONTROL

    /** Con qué motor salió la URL de cada canción (para saber a cuál culpar si da 403). */
    private val engineOf = ConcurrentHashMap<String, Engine>()

    /** Con qué token (y de qué generador) salió la URL de cada canción, para avisar si da 403. */
    private val tokenOf = ConcurrentHashMap<String, VerifiedGvsStream>()

    private val probeClient by lazy {
        OkHttpClient
            .Builder()
            .proxy(YouTube.streamOkHttpProxy)
            .dns(YouTube.dns)
            .callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    private val verifier =
        GvsPoTokenVerifier(
            maxMinterAttempts = MAX_TOKEN_GENERATORS,
            replaceMinter = BotGuardTokenGenerator::discardMinter,
            probeStatus = ::probeStatus,
        )

    /** URL del audio; con [itag] se pide ese formato (140 = AAC .m4a, para descargas). */
    suspend fun resolve(
        videoId: String,
        itag: Int? = null,
    ): YoutubeiResolvedStream {
        dropStaleSession()
        if (itag != null) return resolveNow(videoId, itag, YoutubeiResolutionPriority.FOREGROUND)
        cache[videoId]?.takeIf { it.isFresh() }?.let { return it }
        // Lo que pide el usuario va primero: los adelantos de otras canciones se cancelan (ocupan el motor)
        cancelBackgroundExcept(videoId)
        backgroundIds.remove(videoId) // si ya se adelantaba, ahora es del usuario: nadie la cancela
        // Si la siguiente ya se estaba resolviendo por adelantado, se espera esa en vez de empezar otra
        return inFlight(videoId, YoutubeiResolutionPriority.FOREGROUND).await()
    }

    /**
     * Resuelve por adelantado (la siguiente de la cola) para que empiece sin esperar.
     * Los errores se ignoran: al reproducirla se vuelve a intentar y ahí sí se muestran.
     */
    suspend fun prefetch(videoId: String) {
        if (cache[videoId]?.isFresh() == true) return
        runCatching {
            dropStaleSession()
            inFlight(videoId, YoutubeiResolutionPriority.BACKGROUND).await()
        }.onSuccess { Timber.tag(TAG).d("Lista por adelantado: %s", videoId) }
            .onFailure { if (it is CancellationException) throw it else Timber.tag(TAG).d("No se pudo adelantar %s: %s", videoId, it.message) }
    }

    /**
     * Al abrir la app: arranca QuickJS (youtubei.js) y el WebView de BotGuard, que la primera
     * vez tardan varios segundos; así el primer ▶ no los espera.
     */
    suspend fun warmUp() {
        runCatching { resolver.preWarm() }.onFailure { Timber.tag(TAG).d("QuickJS no calentó: %s", it.message) }
        // Con otro motor en uso, BotGuard no hace falta para lo que pide el usuario
        if (preferred != Engine.NORMAL) return
        val binding = YouTube.currentPlaybackAuthState().contentBinding() ?: return
        BotGuardTokenGenerator.preWarm(binding)
    }

    /** Adelantos en curso (se pueden cancelar si el usuario pide otra canción). */
    private val backgroundIds = ConcurrentHashMap.newKeySet<String>()

    private fun cancelBackgroundExcept(videoId: String) {
        backgroundIds.filter { it != videoId }.forEach { id ->
            pending[id]?.let { job ->
                if (pending.remove(id, job)) {
                    Timber.tag(TAG).d("Adelanto de %s cancelado: el usuario pidió otra", id)
                    job.cancel()
                }
            }
            backgroundIds.remove(id)
        }
    }

    private fun inFlight(
        videoId: String,
        priority: YoutubeiResolutionPriority,
    ): Deferred<YoutubeiResolvedStream> =
        pending.computeIfAbsent(videoId) {
            if (priority == YoutubeiResolutionPriority.BACKGROUND) backgroundIds.add(videoId) else backgroundIds.remove(videoId)
            lateinit var job: Deferred<YoutubeiResolvedStream>
            job =
                backgroundScope.async(start = CoroutineStart.LAZY) {
                    val stream =
                        try {
                            Result.success(resolveNow(videoId, null, priority))
                        } catch (e: CancellationException) {
                            pending.remove(videoId, job)
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        } finally {
                            backgroundIds.remove(videoId)
                        }
                    // Si mientras tanto se descartó (403, cambio de sesión), su URL no se guarda
                    if (pending.remove(videoId, job)) stream.onSuccess { cache[videoId] = it }
                    stream.getOrThrow()
                }
            job.also { it.start() }
        }

    private suspend fun resolveNow(
        videoId: String,
        itag: Int?,
        priority: YoutubeiResolutionPriority,
    ): YoutubeiResolvedStream {
        val first = preferred
        // El adelanto vuelve a probar el normal de vez en cuando (es el de mejor calidad y el más completo)
        val retryNormal =
            first != Engine.NORMAL && priority == YoutubeiResolutionPriority.BACKGROUND && System.currentTimeMillis() >= normalRetryAt
        if (retryNormal) normalRetryAt = System.currentTimeMillis() + NORMAL_RETRY_MS
        val head = if (retryNormal) Engine.NORMAL else first
        // Después del preferido, los demás según cómo les fue últimamente (empate: el orden de [Engine])
        val order = listOf(head) + Engine.entries.filter { it != head }.sortedByDescending { EngineHealth[it].score }
        val failures = mutableListOf<Pair<Engine, Exception>>()
        for (engine in order) {
            try {
                val stream =
                    when (engine) {
                        Engine.NORMAL -> resolveNormal(videoId, itag, priority)
                        Engine.NEWPIPE -> resolveNewPipe(videoId, itag)
                        Engine.VISIONOS -> resolveFallback(videoId, itag, priority)
                    }
                engineOf[videoId] = engine
                if (engine != Engine.NORMAL) tokenOf.remove(videoId)
                EngineHealth.recordOk(engine)
                if (priority == YoutubeiResolutionPriority.FOREGROUND && itag == null) prefs.edit().putString(KEY_CONTROL, videoId).apply()
                Timber.tag(TAG).i(
                    "Audio de %s con %s%s",
                    videoId,
                    engine.label,
                    if (failures.isEmpty()) "" else " (fallaron antes: ${failures.joinToString { it.first.label }})",
                )
                if (engine != preferred) {
                    Timber.tag(TAG).i("Motor %s funcionó para %s: queda como principal (antes %s)", engine.label, videoId, preferred.label)
                    preferred = engine
                }
                return stream
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Motor %s falló para %s", engine.label, videoId)
                EngineHealth.recordFail(engine, e)
                failures += engine to e
            }
        }
        // Ninguno sirvió: se muestra el error del normal si se probó (p. ej. «inicia sesión», que la pantalla sabe mostrar)
        val main = (failures.firstOrNull { it.first == Engine.NORMAL } ?: failures.first()).second
        failures.forEach { (_, e) -> if (e !== main) main.addSuppressed(e) }
        Timber.tag(TAG).e("Ningún motor pudo dar el audio de %s", videoId)
        throw main
    }

    /**
     * Prueba diaria: resuelve [videoId] con cada motor por separado (revisando 1 byte, sin reproducir ni tocar la
     * caché ni el motor preferido). Regresa el error de cada motor, o null si sirvió.
     */
    suspend fun checkEngines(videoId: String): Map<Engine, Exception?> =
        Engine.entries.associateWith { engine ->
            try {
                kotlinx.coroutines.withTimeout(CHECK_TIMEOUT_MS) {
                    when (engine) {
                        Engine.NORMAL -> resolveNormal(videoId, null, YoutubeiResolutionPriority.BACKGROUND)
                        Engine.NEWPIPE -> resolveNewPipe(videoId, null)
                        Engine.VISIONOS -> resolveFallback(videoId, null, YoutubeiResolutionPriority.BACKGROUND)
                    }
                }
                null
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                IOException("Tardó más de ${CHECK_TIMEOUT_MS / 1000} s", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
        }

    /** NewPipeExtractor: su propio visitorData y cliente, sin youtubei.js ni BotGuard. Se revisa con 1 byte. */
    private suspend fun resolveNewPipe(
        videoId: String,
        itag: Int?,
    ): YoutubeiResolvedStream {
        val started = android.os.SystemClock.elapsedRealtime()
        val audio = runInterruptible(Dispatchers.IO) { NewPipeUtils.resolveAudio(videoId, itag, low = DataSaver.active) }
        val url = audio.url.toHttpUrlOrNull() ?: throw IOException("NewPipe dio una URL inválida")
        val headers = emptyMap<String, String>()
        val range = if (audio.contentLength > 1L) (audio.contentLength - 1).let { it..it } else 0L..0L
        val status = probeStatus(url, range, headers)
        if (status == GvsPoTokenVerifier.HTTP_FORBIDDEN) {
            throw YoutubeiException(YoutubeiFailureKind.HTTP, "YouTube rechazó el audio de NewPipe", httpStatus = 403)
        }
        Timber.tag(TAG).d(
            "NewPipe para %s: itag %d %s, cliente %s (%d ms)",
            videoId,
            audio.itag,
            audio.codecs,
            url.queryParameter("c") ?: "?",
            android.os.SystemClock.elapsedRealtime() - started,
        )
        val expires = url.queryParameter("expire")?.toLongOrNull()?.times(1000) ?: (System.currentTimeMillis() + 5 * 60 * 60_000L)
        return YoutubeiResolvedStream(
            url = audio.url,
            requestHeaders = headers,
            formatId = audio.itag,
            mimeType = audio.mimeType,
            codecs = audio.codecs,
            bitrate = audio.bitrate,
            sampleRate = audio.sampleRate,
            contentLength = audio.contentLength,
            expiresAtMs = expires,
            runtimeVersion = "newpipe",
            title = audio.title,
            durationSeconds = audio.durationSeconds?.toInt(),
            thumbnailUrl = null,
            loudnessDb = null,
            perceptualLoudnessDb = null,
            playbackTrackingUrl = null,
        )
    }

    private suspend fun resolveNormal(
        videoId: String,
        itag: Int?,
        priority: YoutubeiResolutionPriority,
    ): YoutubeiResolvedStream {
        val auth = ensurePoTokens(videoId, YouTube.currentPlaybackAuthState()).first
        // Si youtubei.js cambia la canción por la misma de otro álbum, el token va para esa
        var streamMediaId = videoId
        val stream =
            try {
                resolver.resolve(
                    request = auth.toRequest(videoId).copy(pinnedItag = itag),
                    priority = priority,
                    videoPoTokenProvider = { replacementId ->
                        streamMediaId = replacementId
                        ensurePoTokens(replacementId, auth).first.poTokenGvs
                    },
                )
            } catch (e: YoutubeiException) {
                Timber.tag(TAG).w(e, "No se pudo resolver %s (%s)", videoId, e.kind)
                if (e.kind == YoutubeiFailureKind.LOGIN_REQUIRED || e.kind == YoutubeiFailureKind.PO_TOKEN || e.httpStatus == 401) {
                    throw LoginRequiredException(
                        if (auth.hasLoginCookie) "YouTube pide volver a iniciar sesión" else "Inicia sesión de YouTube para escuchar",
                        e,
                    )
                }
                throw e
            }
        val verified = verifyToken(videoId, streamMediaId, auth, stream)
        rememberLoudness(videoId, verified)
        return verified
    }

    /** Respaldo: visionOS sin sesión ni tokens (como yt-dlp). Se revisa con 1 byte antes de usarlo. */
    private suspend fun resolveFallback(
        videoId: String,
        itag: Int?,
        priority: YoutubeiResolutionPriority,
    ): YoutubeiResolvedStream {
        val request =
            YoutubeiStreamRequest(
                mediaId = videoId,
                quality = if (DataSaver.active) YoutubeiAudioQuality.LOW else YoutubeiAudioQuality.AUTO,
                networkMetered = false,
                authFingerprint = FALLBACK_CLIENT,
                pinnedItag = itag,
                language = YouTube.locale.hl,
                location = YouTube.locale.gl,
                timezone = TimeZone.getDefault().id,
                client = FALLBACK_CLIENT,
                // visitorData real (el de YouTube): con uno inventado, YouTube pide «confirma que no eres un bot»
                visitorData = YouTube.currentPlaybackAuthState().visitorData,
            )
        val stream = resolver.resolve(request = request, priority = priority)
        stream.url.toHttpUrlOrNull()?.let { url ->
            val range = if (stream.contentLength > 1L) (stream.contentLength - 1).let { it..it } else 0L..0L
            val visitor = if (request.visitorData.isNullOrBlank()) "sin visitorData" else "con visitorData de la app"
            if (probeStatus(url, range, stream.requestHeaders) == GvsPoTokenVerifier.HTTP_FORBIDDEN) {
                Timber.tag(TAG).w("visionOS: 403 en itag %d (%s, pot=%s)", stream.formatId, visitor, url.queryParameter("pot") != null)
                throw YoutubeiException(YoutubeiFailureKind.HTTP, "YouTube rechazó también el respaldo", httpStatus = 403)
            }
        }
        rememberLoudness(videoId, stream)
        Timber.tag(TAG).d("Respaldo %s para %s (itag %d)", FALLBACK_CLIENT, videoId, stream.formatId)
        return stream
    }

    private fun rememberLoudness(
        videoId: String,
        stream: YoutubeiResolvedStream,
    ) {
        (stream.loudnessDb ?: stream.perceptualLoudnessDb)?.let { loudness[videoId] = it }
        if (cache.size > MAX_CACHE) cache.entries.removeIf { !it.value.isFresh() }
    }

    /** Elige el token `pot` que YouTube acepta para esta URL (ver [GvsPoTokenVerifier]). */
    private suspend fun verifyToken(
        videoId: String,
        streamMediaId: String,
        auth: PlaybackAuthState,
        stream: YoutubeiResolvedStream,
    ): YoutubeiResolvedStream {
        val url = stream.url.toHttpUrlOrNull() ?: return stream
        if (url.queryParameter("pot").isNullOrBlank() || url.queryParameter("sabr") == "1") return stream
        val started = android.os.SystemClock.elapsedRealtime()
        val verified =
            verifier.verify(
                streamUrl = url,
                contentLength = stream.contentLength,
                mint = {
                    val tokens = ensurePoTokens(streamMediaId, auth).second
                    MintedGvsPoTokens(tokens.playerToken, tokens.sessionToken, tokens.minterGeneration)
                },
                requestHeaders = stream.requestHeaders,
            )
        tokenOf[videoId] = verified
        Timber.tag(TAG).d(
            "Token %s de generador %d para %s (%d ms)",
            verified.binding,
            verified.minterGeneration,
            videoId,
            android.os.SystemClock.elapsedRealtime() - started,
        )
        return stream.copy(url = verified.url.toString())
    }

    /** Pide 1 byte del audio; regresa el código HTTP o null si no hubo respuesta. */
    private suspend fun probeStatus(
        url: HttpUrl,
        byteRange: LongRange,
        headers: Map<String, String>,
    ): Int? {
        val request =
            Request
                .Builder()
                .url(url)
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .header("Range", "bytes=${byteRange.first}-${byteRange.last}")
                .build()
        val call = probeClient.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) {
                        Timber.tag(TAG).d("Revisión del token sin respuesta: %s", e.javaClass.simpleName)
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val code = response.use { it.code }
                        Timber.tag(TAG).d("Revisión del token: %d", code)
                        if (cont.isActive) cont.resume(code)
                    }
                },
            )
        }
    }

    /**
     * Al iniciar o cerrar sesión, youtubei.js y BotGuard conservan la sesión anterior
     * (anónima) y el audio da 403: se tiran sus sesiones, tokens y URLs.
     */
    private suspend fun dropStaleSession() {
        val current = YouTube.currentPlaybackAuthState().streamCacheFingerprint
        val previous = sessionFingerprint
        sessionFingerprint = current
        if (previous == null || previous == current) return
        Timber.tag(TAG).i("Cambió la sesión de YouTube: se reinician sesiones y tokens")
        cache.clear()
        pending.clear()
        tokenOf.clear()
        engineOf.clear()
        resolver.invalidateSessions()
        BotGuardTokenGenerator.invalidateAll()
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
        pending.remove(videoId)
        tokenOf.remove(videoId)
        engineOf.remove(videoId)
    }

    /**
     * El servidor de audio rechazó la URL (403) de [videoId]. De menos a más costoso según [attempt]:
     * 1 = otra URL (y otra revisión del token), 2 = además una sesión nueva de youtubei.js,
     * 3 = además un generador de tokens nuevo (el WebView de BotGuard, lo más lento).
     */
    suspend fun refreshAfterForbidden(
        videoId: String,
        attempt: Int = 1,
    ) {
        cache.remove(videoId)
        pending.remove(videoId)
        tokenOf.remove(videoId)?.let { verifier.reportRejected(it.minterGeneration, it.binding) }
        val engine = engineOf.remove(videoId) ?: preferred
        // Ese motor dio 403 al reproducir dos veces: la siguiente vez se empieza por el que sigue
        if (attempt >= 2 && engine == preferred) {
            val next = Engine.entries[(engine.ordinal + 1) % Engine.entries.size]
            Timber.tag(TAG).w("403 al reproducir con %s: se pasa a %s", engine.label, next.label)
            preferred = next
            if (engine == Engine.NORMAL) normalRetryAt = System.currentTimeMillis() + NORMAL_RETRY_MS
        }
        if (attempt >= 2) resolver.invalidateSessions()
        if (attempt >= 3 && engine == Engine.NORMAL) BotGuardTokenGenerator.invalidateAll()
    }

    fun trimMemory(level: Int) = resolver.trimMemory(level)

    private suspend fun ensurePoTokens(
        videoId: String,
        authState: PlaybackAuthState,
    ): Pair<PlaybackAuthState, PoTokenResult> {
        // Sin sesión hace falta visitorData para atar el token
        val withVisitor =
            if (!authState.hasLoginCookie && authState.visitorData.isNullOrBlank()) {
                visitorMutex.withLock {
                    val visitorData =
                        YouTube.currentPlaybackAuthState().visitorData?.takeIf(String::isNotBlank)
                            ?: YouTube.visitorData().getOrThrow().trim().takeIf(String::isNotBlank)
                            ?: throw IOException("YouTube no dio visitorData")
                    YouTube.visitorData = visitorData
                    AuthStore.saveVisitorData(visitorData)
                    authState.copy(visitorData = visitorData).normalized()
                }
            } else {
                authState
            }
        val binding =
            withVisitor.contentBinding()
                ?: throw LoginRequiredException("Falta el dataSyncId de la sesión; vuelve a iniciar sesión")
        val token = BotGuardTokenGenerator.mintRequiredToken(videoId = videoId, sessionId = binding)
        return withVisitor
            .copy(
                poTokenGvs = token.playerToken,
                poTokenGvsSession = token.sessionToken,
                poTokenGvsVideoId = videoId,
                webClientPoTokenEnabled = true,
            ).normalized() to token
    }

    private fun PlaybackAuthState.contentBinding(): String? {
        if (!hasLoginCookie) return visitorData?.trim()?.takeIf(String::isNotBlank)
        val id = dataSyncId?.trim()?.takeIf(String::isNotBlank) ?: return sessionId
        return if ("||" in id) id else "$id||"
    }

    private fun PlaybackAuthState.toRequest(videoId: String) =
        YoutubeiStreamRequest(
            mediaId = videoId,
            // Ahorro de datos: el formato de ≤70 kbps (opus 249 / AAC 139); si no, el mejor
            quality = if (DataSaver.active) YoutubeiAudioQuality.LOW else YoutubeiAudioQuality.AUTO,
            networkMetered = false,
            authFingerprint = streamCacheFingerprint,
            cookie = cookie.takeIf { hasLoginCookie },
            visitorData = visitorData,
            dataSyncId = dataSyncId.takeIf { hasLoginCookie },
            sessionPoToken = poTokenGvsSession,
            videoPoToken = poTokenGvs?.takeIf { poTokenGvsVideoId == videoId },
            language = YouTube.locale.hl,
            location = YouTube.locale.gl,
            timezone = TimeZone.getDefault().id,
        )

    private fun YoutubeiResolvedStream.isFresh() = expiresAtMs > System.currentTimeMillis() + EXPIRY_MARGIN_MS

}
