package com.kendo.lofi.data

import android.content.Context
import androidx.core.content.edit
import com.kendo.lofi.block.withoutBlockedGenres
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import org.json.JSONArray

/**
 * Descubrir: ~30 canciones que nunca has escuchado, sacadas de las radios de lo que escuchas
 * y te gusta. Primero de artistas que no conoces y como mucho 2 por artista (recs.py `discoveries`).
 */
object Discover {
    private const val LIMIT = 30
    private const val MAX_PER_ARTIST = 2
    private const val MAX_SECONDS = 10 * 60
    private const val REMEMBER = 600

    /** Una tanda nueva; vacía si aún no hay historial ni me gusta para sembrar. */
    suspend fun batch(context: Context): List<SongItem> {
        val plays = History.plays(context)
        if (Likes.ids.value.isEmpty()) Likes.refresh()
        val liked = Likes.ids.value
        val discovered = discovered(context)
        val known = plays.map { it.id }.toSet() + liked + discovered
        val knownArtists = plays.map { mainArtist(it.artist) }.filter(String::isNotBlank).toSet()

        // Semillas: lo que escuchaste últimamente y algunos de tus me gusta, al azar cada vez
        val recent = plays.takeLast(300).asReversed().map { it.id }.filterNot { it.startsWith("content://") }.distinct()
        val seeds = recent.shuffled().take(5).toMutableList()
        seeds += (liked - seeds.toSet()).shuffled().take(8 - seeds.size)
        if (seeds.isEmpty()) return emptyList()

        val radios =
            coroutineScope {
                seeds
                    .map { seed -> async { YouTube.next(WatchEndpoint(videoId = seed)).getOrNull()?.items?.drop(1).orEmpty() } }
                    .awaitAll()
            }
        // Una de cada radio por turnos: así no salen 30 canciones parecidas a la misma semilla
        val fresh = mutableListOf<SongItem>()
        val familiar = mutableListOf<SongItem>()
        val seen = mutableSetOf<String>()
        val perArtist = mutableMapOf<String, Int>()
        for (i in 0 until (radios.maxOfOrNull { it.size } ?: 0)) {
            for (radio in radios) {
                val song = radio.getOrNull(i) ?: continue
                val artist = mainArtist(song.artists.firstOrNull()?.name.orEmpty())
                if (song.id in known || song.id in seen || (perArtist[artist] ?: 0) >= MAX_PER_ARTIST) continue
                if ((song.duration ?: 0) > MAX_SECONDS) continue // mixes y directos de horas
                seen += song.id
                perArtist[artist] = (perArtist[artist] ?: 0) + 1
                (if (artist in knownArtists) familiar else fresh) += song
            }
        }
        val songs = (fresh + familiar).withoutBlockedGenres(context).take(LIMIT)
        remember(context, songs.map { it.id })
        return songs
    }

    private fun mainArtist(artist: String) = artist.substringBefore(", ").trim().lowercase()

    private fun discovered(context: Context): Set<String> =
        prefs(context).getString("ids", "[]")!!.let { JSONArray(it) }.let { a -> List(a.length()) { a.getString(it) }.toSet() }

    /** Guarda lo sugerido (las últimas 600) para que la próxima vez salgan otras. */
    private fun remember(
        context: Context,
        ids: List<String>,
    ) {
        val old = discovered(context).filterNot { it in ids }
        prefs(context).edit { putString("ids", JSONArray((old + ids).takeLast(REMEMBER)).toString()) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("discover", Context.MODE_PRIVATE)
}
