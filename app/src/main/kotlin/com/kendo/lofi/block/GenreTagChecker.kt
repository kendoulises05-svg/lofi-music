/*
 * Lofi (fork de ArchiveTune)
 * GPL-3.0 License
 */

package com.kendo.lofi.block

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.kendo.lofi.BuildConfig
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Lofi: como lofi en la PC (genres.py), pregunta a Last.fm las etiquetas de cada artista
 * y bloquea a los de corridos, regional mexicano, banda, reggaetón, etc.
 * Cada artista se consulta una sola vez; la respuesta se guarda en lofi_artist_genres.json.
 */
object GenreTagChecker {
    private const val CACHE_FILE = "lofi_artist_genres.json"
    private const val MIN_TAG_COUNT = 10
    private const val TOP_TAGS = 10
    private const val MAX_PER_BATCH = 40
    private const val MAX_REQUESTS = 150
    private const val PARALLEL_REQUESTS = 4
    private const val SIMILAR_COUNT = 10
    private const val SIMILAR_THRESHOLD = 4

    private val mutex = Mutex()
    @Volatile
    private var cache: MutableMap<String, Boolean>? = null

    private val apiKey get() = BuildConfig.LASTFM_API_KEY

    private fun file(context: Context) = File(context.filesDir, CACHE_FILE)

    private fun ensureLoaded(context: Context): MutableMap<String, Boolean> {
        cache?.let { return it }
        val loaded: MutableMap<String, Boolean> = java.util.concurrent.ConcurrentHashMap()
        runCatching {
            val f = file(context)
            if (f.isFile) {
                val json = JSONObject(f.readText())
                json.keys().forEach { loaded[it] = json.getBoolean(it) }
            }
        }.onFailure { Timber.w(it, "No se pudo leer la caché de géneros") }
        GenreBlock.addBlockedArtists(loaded.filterValues { it }.keys)
        cache = loaded
        return loaded
    }

    private fun save(
        context: Context,
        map: Map<String, Boolean>,
    ) {
        runCatching {
            val json = JSONObject()
            map.forEach { (k, v) -> json.put(k, v) }
            val tmp = File(context.filesDir, "$CACHE_FILE.tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file(context))) {
                file(context).delete()
                tmp.renameTo(file(context))
            }
        }.onFailure { Timber.w(it, "No se pudo guardar la caché de géneros") }
    }

    /**
     * true si todos los artistas de [name] ya se revisaron en Last.fm y ninguno está bloqueado
     * (no hace peticiones; sirve para no esperar a Last.fm con artistas conocidos).
     */
    fun isKnownAllowed(name: String): Boolean {
        val map = cache ?: return false
        val parts = splitArtists(name).map { GenreBlock.normalize(it) }.filter(String::isNotBlank)
        return parts.isNotEmpty() && parts.all { map[it] == false }
    }

    /** Carga la caché y aplica los artistas ya bloqueados (llamar al iniciar). */
    suspend fun warmUp(context: Context) =
        withContext(Dispatchers.IO) {
            mutex.withLock { ensureLoaded(context) }
        }

