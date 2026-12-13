package com.kendo.lofi.download

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.Titles
import com.kendo.lofi.playback.AudioResolver
import com.kendo.lofi.playback.LoginRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** YouTube rechazó la URL del audio (401/403/407/410): se piden tokens nuevos. */
private class RejectedUrlException(
    code: Int,
) : IOException("HTTP $code")

/** Se quitó de la cola mientras bajaba. */
private class StoppedException : IOException("cancelada")

/** Una canción para descargar. */
data class DownloadRequest(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val artworkUrl: String?,
    val durationSeconds: Int?,
)

/** Una canción ya descargada. */
data class Downloaded(
    val id: String,
    val title: String,
    val artist: String,
    val album: String?,
    val folder: String,
    val uri: String,
    val cover: String?,
    val durationSeconds: Int?,
    /** Para «recientes»: la primera de una lista (la más nueva de tus me gusta) es la más reciente. 0 = de antes de 2.0. */
    val added: Long = 0,
    /** Género de Last.fm al bajarla (null = sin clasificar o de antes). */
    val genre: String? = null,
)

/** A dónde va una descarga: un volumen (memoria o SD) y la carpeta dentro de Música/ ("Lofi/Canciones"). */
data class DownloadTarget(
    val volume: String,
    val path: String,
) {
    val volumeLabel get() = if (volume == "external_primary") "memoria" else "SD"

    /** "SD · Música/Lofi/Canciones" */
    val label get() = "$volumeLabel · Música/$path"

    /** La carpeta de la descarga (la última parte), para agruparlas en Descargas. */
    val folder get() = path.substringAfterLast('/')

    fun encode() = "$volume|$path"

    companion object {
        fun decode(text: String) = text.split('|', limit = 2).takeIf { it.size == 2 }?.let { DownloadTarget(it[0], it[1]) }
    }
}

data class DownloadProgress(
    val title: String,
    val done: Int,
    val total: Int,
    val percent: Int,
)

/** En qué va una canción de la cola. */
enum class JobState {
    WAITING,
    RUNNING,

    /** «solo con wifi» y hay datos móviles, o no hay internet. */
    NETWORK,
    FAILED,
}

/** Una canción en la cola de descargas (también las que fallaron, para reintentarlas). */
data class DownloadJob(
    val request: DownloadRequest,
    val target: DownloadTarget,
    val stamp: Long,
    val state: JobState = JobState.WAITING,
    val error: String? = null,
    val attempts: Int = 0,
) {
    val id get() = request.id
}

/**
 * Descargas como en lofi de terminal: el audio (AAC .m4a) con carátula y etiquetas,
 * en Música/<carpeta elegida>/. Una a la vez; lo ya descargado se salta.
 *
 * La cola se guarda en el teléfono: si Android cierra la app, sigue donde iba al volver. Mientras
 * hay algo por bajar corre [DownloadService] (notificación con el avance), así no se corta al salir.
 * Un error de red se reintenta solo; lo que falla 3 veces queda en «con error» para reintentarlo.
 */
object Downloads {
    private const val INDEX = "downloads.json"
    private const val QUEUE = "downloads-queue.json"
    private const val AAC_ITAG = 140
    private const val AAC_HIGH_ITAG = 141
    private const val CHUNK = 8L * 1024 * 1024
    private const val MAX_REJECTED_RETRIES = 3
    private const val MAX_ATTEMPTS = 3
    private const val CHUNK_RETRIES = 3

    /** Arriba de esto no se etiqueta (el etiquetador carga el archivo entero en memoria). */
    private const val MAX_TAG_BYTES = 40L * 1024 * 1024

    private lateinit var appContext: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** «deshacer» o «quitar»: lo que aún no baja se salta y lo que ya bajó se borra. */
    private val cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** «cambiar» del aviso: otra carpeta para lo que aún no se guarda. */
    private val retargeted = java.util.concurrent.ConcurrentHashMap<String, DownloadTarget>()

    /** Terminadas (bien o con error) desde que la cola empezó; vuelve a 0 cuando se vacía. */
    private var finished = 0

    /** De esas, las que fallaron (para el aviso de «terminó»). */
    private var failedNow = 0

