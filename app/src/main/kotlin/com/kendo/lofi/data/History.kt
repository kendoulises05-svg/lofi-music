package com.kendo.lofi.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Una escucha (para Estadísticas), como history.jsonl de lofi de terminal. */
data class Play(
    val ts: Long,
    val id: String,
    val title: String,
    val artist: String,
    val genre: String,
    val moods: List<String>,
    val seconds: Int,
    val art: String? = null,
)

/** Historial de escucha en el teléfono: una línea JSON por canción escuchada. */
object History {
    private const val FILE = "history.jsonl"
    private val mutex = Mutex()

    suspend fun record(
        context: Context,
        play: Play,
    ) = withContext(Dispatchers.IO) {
        val line =
            JSONObject()
                .put("ts", play.ts)
                .put("id", play.id)
                .put("title", play.title)
                .put("artist", play.artist)
                .put("genre", play.genre)
                .put("moods", JSONArray(play.moods))
                .put("seconds", play.seconds)
                .put("art", play.art.orEmpty())
                .toString()
        mutex.withLock { File(context.filesDir, FILE).appendText(line + "\n") }
    }

    /** Actualiza los segundos escuchados de una escucha ya guardada (al terminar la canción). */
    suspend fun updateSeconds(
        context: Context,
        ts: Long,
        id: String,
        seconds: Int,
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(context.filesDir, FILE)
            if (!file.isFile) return@withLock
            val lines = file.readLines()
            val index = lines.indexOfLast { line -> runCatching { JSONObject(line).let { it.getLong("ts") == ts && it.optString("id") == id } }.getOrDefault(false) }
            if (index < 0) return@withLock
            val updated = lines.toMutableList()
            updated[index] = JSONObject(lines[index]).put("seconds", seconds).toString()
            file.writeText(updated.joinToString("\n", postfix = "\n"))
        }
    }

    /** Escuchas de los últimos [days] días (todas si es null). */
    suspend fun plays(
        context: Context,
        days: Int? = null,
    ): List<Play> =
        withContext(Dispatchers.IO) {
            val since = days?.let { System.currentTimeMillis() / 1000 - it * 86_400L } ?: 0L
            val file = File(context.filesDir, FILE)
            if (!file.isFile) return@withContext emptyList()
            mutex.withLock { file.readLines() }.mapNotNull { line ->
                runCatching {
                    JSONObject(line).run {
                        Play(
                            ts = getLong("ts"),
                            id = optString("id"),
                            title = optString("title"),
                            artist = optString("artist"),
                            genre = optString("genre", Genres.UNKNOWN),
                            moods = optJSONArray("moods")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
                            seconds = optInt("seconds"),
                            art = optString("art").ifBlank { null },
                        )
                    }
                }.getOrNull()?.takeIf { it.ts >= since }
            }
        }
}
