package com.kendo.lofi.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.GenreTagChecker
import com.kendo.lofi.data.RecentSong
import com.kendo.lofi.data.Settings
import com.kendo.lofi.playback.EXTRA_ALBUM
import com.kendo.lofi.playback.EXTRA_DURATION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File

data class LocalSong(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    val artworkUri: String?,
    /** Carpeta donde está, p. ej. `Music/Rock` o `SD · Música/Viejitas`. */
    val folder: String = "",
    /** Segundos (época) de la última modificación del archivo y de cuándo llegó al teléfono. */
    val modified: Long = 0,
    val added: Long = 0,
    /** Género que trae el archivo (las descargas de Lofi lo llevan); null si no trae. */
    val genre: String? = null,
)

/**
 * Canciones guardadas en el teléfono: las que indexa MediaStore en todos los volúmenes
 * (almacenamiento interno y tarjeta SD) más las de las carpetas elegidas a mano.
 */
object LocalMusic {
    val permission: String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    private const val TAG = "LocalMusic"
    private const val MIN_DURATION_MS = 30_000L
    private const val TAGS_FILE = "local_tags.json"

    fun hasPermission(context: Context) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private const val SONGS_FILE = "local_songs.json"
    private const val CHANGE_DEBOUNCE_MS = 2_500L
    private const val STALE_MS = 10 * 60_000L
    private val scanLock = Mutex()

    private val memoryFlow = MutableStateFlow<List<LocalSong>?>(null)

    private val background = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Cuándo terminó la última lectura (elapsedRealtime; 0 = nunca en este proceso). */
    @Volatile
    private var lastRefresh = 0L
    private var observer: android.database.ContentObserver? = null
    private var pendingRefresh: kotlinx.coroutines.Job? = null

    /**
     * Android avisa cuando cambia la música (descargas, archivos copiados o borrados): se vuelve a leer
     * sola, unos segundos después del último cambio. Así TELÉFONO no tiene que leer todo al abrirse.
     */
    fun watch(context: Context) {
        if (observer != null) return
        val app = context.applicationContext
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val watcher =
            object : android.database.ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) = onChange(selfChange, null)