    private val mutableItems = MutableStateFlow<List<Downloaded>>(emptyList())
    val items: StateFlow<List<Downloaded>> = mutableItems.asStateFlow()
    private val mutableJobs = MutableStateFlow<List<DownloadJob>>(emptyList())

    /** La cola: en orden, la que baja primero; al final las que fallaron. */
    val jobs: StateFlow<List<DownloadJob>> = mutableJobs.asStateFlow()
    private val mutableProgress = MutableStateFlow<DownloadProgress?>(null)
    val progress: StateFlow<DownloadProgress?> = mutableProgress.asStateFlow()
    private val mutableQueued = MutableStateFlow<Set<String>>(emptySet())

    /** Ids que aún van a bajar (sin las que fallaron). */
    val queued: StateFlow<Set<String>> = mutableQueued.asStateFlow()

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        mutableItems.value = runCatching { decode(JSONArray(File(appContext.filesDir, INDEX).readText())) }.getOrDefault(emptyList())
        // Lo que bajaba cuando se cerró la app vuelve a esperar su turno
        val saved = runCatching { decodeJobs(JSONArray(File(appContext.filesDir, QUEUE).readText())) }.getOrDefault(emptyList())
        setJobs(saved.map { if (it.state == JobState.FAILED) it else it.copy(state = JobState.WAITING) })
        scope.launch { pruneMissing() }
        scope.launch { work() }
    }

    fun isDownloaded(id: String) = mutableItems.value.any { it.id == id }

    /** ¿Hay algo por bajar? (sin contar lo que falló) */
    val busy get() = mutableQueued.value.isNotEmpty()

    /** Al abrir la app: si quedó cola de antes, arranca el servicio para que siga al salir. */
    fun resume(context: Context) {
        if (busy) DownloadService.start(context)
    }

    /** Quita del índice las descargas cuyo archivo ya no está (borradas con otra app): se pueden volver a bajar. */
    private fun pruneMissing() {
        // Lo de una SD quitada no cuenta como borrado: se revisa solo lo que está puesto
        val mounted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.getExternalVolumeNames(appContext) else emptySet()
        val missing =
            mutableItems.value.filter { item ->
                runCatching {
                    val uri = item.uri.toUri()
                    if (uri.scheme == "content" && uri.pathSegments.firstOrNull() !in mounted) return@filter false
                    if (uri.scheme == "file") !File(uri.path!!).exists() else appContext.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null).use { it == null || it.count == 0 }
                }.getOrDefault(false)
            }
        if (missing.isEmpty()) return
        Timber.i("%d descargas ya no tienen archivo: se pueden volver a bajar", missing.size)
        save(mutableItems.value - missing.toSet())
    }

    /**
     * ¿Ya hay un archivo con ese nombre en Música/<carpeta de descargas>/… (en la memoria o en la SD)?
     * Pasa si la app se reinstaló y perdió su índice: así no se baja otra vez ni queda duplicado.
     */
    private fun findExisting(baseName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val names = listOf("$baseName.m4a", "$baseName.opus")
        MediaStore.getExternalVolumeNames(appContext).forEach { volume ->
            val collection = MediaStore.Audio.Media.getContentUri(volume)
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} IN (?, ?) AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
            // Las carpetas las elige la persona: se busca en toda Música/
            val args = arrayOf(names[0], names[1], "${Environment.DIRECTORY_MUSIC}/%")
            runCatching {
                appContext.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use { cursor ->
                    if (cursor.moveToFirst()) return ContentUris.withAppendedId(collection, cursor.getLong(0))
                }
            }
        }
        return null
    }

    /** URI del archivo si la canción está descargada (para reproducir sin internet). */
    fun uriFor(id: String): Uri? = mutableItems.value.firstOrNull { it.id == id }?.uri?.toUri()

    /**
     * Agrega canciones a la cola de descargas; devuelve los ids nuevos (lo ya bajado o en cola se salta;
     * lo que había fallado vuelve a intentarse). Bajan en el orden de la lista.
     */
    fun enqueue(
        requests: List<DownloadRequest>,
        target: DownloadTarget,
    ): List<String> {
        val inQueue = mutableQueued.value
        val fresh = requests.distinctBy { it.id }.filter { !isDownloaded(it.id) && it.id !in inQueue && !it.id.startsWith("content://") }
        if (fresh.isEmpty()) return emptyList()
        fresh.forEach { cancelled.remove(it.id) }
        val safe = target.copy(path = target.path.split('/').map(::safeName).joinToString("/"))
        Settings.rememberDownloadTarget(safe)
        // Un segundo menos por canción: en el teléfono quedan en el mismo orden que la lista (la primera arriba)
        val now = System.currentTimeMillis()
        val ids = fresh.map { it.id }.toSet()
        val added = fresh.mapIndexed { i, request -> DownloadJob(request, safe, stamp = now - i * 1000L) }
        updateJobs { jobs -> jobs.filterNot { it.id in ids } + added }
        DownloadService.start(appContext)
        wake.trySend(Unit)
        return fresh.map { it.id }
    }

    /** Vuelve a intentar las que fallaron ([ids] o todas). */
    fun retry(ids: Collection<String>? = null) {
        updateJobs { jobs ->
            val (again, rest) = jobs.partition { it.state == JobState.FAILED && (ids == null || it.id in ids) }
            rest + again.map { it.copy(state = JobState.WAITING, error = null, attempts = 0) }
        }
        DownloadService.start(appContext)
        wake.trySend(Unit)
    }

    /** Quita de la cola (la que está bajando se detiene). */
    fun remove(ids: Collection<String>) {
        cancelled.addAll(ids)
        updateJobs { jobs -> jobs.filterNot { it.id in ids && it.state != JobState.RUNNING } }
    }

    /** Quita de la lista las que fallaron. */
    fun clearFailed() = updateJobs { jobs -> jobs.filterNot { it.state == JobState.FAILED } }

    /** «deshacer»: lo que falta no baja y lo ya guardado de estas se borra. */
    fun undo(ids: Collection<String>) {
        remove(ids)
        mutableItems.value.filter { it.id in ids }.forEach(::delete)
    }

    /** «cambiar»: estas van a otra carpeta; las ya guardadas se mueven ahí. */
    fun move(
        ids: Collection<String>,
        target: DownloadTarget,
    ) {
        Settings.rememberDownloadTarget(target)
        ids.forEach { retargeted[it] = target }
        updateJobs { jobs -> jobs.map { if (it.id in ids && it.state != JobState.RUNNING) it.copy(target = target) else it } }
        val done = mutableItems.value.filter { it.id in ids }
        if (done.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        scope.launch {
            val moved =
                done.associate { item ->
                    item.id to
                        runCatching {
                            val values = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/${target.path}/") }
                            appContext.contentResolver.update(item.uri.toUri(), values, null, null) > 0
                        }.getOrDefault(false)
                }
            moved.keys.forEach { retargeted.remove(it) }
            save(mutableItems.value.map { if (moved[it.id] == true) it.copy(folder = target.folder) else it })
        }
    }

    /** Archivos borrados desde TELÉFONO: si eran descargas, dejan de contar como descargadas. */
    fun forget(uris: Collection<String>) {
        val gone = mutableItems.value.filter { it.uri in uris }
        if (gone.isEmpty()) return
        gone.forEach { it.cover?.let { path -> File(path).delete() } }
        save(mutableItems.value - gone.toSet())
    }

    fun delete(item: Downloaded) {
        runCatching {
            val uri = item.uri.toUri()
            if (uri.scheme == "file") File(uri.path!!).delete() else appContext.contentResolver.delete(uri, null, null)
        }.onFailure { Timber.w("No se pudo borrar %s (%s)", item.title, it.javaClass.simpleName) }
        // Las otras entradas del mismo archivo (sencillo y álbum) también dejan de estar descargadas
        val gone = mutableItems.value.filter { it.id == item.id || it.uri == item.uri }
        gone.forEach { it.cover?.let { path -> File(path).delete() } }
        save(mutableItems.value - gone.toSet())
    }

    // --- la cola ---------------------------------------------------------------------------

    private suspend fun work() {
        while (true) {
            val job = mutableJobs.value.firstOrNull { it.state == JobState.WAITING }
            if (job == null) {
                wake.receive()
                continue
            }
            runJob(job)
        }
    }

    private suspend fun runJob(job: DownloadJob) {
        val request = job.request
        if (request.id in cancelled) {
            updateJobs { jobs -> jobs.filterNot { it.id == request.id } }
            return
        }
        setState(request.id, JobState.RUNNING)
        publishProgress(request.title, 0)
        val result =
            runCatching {
                download(job) { pct -> publishProgress(request.title, pct) }
            }
        val error = result.exceptionOrNull()
        if (error is CancellationException) throw error
        when {
            request.id in cancelled -> {
                // Se quitó mientras bajaba: se borra lo que alcanzó a guardarse
                mutableItems.value.firstOrNull { it.id == request.id }?.let(::delete)
                updateJobs { jobs -> jobs.filterNot { it.id == request.id } }
            }
            error == null -> {
                finished++
                updateJobs { jobs -> jobs.filterNot { it.id == request.id } }
            }
            else -> {
                val attempts = job.attempts + 1
                Timber.w("No se pudo descargar %s (intento %d: %s: %s)", request.title, attempts, error.javaClass.simpleName, error.message)
                if (attempts < MAX_ATTEMPTS && error !is LoginRequiredException && error !is UnsupportedAudioException) {
                    // Un error de red o un rechazo suelto: se espera un poco y se intenta otra vez
                    updateJobs { jobs -> jobs.map { if (it.id == request.id) it.copy(state = JobState.WAITING, attempts = attempts, error = reason(error)) else it } }
                    delay(5_000L * attempts)
                } else {
                    finished++
                    failedNow++
                    // Las que fallan pasan al final, para que no tapen a las demás
                    updateJobs { jobs ->
                        val failed = jobs.firstOrNull { it.id == request.id }?.copy(state = JobState.FAILED, attempts = attempts, error = reason(error))
                        jobs.filterNot { it.id == request.id } + listOfNotNull(failed)
                    }
                }
            }
        }
        if (!busy) {
            // Se vació la cola: aviso de cuántas quedaron (la persona suele salir de la app mientras bajan)
            if (finished > 0) DownloadService.notifyFinished(appContext, ok = finished - failedNow, failed = failedNow)
            finished = 0
            failedNow = 0
            mutableProgress.value = null
        }
    }

    private fun publishProgress(
        title: String,
        percent: Int,
    ) {
        val pending = mutableQueued.value.size
        mutableProgress.value = DownloadProgress(title, finished, finished + pending, percent)
    }

    /** El error en palabras, para la lista «con error». */
    private fun reason(error: Throwable): String =
        when (error) {
            is LoginRequiredException -> error.message ?: "Inicia sesión de YouTube"
            is UnsupportedAudioException -> error.message ?: "Formato de audio no compatible"
            is OutOfMemoryError -> "Muy grande para la memoria del teléfono"
            is RejectedUrlException -> "YouTube rechazó el audio (${error.message})"
            is UnknownHostException, is SocketTimeoutException -> "Sin conexión o muy lenta"
            is IOException -> error.message?.let { "Error de red: $it" } ?: "Error de red"
            else -> error.message ?: error.javaClass.simpleName
        }

    private fun setState(
        id: String,
        state: JobState,
    ) = updateJobs { jobs -> jobs.map { if (it.id == id && it.state != state) it.copy(state = state) else it } }

    private fun updateJobs(change: (List<DownloadJob>) -> List<DownloadJob>) {
        var result: List<DownloadJob> = emptyList()
        mutableJobs.update { change(it).also { new -> result = new } }
        mutableQueued.value = result.filter { it.state != JobState.FAILED }.map { it.id }.toSet()
        persist(result)
    }

    private fun setJobs(jobs: List<DownloadJob>) = updateJobs { jobs }

    private fun persist(jobs: List<DownloadJob>) {
        runCatching { File(appContext.filesDir, QUEUE).writeText(encodeJobs(jobs).toString()) }
            .onFailure { Timber.w("No se pudo guardar la cola de descargas: %s", it.message) }
    }

    /** Sin internet, o «solo con wifi» con datos móviles: la canción espera (se ve en Descargas). */
    private suspend fun waitForNetwork(id: String) {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        while (true) {
            val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val allowed = !(Settings.wifiOnly.value && connectivity.isActiveNetworkMetered)
            if (online && allowed) break
            if (id in cancelled) throw StoppedException()
            setState(id, JobState.NETWORK)
            delay(10_000)
        }
        setState(id, JobState.RUNNING)
    }

    private suspend fun download(
        job: DownloadJob,
        onProgress: (Int) -> Unit,
    ) {
        val request = job.request
        val target = job.target
        val folder = (retargeted[request.id] ?: target).folder
        val title = Titles.clean(request.title)
        val artist = Titles.cleanArtist(request.artist)
        val baseName = safeName(if (artist.isBlank()) title else "$artist - $title")
        // Ya está en el teléfono (p. ej. tras reinstalar): se registra sin bajarla otra vez
        // (o la misma canción con otro id, p. ej. el sencillo y la del álbum: se toma su carátula y su carpeta)
        findExisting(baseName)?.let { uri ->
            val twin = mutableItems.value.firstOrNull { it.uri == uri.toString() }
            record(
                Downloaded(
                    request.id, title, artist, request.album, twin?.folder ?: folder, uri.toString(), twin?.cover,
                    request.durationSeconds, twin?.added ?: job.stamp, twin?.genre,
                ),
            )
            return
        }
        waitForNetwork(request.id)
        val resolver = AudioResolver.get(appContext)
        // Calidad alta: AAC 256k (YouTube solo la da a veces, p. ej. con Premium); si no, la normal
        val itag =
            if (Settings.highQuality.value) {
                // Si no la tiene, YouTube da otro formato (p. ej. .webm): solo vale si de verdad llegó la 141
                runCatching { resolver.resolve(request.id, itag = AAC_HIGH_ITAG) }
                    .getOrNull()
                    ?.takeIf { it.formatId == AAC_HIGH_ITAG }
                    ?.let { AAC_HIGH_ITAG } ?: AAC_ITAG
            } else {
                AAC_ITAG
            }
        var stream = resolver.resolve(request.id, itag = itag)
        val mp4 = stream.mimeType.contains("mp4")
        val temp = File(appContext.cacheDir, "download-${request.id}.${if (mp4) "m4a" else "webm"}")
        try {
            // YouTube rechaza a ratos el audio (403): como al reproducir, se reintenta con tokens nuevos
            var attempt = 0
            while (true) {
                try {
                    fetch(request.id, stream.url, stream.requestHeaders, stream.contentLength, temp, onProgress)
                    break
                } catch (e: RejectedUrlException) {
                    if (++attempt > MAX_REJECTED_RETRIES) throw e
                    Timber.i("%s al descargar %s: reintento %d con tokens nuevos", e.message, request.title, attempt)
                    resolver.refreshAfterForbidden(request.id)
                    stream = resolver.resolve(request.id, itag = itag)
                }
            }
            val cover = request.artworkUrl?.let(::fetchCover)
            // Se clasifica al bajarla: va dentro del archivo y en TELÉFONO › géneros
            val genre = classify(artist, title)
            // Las etiquetas se escriben leyendo el archivo entero: con un mix de una hora se acababa la memoria
            if (mp4 && temp.length() <= MAX_TAG_BYTES && !Mp4Tagger.tag(temp, title, artist, request.album, cover, genre)) {
                Timber.w("%s: el .m4a no se pudo etiquetar sin riesgo; se guarda sin etiquetas", title)
            }
            // Sin .m4a (algunas canciones solo vienen en .webm, que Android no acepta como música):
            // se pasa a .opus, el mismo audio sin volver a comprimirlo
            val file = if (mp4) temp else Remux.webmToOpus(temp, File(appContext.cacheDir, "download-${request.id}.opus"))
            if (request.id in cancelled) throw StoppedException()
            // «cambiar» pudo llegar mientras bajaba: vale la carpeta más nueva
            val place = retargeted.remove(request.id) ?: target
            val uri =
                try {
                    publish(file, "$baseName.${file.extension}", place, title, artist, request.album, if (mp4) "audio/mp4" else "audio/ogg", job.stamp)
                } finally {
                    if (file != temp) file.delete()
                }
            val coverFile = cover?.let { bytes -> File(appContext.filesDir, "covers/${request.id}.jpg").apply { parentFile?.mkdirs(); writeBytes(bytes) } }
            record(Downloaded(request.id, title, artist, request.album, place.folder, uri.toString(), coverFile?.absolutePath, request.durationSeconds, job.stamp, genre))
        } finally {
            temp.delete()
        }
    }

    /** Género de Last.fm (con su caché); null si no se sabe. Nunca detiene la descarga. */
    private suspend fun classify(
        artist: String,
        title: String,
    ): String? =
        runCatching { com.kendo.lofi.data.Genres.lookup(appContext, artist, title).genre }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
            ?.takeIf { it != com.kendo.lofi.data.Genres.UNKNOWN }

    private fun record(item: Downloaded) = save(mutableItems.value.filterNot { it.id == item.id } + item)

    /**
     * Baja el audio por partes de 8 MB (YouTube corta las descargas sin rango). Si una parte falla por la red,
     * se reintenta esa parte (no la canción entera).
     */
    private suspend fun fetch(
        id: String,
        url: String,
        headers: Map<String, String>,
        contentLength: Long,
        target: File,
        onProgress: (Int) -> Unit,
    ) {
        target.outputStream().use { out ->
            var position = 0L
            while (contentLength <= 0 || position < contentLength) {
                if (id in cancelled) throw StoppedException()
                val end = if (contentLength > 0) minOf(position + CHUNK, contentLength) - 1 else position + CHUNK - 1
                val builder = Request.Builder().url(url).header("Range", "bytes=$position-$end")
                headers.forEach { (k, v) -> builder.header(k, v) }
                val start = position
                val body =
                    fetchChunk(id, builder.build()) { read ->
                        // Avance dentro de la parte (una canción suele caber entera en una)
                        if (contentLength > 0) onProgress((100 * (start + read) / contentLength).toInt())
                    } ?: break
                out.write(body)
                position += body.size
                if (contentLength > 0) onProgress((100 * position / contentLength).toInt())
                if (body.isEmpty() || (contentLength <= 0 && body.size < CHUNK)) break
            }
        }
    }

    /** Una parte; null = ya no hay más. Un error de red se reintenta (con internet de vuelta). */
    private suspend fun fetchChunk(
        id: String,
        request: Request,
        onRead: (Long) -> Unit,
    ): ByteArray? {
        var tries = 0
        while (true) {
            try {
                return http.newCall(request).execute().use { response ->
                    when {
                        response.code == 416 -> null
                        response.code in REJECTED -> throw RejectedUrlException(response.code)
                        !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                        else -> readWithProgress(id, response.body.byteStream(), onRead)
                    }
                }
            } catch (e: RejectedUrlException) {
                throw e
            } catch (e: StoppedException) {
                throw e
            } catch (e: IOException) {
                if (++tries >= CHUNK_RETRIES) throw e
                delay(2_000L * tries)
                waitForNetwork(id)
            }
        }
    }

    /** Lee la respuesta en pedazos de 64 KB avisando cuánto lleva (cada ~1 %, no en cada pedazo). */
    private fun readWithProgress(
        id: String,
        input: java.io.InputStream,
        onRead: (Long) -> Unit,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        var reported = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
            if (total - reported >= 256 * 1024) {
                reported = total
                onRead(total)
                if (id in cancelled) throw StoppedException()
            }
        }
        return out.toByteArray()
    }

    /** Carátula cuadrada en JPEG (YouTube a veces da WebP: se convierte). */
    private fun fetchCover(url: String): ByteArray? =
        runCatching {
            val big = url.replace(Regex("=w\\d+-h\\d+.*$"), "=w544-h544-l90-rj")
            val bytes = http.newCall(Request.Builder().url(big).build()).execute().use { it.body.bytes() }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        }.getOrNull()

    /** Copia el archivo a Música/<carpeta>/ (visible para otras apps) y devuelve su URI. */
    private fun publish(
        file: File,
        displayName: String,
        target: DownloadTarget,
        title: String,
        artist: String,
        album: String?,
        mime: String,
        stamp: Long,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = appContext.contentResolver
            val values =
                ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mime)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/${target.path}")
                    put(MediaStore.Audio.Media.TITLE, title)
                    put(MediaStore.Audio.Media.ARTIST, artist)
                    album?.let { put(MediaStore.Audio.Media.ALBUM, it) }
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            // En la memoria o en la SD, la elegida (si la SD no está, a la memoria)
            val volume = target.volume.takeIf { it in MediaStore.getExternalVolumeNames(appContext) } ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
            val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(volume), values) ?: throw IOException("Android no creó el archivo")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            stampFile(uri, stamp)
            return uri
        }
        // Android 8–9: carpeta de música de la app (sin permisos)
        val dir = File(appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC), target.path).apply { mkdirs() }
        val out = File(dir, displayName)
        file.copyTo(out, overwrite = true)
        out.setLastModified(stamp)
        return Uri.fromFile(out)
    }

    /**
     * La fecha del archivo sigue el orden de la lista: así en TELÉFONO (y en otras apps) «recientes» queda
     * igual que tus me gusta, aunque bajen de la más nueva a la más vieja. Si Android no deja, no pasa nada.
     */
    @Suppress("DEPRECATION")
    private fun stampFile(
        uri: Uri,
        stamp: Long,
    ) {
        runCatching {
            val path =
                appContext.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: return
            if (File(path).setLastModified(stamp)) MediaScannerConnection.scanFile(appContext, arrayOf(path), null, null)
        }.onFailure { Timber.d("No se pudo poner la fecha a %s: %s", uri, it.message) }
    }

    private fun safeName(name: String) = name.replace(Regex("""[/\\:*?"<>|]"""), "-").trim(' ', '.').take(80).ifEmpty { "Sin nombre" }

    private fun save(items: List<Downloaded>) {
        mutableItems.value = items
        runCatching { File(appContext.filesDir, INDEX).writeText(encode(items).toString()) }
    }

    private val REJECTED = setOf(401, 403, 407, 410)

    private fun encode(items: List<Downloaded>) =
        JSONArray(
            items.map {
                JSONObject()
                    .put("id", it.id)
                    .put("title", it.title)
                    .put("artist", it.artist)
                    .put("album", it.album.orEmpty())
                    .put("folder", it.folder)
                    .put("uri", it.uri)
                    .put("cover", it.cover.orEmpty())
                    .put("dur", it.durationSeconds ?: 0)
                    .put("added", it.added)
                    .put("genre", it.genre.orEmpty())
            },
        )

    private fun decode(array: JSONArray) =
        List(array.length()) { i ->
            array.getJSONObject(i).run {
                Downloaded(
                    id = getString("id"),
                    title = optString("title"),
                    artist = optString("artist"),
                    album = optString("album").ifBlank { null },
                    folder = optString("folder"),
                    uri = getString("uri"),
                    cover = optString("cover").ifBlank { null },
                    durationSeconds = optInt("dur").takeIf { it > 0 },
                    added = optLong("added"),
                    genre = optString("genre").ifBlank { null },
                )
            }
        }

    private fun encodeJobs(jobs: List<DownloadJob>) =
        JSONArray(
            jobs.map { job ->
                val r = job.request
                JSONObject()
                    .put("id", r.id)
                    .put("title", r.title)
                    .put("artist", r.artist)
                    .put("album", r.album.orEmpty())
                    .put("art", r.artworkUrl.orEmpty())
                    .put("dur", r.durationSeconds ?: 0)
                    .put("target", job.target.encode())
                    .put("stamp", job.stamp)
                    .put("failed", job.state == JobState.FAILED)
                    .put("error", job.error.orEmpty())
                    .put("attempts", job.attempts)
            },
        )

    private fun decodeJobs(array: JSONArray) =
        List(array.length()) { i ->
            array.getJSONObject(i).run {
                val target = DownloadTarget.decode(optString("target")) ?: return@run null
                DownloadJob(
                    request =
                        DownloadRequest(
                            id = getString("id"),
                            title = optString("title"),
                            artist = optString("artist"),
                            album = optString("album").ifBlank { null },
                            artworkUrl = optString("art").ifBlank { null },
                            durationSeconds = optInt("dur").takeIf { it > 0 },
                        ),
                    target = target,
                    stamp = optLong("stamp"),
                    state = if (optBoolean("failed")) JobState.FAILED else JobState.WAITING,
                    error = optString("error").ifBlank { null },
                    attempts = optInt("attempts"),
                )
            }
        }.filterNotNull()
}