    /** Consulta en Last.fm los artistas que aún no conoce. Devuelve true si bloqueó alguno nuevo. */
    suspend fun checkArtists(
        context: Context,
        names: Collection<String>,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) return@withContext false
            mutex.withLock {
                val map = ensureLoaded(context)
                val pending =
                    names
                        .flatMap { splitArtists(it) }
                        .map { GenreBlock.normalize(it) }
                        .filter { it.isNotBlank() && it !in map }
                        .distinct()
                        .take(MAX_PER_BATCH)
                if (pending.isEmpty()) return@withLock false
                val blocked = mutableListOf<String>()
                // Varias consultas a la vez (antes una tras otra: ~0.6 s cada artista, una búsqueda tardaba ~10 s)
                val budget = AtomicInteger(MAX_REQUESTS)
                val learned = ConcurrentHashMap<String, Boolean>() // similares revisados de paso
                val gate = Semaphore(PARALLEL_REQUESTS)
                val results =
                    coroutineScope {
                        pending
                            .map { name -> async { gate.withPermit { name to checkOne(name, map, learned, budget) } } }
                            .awaitAll()
                    }
                map.putAll(learned)
                results.forEach { (name, isBlocked) ->
                    if (isBlocked == null) return@forEach // sin red o sin presupuesto: se intenta otra vez después
                    map[name] = isBlocked
                    if (isBlocked) blocked += name
                }
                blocked += map.filter { it.value && it.key !in GenreBlock.extraArtists }.keys
                save(context, map)
                if (blocked.isNotEmpty()) {
                    Timber.i("Lofi: bloqueados por etiquetas de Last.fm: %s", blocked)
                    GenreBlock.addBlockedArtists(blocked)
                }
                blocked.isNotEmpty()
            }
        }

    /**
     * true/false si [name] es de un género bloqueado; null si no se pudo saber (sin red o sin presupuesto).
     * [known] solo se lee; lo que se aprende de los similares va a [learned].
     */
    private fun checkOne(
        name: String,
        known: Map<String, Boolean>,
        learned: MutableMap<String, Boolean>,
        budget: AtomicInteger,
    ): Boolean? {
        if (budget.getAndDecrement() <= 0) return null
        val tags = fetchTags(name) ?: return null
        if (tags.any { GenreBlock.isBlockedTag(it) }) return true
        if (!GenreBlock.needsSimilarCheck(tags)) return false
        // artistas chicos sin etiquetas claras: si varios de sus similares son
        // de un género bloqueado, también se bloquea (probado: corridos 4-10/10, lo tuyo 0/10)
        budget.decrementAndGet()
        val similar = fetchSimilar(name) ?: emptyList()
        var hits = 0
        for (other in similar) {
            val key = GenreBlock.normalize(other)
            val otherBlocked =
                known[key] ?: learned[key] ?: GenreBlock.isBlockedArtist(other).takeIf { it }
                    ?: run {
                        if (budget.getAndDecrement() <= 0) return@run null
                        fetchTags(other)?.any { GenreBlock.isBlockedTag(it) }?.also { learned[key] = it }
                    }
            if (otherBlocked == true) hits++
        }
        return hits >= SIMILAR_THRESHOLD
    }

    private fun splitArtists(name: String): List<String> =
        name.split(Regex("\\s*(,|&| x | y | feat\\.? | ft\\.? )\\s*", RegexOption.IGNORE_CASE)).filter { it.isNotBlank() }

    private fun fetchSimilar(artist: String): List<String>? =
        runCatching {
            val body = get("artist.getsimilar&limit=$SIMILAR_COUNT", artist) ?: return@runCatching emptyList<String>()
            val list = JSONObject(body).optJSONObject("similarartists")?.optJSONArray("artist") ?: return@runCatching emptyList()
            (0 until list.length()).map { list.getJSONObject(it).optString("name") }.filter { it.isNotBlank() }
        }.onFailure { Timber.w("Last.fm no respondió (similares) para %s (%s)", artist, it.javaClass.simpleName) }
            .getOrNull()

    private fun get(
        method: String,
        artist: String,
    ): String? {
        val url =
            URL(
                "https://ws.audioscrobbler.com/2.0/?method=$method&autocorrect=1&format=json" +
                    "&artist=" + URLEncoder.encode(artist, "UTF-8") + "&api_key=" + apiKey,
            )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
        }
        return try {
            if (conn.responseCode != 200) null else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchTags(artist: String): List<String>? =
        runCatching {
            val url =
                URL(
                    "https://ws.audioscrobbler.com/2.0/?method=artist.gettoptags&autocorrect=1&format=json" +
                        "&artist=" + URLEncoder.encode(artist, "UTF-8") + "&api_key=" + apiKey,
                )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
            }
            try {
                if (conn.responseCode != 200) return@runCatching emptyList<String>()
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val tags = JSONObject(body).optJSONObject("toptags")?.optJSONArray("tag") ?: return@runCatching emptyList()
                (0 until minOf(tags.length(), TOP_TAGS))
                    .map { tags.getJSONObject(it) }
                    .filter { it.optInt("count", 0) >= MIN_TAG_COUNT }
                    .map { it.optString("name") }
            } finally {
                conn.disconnect()
            }
        }.onFailure { Timber.w("Last.fm no respondió para %s (%s)", artist, it.javaClass.simpleName) }
            .getOrNull()
}
