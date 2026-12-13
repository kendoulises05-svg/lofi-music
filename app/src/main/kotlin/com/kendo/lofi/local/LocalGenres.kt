package com.kendo.lofi.local

import android.content.Context
import com.kendo.lofi.data.Genres
import com.kendo.lofi.download.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File

/**
 * El género de cada canción del teléfono, para TELÉFONO › géneros. Sale, en orden, de: la etiqueta del archivo
 * (las descargas de Lofi la llevan), lo que se anotó al bajarla, o Last.fm (una por una, y se guarda).
 */
object LocalGenres {
    private const val FILE = "local_genres.json"

    private val mutableKnown = MutableStateFlow<Map<String, String>>(emptyMap())

    /** uri → género ya clasificado con Last.fm. */
    val known: StateFlow<Map<String, String>> = mutableKnown.asStateFlow()

    private val mutableWorking = MutableStateFlow(false)

    /** ¿Está clasificando ahora? (para «clasificando 12 de 40…») */
    val working: StateFlow<Boolean> = mutableWorking.asStateFlow()
    private val lock = Mutex()
    private var loaded = false

    /** El género de [song] si ya se sabe; null = falta clasificarla. */
    fun of(
        song: LocalSong,
        known: Map<String, String>,
        downloads: Map<String, String>,
    ): String? = song.genre?.let(Genres::normalize) ?: downloads[song.uri] ?: known[song.uri]

    /** uri → género de lo descargado (lo anotado al bajarla). */
    fun fromDownloads(): Map<String, String> = Downloads.items.value.mapNotNull { d -> d.genre?.let { d.uri to it } }.toMap()

    /**
     * Clasifica con Last.fm las que no tienen género, de una en una (Last.fm guarda caché, así que la segunda
     * vez es al momento). Se detiene si se sale de la pestaña (la corrutina se cancela).
     */
    suspend fun classify(
        context: Context,
        songs: List<LocalSong>,
    ) {
        load(context)
        val downloads = fromDownloads()
        classifyMissing(context, songs.filter { of(it, mutableKnown.value, downloads) == null }.map { Triple(it.uri, it.artist, it.title) })
    }

    /** Lo mismo para Descargas: las de antes de 2.0 no se clasificaron al bajarlas. */
    suspend fun classifyDownloads(context: Context) {
        load(context)
        val missing = Downloads.items.value.filter { it.genre == null && it.uri !in mutableKnown.value }.distinctBy { it.uri }
        classifyMissing(context, missing.map { Triple(it.uri, it.artist, it.title) })
    }

    /** El género de una descarga: el anotado al bajarla o el que se clasificó después. */
    fun ofDownload(
        item: com.kendo.lofi.download.Downloaded,
        known: Map<String, String>,
    ): String = item.genre ?: known[item.uri] ?: Genres.UNKNOWN

    /** (uri, artista, título) sin género → Last.fm, de una en una. */
    private suspend fun classifyMissing(
        context: Context,
        missing: List<Triple<String, String, String>>,
    ) {
        if (!lock.tryLock()) return
        try {
            val todo = missing.filter { it.third.isNotBlank() }
            if (todo.isEmpty()) return
            mutableWorking.value = true
            todo.forEachIndexed { i, (uri, artist, title) ->
                val genre =
                    runCatching { Genres.lookup(context, artist, title).genre }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrDefault(Genres.UNKNOWN)
                mutableKnown.value = mutableKnown.value + (uri to genre)
                // Se guarda cada 10 por si se sale a la mitad
                if (i % 10 == 9 || i == todo.lastIndex) save(context)
            }
        } finally {
            mutableWorking.value = false
            lock.unlock()
        }
    }

    suspend fun load(context: Context) {
        if (loaded) return
        withContext(Dispatchers.IO) {
            val json = runCatching { JSONObject(File(context.filesDir, FILE).readText()) }.getOrDefault(JSONObject())
            mutableKnown.value = json.keys().asSequence().associateWith { json.getString(it) } + mutableKnown.value
            loaded = true
        }
    }

    private suspend fun save(context: Context) =
        withContext(Dispatchers.IO) {
            runCatching { File(context.filesDir, FILE).writeText(JSONObject(mutableKnown.value).toString()) }
                .onFailure { Timber.w("No se pudieron guardar los géneros: %s", it.message) }
        }
}
