package com.kendo.lofi.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Playlist propia: puede mezclar canciones de YouTube y del teléfono (como lofi de terminal). */
data class MyPlaylist(
    val id: String,
    val name: String,
    val songs: List<RecentSong>,
)

/** "Mis playlists": se guardan en el teléfono (my_playlists.json), no en la cuenta de YouTube. */
object MyPlaylists {
    private lateinit var file: File
    private val mutableAll = MutableStateFlow<List<MyPlaylist>>(emptyList())
    val all: StateFlow<List<MyPlaylist>> = mutableAll.asStateFlow()

    fun init(context: Context) {
        file = File(context.filesDir, "my_playlists.json")
        mutableAll.value =
            runCatching {
                val list = JSONArray(file.readText())
                List(list.length()) { i ->
                    val o = list.getJSONObject(i)
                    val songs = o.getJSONArray("songs")
                    MyPlaylist(o.getString("id"), o.getString("name"), List(songs.length()) { songs.getJSONObject(it).toRecentSong() })
                }
            }.getOrDefault(emptyList())
    }

    fun get(id: String) = mutableAll.value.firstOrNull { it.id == id }

    fun create(name: String): String {
        val id = UUID.randomUUID().toString()
        update(mutableAll.value + MyPlaylist(id, name.trim().ifEmpty { "Mi playlist" }, emptyList()))
        return id
    }

    fun rename(
        id: String,
        name: String,
    ) = edit(id) { it.copy(name = name.trim().ifEmpty { it.name }) }

    fun delete(id: String) = update(mutableAll.value.filterNot { it.id == id })

    /** Agrega al final las que no estén ya; devuelve cuántas entraron. */
    fun add(
        id: String,
        songs: List<RecentSong>,
    ): Int {
        var added = 0
        edit(id) { playlist ->
            val have = playlist.songs.mapTo(HashSet()) { it.id }
            val fresh = songs.filter { have.add(it.id) }
            added = fresh.size
            playlist.copy(songs = playlist.songs + fresh)
        }
        return added
    }

    fun remove(
        id: String,
        index: Int,
    ) = edit(id) { it.copy(songs = it.songs.filterIndexed { i, _ -> i != index }) }

    /** Quita de todas las playlists las canciones con esos ids (p. ej. archivos borrados del teléfono). */
    fun removeSongs(ids: Set<String>) = update(mutableAll.value.map { p -> p.copy(songs = p.songs.filterNot { it.id in ids }) })

    fun move(
        id: String,
        from: Int,
        to: Int,
    ) = edit(id) { playlist ->
        if (from !in playlist.songs.indices || to !in playlist.songs.indices) return@edit playlist
        val songs = playlist.songs.toMutableList()
        songs.add(to, songs.removeAt(from))
        playlist.copy(songs = songs)
    }

    private fun edit(
        id: String,
        change: (MyPlaylist) -> MyPlaylist,
    ) = update(mutableAll.value.map { if (it.id == id) change(it) else it })

    private fun update(list: List<MyPlaylist>) {
        mutableAll.value = list
        val json = JSONArray()
        list.forEach { p ->
            json.put(JSONObject().put("id", p.id).put("name", p.name).put("songs", JSONArray().apply { p.songs.forEach { put(it.toJson()) } }))
        }
        runCatching { file.writeText(json.toString()) }
    }
}