                override fun onChange(
                    selfChange: Boolean,
                    uri: android.net.Uri?,
                ) {
                    // Fotos y videos también avisan aquí: solo interesa el audio (sin uri no se sabe: se lee)
                    if (uri != null && uri.pathSegments.none { it == "audio" }) return
                    if (!hasPermission(app)) return
                    pendingRefresh?.cancel()
                    pendingRefresh =
                        background.launch {
                            kotlinx.coroutines.delay(CHANGE_DEBOUNCE_MS)
                            Timber.tag(TAG).d("Cambió la música del teléfono: se vuelve a leer")
                            refresh(app)
                        }
                }
            }
        runCatching {
            // Todos los volúmenes (memoria y SD): `content://media/` con descendientes
            app.contentResolver.registerContentObserver(android.net.Uri.parse("content://media/"), true, watcher)
            observer = watcher
        }.onFailure { Timber.tag(TAG).w(it, "No se pudo vigilar la música") }
    }

    /** «↻» de TELÉFONO: vuelve a leer todo ya (lo de carpetas que Android no registra no avisa solo). */
    fun refreshNow(context: Context) {
        val app = context.applicationContext
        background.launch { refresh(app) }
    }

    /** Lee solo si hace falta: nunca se leyó en este proceso o hace más de [STALE_MS] (si no, lo trae el aviso). */
    suspend fun refreshIfStale(context: Context) {
        val last = lastRefresh
        if (last == 0L || observer == null || android.os.SystemClock.elapsedRealtime() - last > STALE_MS) refresh(context)
    }

    private val visibleFlow = MutableStateFlow<List<LocalSong>?>(null)

    private val progressFlow = MutableStateFlow<String?>(null)

    /** Lectura lenta en curso (archivos nuevos de carpetas elegidas), para el aviso de TELÉFONO; null si no hay. */
    val progress: StateFlow<String?> = progressFlow.asStateFlow()

    /** Lo último leído y visible (null si nunca); la pantalla TELÉFONO y los conteos del cajón lo siguen. */
    val songs: StateFlow<List<LocalSong>?> = visibleFlow.asStateFlow()

    /** Vuelve a aplicar carpetas ocultas y audios cortos (al cambiarlos en Ajustes), sin leer el teléfono. */
    fun reapplyFilters() {
        visibleFlow.value = memoryFlow.value?.withoutBlocked()
    }

    private var memory: List<LocalSong>?
        get() = memoryFlow.value
        set(value) {
            memoryFlow.value = value
            visibleFlow.value = value?.withoutBlocked()
        }

    /**
     * Lo último que se leyó (memoria o disco), al instante; null si nunca se ha leído.
     * Así TELÉFONO abre sin esperar y [refresh] lo pone al día por detrás.
     */
    private val cacheLock = Mutex()

    suspend fun cached(context: Context): List<LocalSong>? =
        // Una sola carga a la vez (la pantalla y el cajón la pedían juntas y se leía dos veces)
        cacheLock.withLock {
            cachedLocked(context)
        }

    private suspend fun cachedLocked(context: Context): List<LocalSong>? =
        withContext(Dispatchers.IO) {
            val started = android.os.SystemClock.elapsedRealtime()
            val loaded = memory ?: loadSaved(context)
            val t1 = android.os.SystemClock.elapsedRealtime()
            if (memory == null && loaded != null) memory = loaded
            val t2 = android.os.SystemClock.elapsedRealtime()
            loaded?.withoutBlocked().also {
                Timber.tag(TAG).d("Guardado: %d canciones · leer %d ms · memoria %d ms · filtro %d ms", it?.size ?: -1, t1 - started, t2 - t1, android.os.SystemClock.elapsedRealtime() - t2)
            }
        }

    /** Vuelve a leer todo (MediaStore + carpetas elegidas), sin géneros bloqueados, y lo guarda. */
    suspend fun refresh(context: Context): List<LocalSong> =
        scanLock.withLock {
            withContext(Dispatchers.IO) {
                val t0 = android.os.SystemClock.elapsedRealtime()
                val (indexed, knownFiles) = if (hasPermission(context)) fromMediaStore(context) else emptyList<LocalSong>() to emptySet()
                val t1 = android.os.SystemClock.elapsedRealtime()
                // Lo de las carpetas elegidas que MediaStore ya trae no se repite: ni se abre el archivo
                // (antes se leían las etiquetas de cada uno y luego se tiraban: minutos con cientos de canciones)
                val seen = indexed.mapTo(HashSet()) { it.sameSongKey() }
                val picked = fromFolders(context, Settings.musicFolders.value, knownFiles).filter { seen.add(it.sameSongKey()) }
                Timber.tag(TAG).i("Lectura: MediaStore %d ms (%d) · carpetas %d ms (%d nuevas)", t1 - t0, indexed.size, android.os.SystemClock.elapsedRealtime() - t1, picked.size)
                val songs =
                    (indexed + picked).sortedWith(
                        compareBy(String.CASE_INSENSITIVE_ORDER, LocalSong::artist).thenBy(String.CASE_INSENSITIVE_ORDER, LocalSong::title),
                    )
                // Se muestra ya (con los bloqueos conocidos) y se guarda todo lo leído; lo oculto se filtra al
                // mostrar (así se puede volver a mostrar)
                memory = songs
                lastRefresh = android.os.SystemClock.elapsedRealtime()
                save(context, songs)
                val allowed = songs.withoutBlocked()
                // Last.fm por detrás (antes la lectura lo esperaba): solo pregunta por artistas nuevos y, si
                // bloquea alguno, la lista se vuelve a filtrar sola
                val artists = allowed.map { it.artist }.filter(String::isNotBlank).distinct()
                background.launch {
                    if (GenreTagChecker.checkArtists(context, artists)) memory = memoryFlow.value
                }
                allowed
            }
        }

    /** Las que coinciden con [query] en título, artista, álbum o carpeta. */
    fun filter(
        songs: List<LocalSong>,
        query: String,
    ): List<LocalSong> {
        val text = query.trim()
        if (text.isEmpty()) return songs
        return songs.filter { song -> listOfNotNull(song.title, song.artist, song.album, song.folder).any { it.contains(text, ignoreCase = true) } }
    }

    /** Sin géneros bloqueados, sin carpetas ocultas y (si está en Ajustes) sin audios de menos de 30 s. */
    /** Qué canciones son de un género bloqueado (por título/artista/álbum); se borra si cambian los bloqueos. */
    private val blockedCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    @Volatile
    private var blockedCacheVersion = -1

    private fun isBlockedSong(song: LocalSong): Boolean {
        val version = GenreBlock.version.value
        if (version != blockedCacheVersion) {
            blockedCache.clear()
            blockedCacheVersion = version
        }
        val key = "${song.title}\u0000${song.artist}\u0000${song.album.orEmpty()}"
        return blockedCache.getOrPut(key) { GenreBlock.matches(song.title, listOf(song.artist), listOf(song.album)) }
    }

    private fun List<LocalSong>.withoutBlocked(): List<LocalSong> {
        val hidden = Settings.hiddenFolders.value
        val ignoreShort = Settings.ignoreShort.value
        return filterNot { song ->
            isBlockedSong(song) ||
                hidden.any { song.folder == it || song.folder.startsWith("$it/") } ||
                (ignoreShort && song.durationMs in 1 until MIN_DURATION_MS)
        }
    }

    private fun save(
        context: Context,
        songs: List<LocalSong>,
    ) {
        val list = JSONArray()
        songs.forEach {
            list.put(
                JSONObject()
                    .put("u", it.uri)
                    .put("t", it.title)
                    .put("a", it.artist)
                    .put("al", it.album.orEmpty())
                    .put("d", it.durationMs)
                    .put("art", it.artworkUri.orEmpty())
                    .put("f", it.folder)
                    .put("m", it.modified)
                    .put("ad", it.added)
                    .put("g", it.genre.orEmpty()),
            )
        }
        runCatching { File(context.filesDir, SONGS_FILE).writeText(list.toString()) }
    }

    private fun loadSaved(context: Context): List<LocalSong>? =
        runCatching {
            val list = JSONArray(File(context.filesDir, SONGS_FILE).readText())
            List(list.length()) { i ->
                val o = list.getJSONObject(i)
                LocalSong(
                    uri = o.getString("u"),
                    title = o.optString("t"),
                    artist = o.optString("a"),
                    album = o.optString("al").ifEmpty { null },
                    durationMs = o.optLong("d"),
                    artworkUri = o.optString("art").ifEmpty { null },
                    folder = o.optString("f"),
                    modified = o.optLong("m"),
                    added = o.optLong("ad"),
                    genre = o.optString("g").ifEmpty { null },
                )
            }
        }.getOrNull()

    /** `XXXX-XXXX:Música/Rock` → `SD · Música/Rock`; `primary:Music` → `Music`. */
    private fun folderOf(documentId: String): String {
        val volume = documentId.substringBefore(':')
        val path = documentId.substringAfter(':', "").trimEnd('/').ifEmpty { "/" }
        return if (volume == "primary") path else "SD · $path"
    }

    /** Nombre corto de una carpeta elegida: `SD · Music/Rock` o `Music/Rock`. */
    fun folderLabel(treeUri: String): String {
        val id = runCatching { DocumentsContract.getTreeDocumentId(treeUri.toUri()) }.getOrNull() ?: return treeUri
        return folderOf(id)
    }

    /**
     * MediaStore volumen por volumen: `EXTERNAL_CONTENT_URI` solo trae el almacenamiento interno en
     * algunos teléfonos (Samsung). Además de IS_MUSIC entran los audios largos que no son tonos,
     * porque en la SD muchos archivos quedan sin esa marca.
     */
    private fun fromMediaStore(context: Context): Pair<List<LocalSong>, Set<String>> {
        val volumes =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.getExternalVolumeNames(context).toList()
            } else {
                listOf("external")
            }
        val projection =
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DISPLAY_NAME,
                // GENRE existe desde Android 11; va antes de la ruta (que siempre es la última)
                *(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) arrayOf(MediaStore.Audio.Media.GENRE) else emptyArray()),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA,
            )
        // Sin escanear del todo (copiado hace poco) las marcas y la duración vienen en NULL: se aceptan
        fun not(column: String) = " AND COALESCE($column, 0) = 0"
        val selection =
            buildString {
                append("(COALESCE(${MediaStore.Audio.Media.IS_MUSIC}, 0) != 0 OR (")
                append("COALESCE(${MediaStore.Audio.Media.DURATION}, $MIN_DURATION_MS) >= $MIN_DURATION_MS")
                append(not(MediaStore.Audio.Media.IS_RINGTONE))
                append(not(MediaStore.Audio.Media.IS_ALARM))
                append(not(MediaStore.Audio.Media.IS_NOTIFICATION))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) append(not(MediaStore.Audio.Media.IS_RECORDING))
                append("))")
            }
        val songs = mutableListOf<LocalSong>()
        val known = HashSet<String>()
        // MediaStore da a cada archivo un id único (en todos los volúmenes): así se encuentra su descarga
        val downloads = com.kendo.lofi.download.Downloads.items.value.associateBy { it.uri.substringAfterLast('/').toLongOrNull() }
        volumes.forEach { volume ->
            val collection =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Audio.Media.getContentUri(volume)
                } else {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                }
            runCatching {
                context.contentResolver.query(collection, projection, selection, null, null)?.use { cursor ->
                    val id = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val title = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val album = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val duration = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val path = cursor.getColumnIndexOrThrow(projection.last())
                    val modified = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                    val added = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                    val genre = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) cursor.getColumnIndex(MediaStore.Audio.Media.GENRE) else -1
                    val fileName = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                    val prefix = if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY || volume == "external") "" else "SD · "
                    val safVolume = if (volume == MediaStore.VOLUME_EXTERNAL_PRIMARY || volume == "external") "primary" else volume.lowercase()
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(title).orEmpty()
                        val tagArtist = cursor.getString(artist)?.takeUnless { it == MediaStore.UNKNOWN_STRING }.orEmpty()
                        // Sin artista en las etiquetas: "Artista - Título" del nombre
                        val split = tagArtist.isBlank() && " - " in name
                        val songUri = ContentUris.withAppendedId(collection, cursor.getLong(id)).toString()
                        val dir =
                            cursor.getString(path).orEmpty().let { p ->
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) p.trimEnd('/') else p.substringBeforeLast('/').substringAfter("/0/")
                            }
                        // Para no volver a abrir el archivo si también está en una carpeta elegida
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            known += fileKey(safVolume, "$dir/${cursor.getString(fileName).orEmpty()}")
                        }
                        // Descargada con Lofi: su carátula y su álbum de YouTube (las .opus no los llevan dentro)
                        val download = downloads[cursor.getLong(id)]
                        val savedCover = download?.cover?.let(::File)?.takeIf(File::isFile)
                        songs +=
                            LocalSong(
                                uri = songUri,
                                title = if (split) name.substringAfter(" - ").trim() else name,
                                artist = if (split) name.substringBefore(" - ").trim() else tagArtist,
                                album = if (download != null) download.album?.takeIf(String::isNotBlank) else cursor.getString(album),
                                durationMs = cursor.getLong(duration),
                                // La carátula de ESTA canción: la del álbum se repite en toda la carpeta
                                // cuando los archivos no traen álbum (Android usa el nombre de la carpeta)
                                artworkUri = savedCover?.let { Uri.fromFile(it).toString() } ?: "$songUri/albumart",
                                folder = prefix + dir.ifEmpty { "/" },
                                modified = cursor.getLong(modified),
                                added = cursor.getLong(added),
                                genre = if (genre >= 0) cleanGenre(cursor.getString(genre)) else null,
                            )
                    }
                }
            }.onFailure { Timber.tag(TAG).w(it, "No se pudo leer el volumen %s", volume) }
        }
        Timber.tag(TAG).d("MediaStore: %d canciones en %s", songs.size, volumes)
        return songs.distinctBy { it.uri } to known
    }

    /** Mismo archivo visto por MediaStore o por una carpeta elegida: `primary|music/lofi/x.m4a`. */
    private fun fileKey(
        volume: String,
        relativePath: String,
    ) = "${volume.lowercase()}|${relativePath.trimStart('/').lowercase()}"

    /** Audios dentro de las carpetas elegidas (y sus subcarpetas), con etiquetas leídas del archivo. */
    private fun fromFolders(
        context: Context,
        folders: List<String>,
        known: Set<String>,
    ): List<LocalSong> {
        if (folders.isEmpty()) return emptyList()
        val tagsFile = File(context.filesDir, TAGS_FILE)
        val cache = runCatching { JSONObject(tagsFile.readText()) }.getOrElse { JSONObject() }
        val used = JSONObject()
        val songs = mutableListOf<LocalSong>()
        var read = 0
        folders.forEach { folder ->
            val tree = folder.toUri()
            runCatching {
                walk(context, tree, DocumentsContract.getTreeDocumentId(tree)) { uri, documentId, name, modified, dir ->
                    // Ya lo trae MediaStore (con sus etiquetas): no se abre el archivo
                    if (fileKey(documentId.substringBefore(':'), documentId.substringAfter(':')) in known) return@walk
                    val key = uri.toString()
                    val tags =
                        cache.optJSONObject(key)?.takeIf { it.optLong("m") == modified }
                            ?: run {
                                read++
                                progressFlow.value = "leyendo carpetas · $read ${if (read == 1) "archivo nuevo" else "archivos nuevos"}"
                                readTags(context, uri, name).put("m", modified)
                            }
                    used.put(key, tags)
                    if (tags.optLong("d") >= MIN_DURATION_MS) {
                        songs +=
                            LocalSong(
                                uri = key,
                                title = tags.optString("t"),
                                artist = tags.optString("a"),
                                album = tags.optString("al").ifEmpty { null },
                                durationMs = tags.optLong("d"),
                                artworkUri = tags.optString("art").ifEmpty { null },
                                folder = dir,
                                modified = modified / 1000,
                                added = modified / 1000,
                                genre = cleanGenre(tags.optString("g")),
                            )
                    }
                }
            }.onFailure { Timber.tag(TAG).w(it, "No se pudo leer la carpeta %s", folder) }
        }
        progressFlow.value = null
        runCatching { tagsFile.writeText(used.toString()) }
        // Carátulas copiadas de archivos que ya no se leen de aquí (borrados, o que ahora trae MediaStore)
        runCatching {
            val kept = used.keys().asSequence().mapNotNull { used.optJSONObject(it)?.optString("art")?.takeIf(String::isNotEmpty) }.toSet()
            File(context.filesDir, "local_art").listFiles()?.forEach { art -> if (Uri.fromFile(art).toString() !in kept) art.delete() }
        }
        return songs
    }

    private fun walk(
        context: Context,
        tree: Uri,
        documentId: String,
        onAudio: (uri: Uri, documentId: String, name: String, modified: Long, folder: String) -> Unit,
    ) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
        val columns =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
        val subfolders = mutableListOf<String>()
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val name = cursor.getString(1).orEmpty()
                val mime = cursor.getString(2).orEmpty()
                when {
                    mime == DocumentsContract.Document.MIME_TYPE_DIR -> if (!name.startsWith(".")) subfolders += id
                    mime.startsWith("audio/") ->
                        onAudio(DocumentsContract.buildDocumentUriUsingTree(tree, id), id, name, cursor.getLong(3), folderOf(documentId))
                }
            }
        }
        subfolders.forEach { walk(context, tree, it, onAudio) }
    }

    /** Título, artista, álbum, duración y carátula del archivo; sin etiquetas, "Artista - Título" del nombre. */
    private fun readTags(
        context: Context,
        uri: Uri,
        name: String,
    ): JSONObject {
        val base = name.substringBeforeLast('.')
        val tags =
            JSONObject()
                .put("t", base.substringAfter(" - ", base).trim())
                .put("a", if (" - " in base) base.substringBefore(" - ").trim() else "")
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf(String::isNotBlank)?.let { tags.put("t", it) }
            (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST))
                ?.takeIf(String::isNotBlank)
                ?.let { tags.put("a", it) }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf(String::isNotBlank)?.let { tags.put("al", it) }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.takeIf(String::isNotBlank)?.let { tags.put("g", it) }
            tags.put("d", retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L)
            retriever.embeddedPicture?.let { picture ->
                val art = File(File(context.filesDir, "local_art").apply { mkdirs() }, "${uri.toString().hashCode().toUInt()}.img")
                art.writeBytes(picture)
                tags.put("art", Uri.fromFile(art).toString())
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Sin etiquetas: %s", name)
        } finally {
            retriever.release()
        }
        return tags
    }

    /** Sin «(13)» de ID3 viejo ni vacíos. */
    private fun cleanGenre(text: String?): String? = text?.trim()?.takeIf { it.isNotEmpty() && !it.matches(Regex("""\(?\d+\)?""")) && it != MediaStore.UNKNOWN_STRING }

    private fun LocalSong.sameSongKey() = "${title.lowercase()}|${artist.lowercase()}|${durationMs / 2_000}"
}

/** Si una canción local está en la tarjeta SD (por su URI de MediaStore o de carpeta elegida). */
fun isOnSdCard(uri: String): Boolean =
    uri.startsWith("content://") && !uri.contains("/external_primary/") && !uri.contains("primary%3A") && !uri.startsWith("content://media/external/")

fun LocalSong.toRecentSong() = RecentSong(uri, title, artist.ifBlank { "Desconocido" }, artworkUri, (durationMs / 1000).toInt().takeIf { it > 0 })

fun LocalSong.toMediaItem(): MediaItem =
    MediaItem
        .Builder()
        .setMediaId(uri)
        .setUri(uri.toUri())
        .setMediaMetadata(
            MediaMetadata
                .Builder()
                .setTitle(title)
                .setArtist(artist.ifBlank { "Desconocido" })
                .setAlbumTitle(album)
                .setArtworkUri(artworkUri?.toUri())
                .setDurationMs(durationMs)
                .setExtras(
                    Bundle().apply {
                        putInt(EXTRA_DURATION, (durationMs / 1000).toInt())
                        album?.let { putString(EXTRA_ALBUM, it) }
                    },
                ).build(),
        ).build()
