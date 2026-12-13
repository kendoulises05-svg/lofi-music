package com.kendo.lofi.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.kendo.lofi.lastfm.LastFm
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import timber.log.Timber

/** ♡ ME GUSTA: las canciones de "Música que me gusta" (LM) de tu cuenta. */
object Likes {
    private const val MAX_PAGES = 40
    private val mutableIds = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = mutableIds.asStateFlow()
    private val mutableSongs = MutableStateFlow<List<SongItem>?>(null)

    /** Las canciones en el orden de YouTube (la más reciente primero); null mientras no se lee. */
    val songs: StateFlow<List<SongItem>?> = mutableSongs.asStateFlow()

    /** Lee "Música que me gusta" completa (por páginas). */
    suspend fun refresh() {
        val first = YouTube.playlist("LM").getOrElse {
            Timber.w("No se pudo leer Música que me gusta (%s)", it.javaClass.simpleName)
            return
        }
        val songs = first.songs.toMutableList()
        var continuation = first.songsContinuation ?: first.continuation
        var pages = 0
        while (continuation != null && pages++ < MAX_PAGES) {
            val page = YouTube.playlistContinuation(continuation, "LM").getOrNull() ?: break
            songs += page.songs
            continuation = page.continuation
        }
        mutableIds.value = songs.mapTo(mutableSetOf()) { it.id }
        mutableSongs.value = songs.distinctBy { it.id }
    }

    /** Marca o quita el ♡ en tu cuenta. Cambia al instante y se revierte si YouTube falla. */
    suspend fun toggle(
        videoId: String,
        title: String? = null,
        artist: String? = null,
    ): Boolean {
        val liked = videoId !in mutableIds.value
        mutableIds.value = if (liked) mutableIds.value + videoId else mutableIds.value - videoId
        val result = YouTube.likeVideo(videoId, liked)
        if (result.isFailure) {
            mutableIds.value = if (liked) mutableIds.value - videoId else mutableIds.value + videoId
            return false
        }
        // ♥ también en Last.fm (si está conectado y la opción está activa)
        val song = mutableSongs.value?.firstOrNull { it.id == videoId }
        val name = title ?: song?.title
        val by = artist ?: song?.artists?.firstOrNull()?.name
        if (name != null && by != null) LastFm.setLoved(Titles.cleanArtist(by), Titles.clean(name), liked)
        return true
    }

    fun clear() {
        mutableIds.value = emptySet()
        mutableSongs.value = null
    }
}
