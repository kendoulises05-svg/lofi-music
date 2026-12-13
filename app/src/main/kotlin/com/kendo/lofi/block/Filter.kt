package com.kendo.lofi.block

import android.content.Context
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/**
 * Quita géneros bloqueados: primero por palabras y artistas conocidos (GenreBlock), luego pregunta
 * a Last.fm por los artistas nuevos (GenreTagChecker, con caché) y vuelve a filtrar.
 * Usar en todo lo que llega de YouTube: búsqueda, colas, radio.
 */
suspend fun <T : YTItem> List<T>.withoutBlockedGenres(context: Context): List<T> {
    val firstPass = filterNot(GenreBlock::isBlocked)
    val artists = firstPass.flatMap { it.artistNames() }
    if (artists.isNotEmpty()) GenreTagChecker.checkArtists(context, artists)
    return firstPass.filterNot(GenreBlock::isBlocked)
}

/**
 * Como [withoutBlockedGenres], pero entrega por partes: primero lo de artistas ya revisados
 * (al instante) y luego lo demás conforme responde Last.fm, de [chunkSize] en [chunkSize].
 */
suspend fun <T : YTItem> List<T>.withoutBlockedGenresInChunks(
    context: Context,
    chunkSize: Int = 5,
    onAllowed: suspend (List<T>) -> Unit,
) {
    val firstPass = filterNot(GenreBlock::isBlocked)
    val (known, unknown) =
        firstPass.partition { item -> item.artistNames().let { it.isNotEmpty() && it.all(GenreTagChecker::isKnownAllowed) } }
    if (known.isNotEmpty()) onAllowed(known)
    unknown.chunked(chunkSize).forEach { chunk ->
        GenreTagChecker.checkArtists(context, chunk.flatMap { it.artistNames() })
        chunk.filterNot(GenreBlock::isBlocked).takeIf { it.isNotEmpty() }?.let { onAllowed(it) }
    }
}

/**
 * Sin red: lo que ya se sabe que no es un género bloqueado (artistas revisados antes en Last.fm
 * o de confianza, como el artista de la página que se está viendo).
 */
fun <T : YTItem> List<T>.knownSafe(trustedArtists: Set<String> = emptySet()): List<T> {
    val trusted = trustedArtists.map(GenreBlock::normalize).toSet()
    return filterNot(GenreBlock::isBlocked).filter { item ->
        item.artistNames().let { names ->
            names.isNotEmpty() && names.all { GenreBlock.normalize(it) in trusted || GenreTagChecker.isKnownAllowed(it) }
        }
    }
}

private fun YTItem.artistNames(): List<String> =
    when (this) {
        is SongItem -> artists.map { it.name }
        is AlbumItem -> artists.orEmpty().map { it.name }
        is ArtistItem -> listOf(title)
        is PlaylistItem -> emptyList() // el autor de una playlist no dice su género
        else -> emptyList()
    }
