package com.kendo.lofi.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Una cola que sonó (álbum, playlist, radio, búsqueda…). */
data class QueueEntry(
    val title: String,
    val songs: List<RecentSong>,
    val startIndex: Int,
    val savedAt: Long,
)

/** Historial de Sonando: las últimas colas, para volver a ponerlas (como QueueHistory.kt del fork). */
object QueueHistory {
    private const val KEY = "queues"
    private const val LIMIT = 30
    private const val MIN_SONGS = 2
    private const val MAX_SONGS = 300

    private lateinit var prefs: SharedPreferences
    private val mutableEntries = MutableStateFlow<List<QueueEntry>>(emptyList())
    val entries: StateFlow<List<QueueEntry>> = mutableEntries.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("queue_history", Context.MODE_PRIVATE)
        mutableEntries.value = runCatching { decode(JSONArray(prefs.getString(KEY, "[]"))) }.getOrDefault(emptyList())
    }

    /** Guarda una cola; si empieza igual que una ya guardada, la reemplaza y la sube. */
    fun push(entry: QueueEntry) {
        if (entry.songs.size < MIN_SONGS) return
        @Suppress("NAME_SHADOWING")
        val entry = entry.copy(songs = entry.songs.take(MAX_SONGS))
        val key = entry.songs.take(5).map { it.id }
        val updated = (listOf(entry) + mutableEntries.value.filterNot { it.songs.take(5).map { s -> s.id } == key }).take(LIMIT)
        mutableEntries.value = updated
        prefs.edit { putString(KEY, encode(updated).toString()) }
    }

    /** Lo que sonaba al cerrar (cola, canción y posición), para retomarlo con ▶ desde el widget o audífonos. */
    fun saveResume(
        songs: List<RecentSong>,
        index: Int,
        positionMs: Long,
    ) {
        if (songs.isEmpty()) return
        val json =
            JSONObject()
                .put("index", index)
                .put("position", positionMs)
                .put("songs", JSONArray(songs.take(300).map { it.toJson() }))
        prefs.edit { putString("resume", json.toString()) }
    }

    fun resume(): Triple<List<RecentSong>, Int, Long>? =
        runCatching {
            val o = JSONObject(prefs.getString("resume", null) ?: return null)
            val songs = o.getJSONArray("songs").let { a -> List(a.length()) { a.getJSONObject(it).toRecentSong() } }
            Triple(songs, o.optInt("index").coerceIn(0, songs.lastIndex), o.optLong("position"))
        }.getOrNull()

    fun remove(entry: QueueEntry) {
        val updated = mutableEntries.value - entry
        mutableEntries.value = updated
        prefs.edit { putString(KEY, encode(updated).toString()) }
    }

    private fun encode(entries: List<QueueEntry>) =
        JSONArray(
            entries.map { e ->
                JSONObject()
                    .put("title", e.title)
                    .put("start", e.startIndex)
                    .put("at", e.savedAt)
                    .put("songs", JSONArray(e.songs.map { it.toJson() }))
            },
        )

    private fun decode(array: JSONArray) =
        List(array.length()) { i ->
            array.getJSONObject(i).let { o ->
                val songs = o.getJSONArray("songs")
                QueueEntry(
                    title = o.optString("title"),
                    songs = List(songs.length()) { songs.getJSONObject(it).toRecentSong() },
                    startIndex = o.optInt("start"),
                    savedAt = o.optLong("at"),
                )
            }
        }
}

fun RecentSong.toJson(): JSONObject =
    JSONObject().put("id", id).put("title", title).put("artist", artist).put("art", artworkUri.orEmpty()).put("dur", durationSeconds ?: 0)

fun JSONObject.toRecentSong() =
    RecentSong(
        id = getString("id"),
        title = optString("title"),
        artist = optString("artist"),
        artworkUri = optString("art").ifBlank { null },
        durationSeconds = optInt("dur").takeIf { it > 0 },
    )
