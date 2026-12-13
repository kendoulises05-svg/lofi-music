package com.kendo.lofi.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Una canción que sonó (para RECIENTES en la biblioteca). */
data class RecentSong(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUri: String?,
    val durationSeconds: Int?,
)

/** Búsquedas recientes y canciones que sonaron; solo en el teléfono. */
object Recents {
    private const val SEARCHES = "searches"
    private const val SONGS = "songs"
    private const val MAX_SEARCHES = 10
    private const val MAX_SONGS = 40

    private lateinit var prefs: SharedPreferences
    private val mutableSearches = MutableStateFlow<List<String>>(emptyList())
    private val mutableSongs = MutableStateFlow<List<RecentSong>>(emptyList())
    val searches: StateFlow<List<String>> = mutableSearches.asStateFlow()
    val songs: StateFlow<List<RecentSong>> = mutableSongs.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("recents", Context.MODE_PRIVATE)
        mutableSearches.value =
            runCatching { JSONArray(prefs.getString(SEARCHES, "[]")).let { a -> List(a.length()) { a.getString(it) } } }
                .getOrDefault(emptyList())
        mutableSongs.value =
            runCatching {
                JSONArray(prefs.getString(SONGS, "[]")).let { a ->
                    List(a.length()) { i ->
                        a.getJSONObject(i).run {
                            RecentSong(
                                id = getString("id"),
                                title = getString("title"),
                                artist = optString("artist"),
                                artworkUri = optString("art").ifBlank { null },
                                durationSeconds = optInt("dur").takeIf { it > 0 },
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
    }

    fun addSearch(query: String) {
        val q = query.trim().takeIf { it.isNotEmpty() } ?: return
        val updated = (listOf(q) + mutableSearches.value.filterNot { it.equals(q, ignoreCase = true) }).take(MAX_SEARCHES)
        mutableSearches.value = updated
        prefs.edit { putString(SEARCHES, JSONArray(updated).toString()) }
    }

    fun removeSearch(query: String) {
        val updated = mutableSearches.value - query
        mutableSearches.value = updated
        prefs.edit { putString(SEARCHES, JSONArray(updated).toString()) }
    }

    /** «✕ todo» en Buscar: se borran todas las búsquedas recientes. */
    fun clearSearches() {
        mutableSearches.value = emptyList()
        prefs.edit { putString(SEARCHES, "[]") }
    }

    fun addSong(song: RecentSong) {
        if (mutableSongs.value.firstOrNull()?.id == song.id) return
        val updated = (listOf(song) + mutableSongs.value.filterNot { it.id == song.id }).take(MAX_SONGS)
        mutableSongs.value = updated
        val json =
            JSONArray(
                updated.map {
                    JSONObject()
                        .put("id", it.id)
                        .put("title", it.title)
                        .put("artist", it.artist)
                        .put("art", it.artworkUri.orEmpty())
                        .put("dur", it.durationSeconds ?: 0)
                },
            )
        prefs.edit { putString(SONGS, json.toString()) }
    }
}
