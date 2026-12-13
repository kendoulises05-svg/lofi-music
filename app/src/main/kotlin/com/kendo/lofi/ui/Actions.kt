package com.kendo.lofi.ui

import com.kendo.lofi.download.DownloadTarget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.withoutBlockedGenres
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.data.Likes
import com.kendo.lofi.data.RecentSong
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.Titles
import com.kendo.lofi.download.DownloadRequest
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.playback.EXTRA_DURATION
import com.kendo.lofi.playback.toMediaItem
import com.kendo.lofi.playback.withPlayableUri
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.BrowseEndpoint
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint
import moe.rukamori.archivetune.innertube.models.YTItem

/** Páginas que se abren encima de las pestañas (Atrás regresa). */
sealed interface Page {
    data class Artist(val browseId: String, val name: String) : Page

    data class Album(val browseId: String, val title: String) : Page

    data class Playlist(val id: String, val title: String) : Page

    data class Mood(val title: String, val endpoint: BrowseEndpoint) : Page

    /** Descargas de una carpeta (o todas si es null). */
    data class Downloads(val folder: String?) : Page

    /** Biblioteca de la cuenta: artistas, álbumes o playlists (browseId de YouTube Music). */
    data class Library(val title: String, val browseId: String) : Page

    /** Géneros y moods de YouTube Music (sin las categorías bloqueadas). */
    data object Moods : Page

    /** Ajustes: la rejilla de secciones (null) o una sección abierta. */
    data class Settings(val section: SettingsSection? = null) : Page

    /** TELÉFONO estilo Stellio, abierto en una pestaña. */
    data class Phone(val tab: PhoneTab) : Page

    data object MyPlaylists : Page

    data class MyPlaylist(val id: String) : Page
}

/** Pila de páginas abiertas. */
class Navigator {
    var stack by mutableStateOf<List<Page>>(emptyList())
        private set

    fun open(page: Page) {
        stack = stack + page
    }

    fun back() {
        stack = stack.dropLast(1)
    }

    fun clear() {
        stack = emptyList()
    }
}

/** Lo que se puede hacer con algo de YouTube desde cualquier pantalla. */
class Actions(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: PlayerConnection,
    private val nav: Navigator,
    private val menu: MenuHost,
    private val onMessage: (String) -> Unit,
) {
    /** Aviso flotante de abajo. */
    fun notify(text: String) = onMessage(text)

    fun play(item: YTItem) {
        if (item is SongItem) return player.play(listOf(item.toMediaItem()), title = "radio de ${Titles.clean(item.title)}")
        scope.launch {
            songsFor(item)
                .onSuccess { songs ->
                    if (songs.isEmpty()) onMessage("Nada que reproducir") else player.play(songs.map { it.toMediaItem() }, title = queueTitle(item))
                }
                .onFailure { onMessage("No se pudo abrir: ${it.message}") }
        }
    }

    /** Una lista ya cargada (álbum, playlist, top del artista) desde la canción elegida. */
    fun playList(
        songs: List<SongItem>,
        startIndex: Int,
        title: String? = null,
    ) = player.play(songs.map { it.toMediaItem() }, startIndex, title)

    fun shuffle(item: YTItem) {
        val endpoint = (item as? ArtistItem)?.shuffleEndpoint ?: (item as? PlaylistItem)?.shuffleEndpoint
        if (endpoint == null) return play(item)
        scope.launch {
            YouTube
                .next(endpoint)
                .map { it.items.withoutBlockedGenres(context) }
                .onSuccess { songs -> player.play(songs.map { it.toMediaItem() }, title = "${item.title} · aleatorio") }
                .onFailure { onMessage("No se pudo abrir: ${it.message}") }
        }
    }

    private fun queueTitle(item: YTItem) =
        when (item) {
            is ArtistItem -> "radio de ${item.title}"
            else -> item.title
        }

    fun queue(item: YTItem) {
        if (item is SongItem) {
            player.addToQueue(listOf(item.toMediaItem()))
            onMessage("+ cola: ${item.title}")
            return
        }
        scope.launch {
            songsFor(item)
                .onSuccess { songs ->
                    player.addToQueue(songs.map { it.toMediaItem() })
                    onMessage("${songs.size} a la cola")
                }.onFailure { onMessage("No se pudo agregar: ${it.message}") }
        }
    }

    /** Radio: la canción sola en la cola; el servicio la continúa con `next`. */
    fun radio(song: SongItem) {
        player.play(listOf(song.toMediaItem()), title = "radio de ${Titles.clean(song.title)}")
        onMessage("◎ radio de ${song.title}")
    }

    fun open(item: YTItem) {
        when (item) {
            is ArtistItem -> nav.open(Page.Artist(item.id, item.title))
            is AlbumItem -> nav.open(Page.Album(item.browseId, item.title))
            is PlaylistItem -> nav.open(Page.Playlist(item.id.removePrefix("VL"), item.title))
            is SongItem -> item.album?.let { nav.open(Page.Album(it.id, it.name)) }
            else -> Unit
        }
    }

    fun openPage(page: Page) = nav.open(page)

    /** Vuelve a leer "Música que me gusta" (pestaña me gusta de RED). */
    fun refreshLikes() {
        scope.launch { Likes.refresh() }
    }

    fun openArtistOf(song: SongItem) {
        song.artists.firstOrNull { it.id != null }?.let { nav.open(Page.Artist(it.id!!, it.name)) }
    }

    fun showMenu(item: YTItem) {
        val actions =
            buildList {
                add(MenuAction("▶ reproducir") { play(item) })
                add(MenuAction("+ agregar a la cola") { queue(item) })
                if (item is SongItem) {
                    add(MenuAction("⇥ reproducir a continuación") {
                        player.playNext(listOf(item.toMediaItem()))
                        onMessage("⇥ a continuación: ${item.title}")
                    })
                    add(MenuAction("◎ radio de esta canción") { radio(item) })
                    add(MenuAction("≡ agregar a playlist") { PlaylistPicker.open(listOf(item.toMediaItem().toRecentSong()), item.title) })
                    if (AuthStore.account.value != null) {
                        val liked = item.id in Likes.ids.value
                        add(MenuAction(if (liked) "♥\uFE0E quitar de me gusta" else "♡ me gusta") { scope.launch { Likes.toggle(item.id, item.title, item.artists.firstOrNull()?.name) } })
                    }
                    if (item.artists.any { it.id != null }) add(MenuAction("→ ir al artista") { openArtistOf(item) })
                    item.album?.let { add(MenuAction("→ ir al álbum") { open(item) }) }
                    add(MenuAction(if (Downloads.isDownloaded(item.id)) "✓ descargada" else "↓ descargar") { download(item) })
                } else {
                    add(MenuAction("→ ver") { open(item) })
                    if (item is AlbumItem || item is PlaylistItem) add(MenuAction("↓ descargar todo") { download(item) })
                }
            }
        menu.show(item.title, item.subtitle(), *actions.toTypedArray())
    }

    /** Descarga una canción, o todo un álbum o playlist (en una carpeta con su nombre). */
    fun download(item: YTItem) {
        if (item is SongItem) return downloadSongs(listOf(item), null)
        onMessage("↓ preparando ${item.title}…")
        scope.launch {
            runCatching {
                when (item) {
                    is AlbumItem -> YouTube.album(item.browseId).getOrThrow().songs
                    is PlaylistItem -> allPlaylistSongs(item.id.removePrefix("VL"))
                    else -> songsFor(item).getOrThrow()
                }.withoutBlockedGenres(context)
            }.onSuccess { downloadSongs(it, item.title) }
                .onFailure { onMessage("No se pudo descargar: ${it.message}") }
        }
    }

    /** Toda la playlist: YouTube la da de 100 en 100 (antes «descargar todo» bajaba solo las primeras 100). */
    private suspend fun allPlaylistSongs(id: String): List<SongItem> {
        val first = YouTube.playlist(id).getOrThrow()
        val songs = first.songs.toMutableList()
        var continuation = first.songsContinuation ?: first.continuation
        var pages = 0
        while (continuation != null && pages++ < 40) {
            val next = YouTube.playlistContinuation(continuation, id).getOrNull() ?: break
            songs += next.songs
            continuation = next.continuation
        }
        return songs.distinctBy { it.id }
    }

    /**
     * Mixto (lienzo fila 15): una canción suelta baja directo a <carpeta>/Canciones con el aviso de abajo;
     * un álbum o playlist ([collection]) pregunta antes a dónde (se apaga en Ajustes › descargas).
     */
    fun downloadSongs(
        songs: List<SongItem>,
        collection: String?,
    ) {
        val requests = songs.map { it.toDownloadRequest() }
        val start = Settings.defaultTarget(collection)
        if (collection != null && Settings.askForAlbums.value) {
            DownloadUi.ask = DownloadAsk(collection, songs.size, start) { startDownload(requests, it) }
        } else {
            startDownload(requests, start)
        }
    }

    private fun startDownload(
        requests: List<DownloadRequest>,
        target: DownloadTarget,
    ) {
        val ids = Downloads.enqueue(requests, target)
        when {
            ids.isEmpty() -> onMessage(if (requests.size == 1) "Ya estaba descargada" else "Ya estaban las ${requests.size}")
            else -> {
                DownloadUi.started(ids, target)
                if (ids.size < requests.size) onMessage("${requests.size - ids.size} ya estaban descargadas")
            }
        }
    }

    // --- la canción que suena (menú ⋮ de Sonando) -------------------------------------

    private fun isYouTube(id: String?) = id != null && !id.startsWith("content://")

    /** RADIO desde lo que suena: la canción sigue sin reiniciarse y detrás llegan similares. */
    fun radioFromCurrent() {
        player.currentId?.takeIf(::isYouTube) ?: return onMessage("La radio es para canciones de RED")
        val title = player.current?.title?.toString().orEmpty()
        player.keepOnlyCurrent("radio de $title")
        onMessage("◎ radio de $title: buscando similares…")
    }

    /** Compartir el enlace de YouTube Music (o solo el nombre si es del teléfono). */
    fun shareCurrent() {
        val meta = player.current ?: return
        val id = player.currentId
        val text =
            buildString {
                append(meta.title)
                meta.artist?.let { append(" — ").append(it) }
                if (isYouTube(id)) append("\nhttps://music.youtube.com/watch?v=").append(id)
            }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Descargar lo que suena (directo a <carpeta>/Canciones, con el aviso de abajo). */
    fun downloadCurrent() {
        val id = player.currentId?.takeIf(::isYouTube) ?: return onMessage("Ya está en el teléfono")
        val meta = player.current ?: return
        startDownload(
                listOf(
                    DownloadRequest(
                        id = id,
                        title = meta.title?.toString().orEmpty(),
                        artist = meta.artist?.toString().orEmpty(),
                        album = meta.albumTitle?.toString(),
                        artworkUrl = meta.artworkUri?.toString(),
                        durationSeconds = (player.durationMs / 1000).toInt().takeIf { it > 0 },
                    ),
                ),
                Settings.defaultTarget(),
            )
    }

    /** "+ playlist": Mis playlists (mezcladas) o, si es de YouTube, una de tu cuenta. */
    fun addCurrentToPlaylist() {
        val item = player.queue.getOrNull(player.currentIndex) ?: return
        PlaylistPicker.open(listOf(item.toRecentSong()), item.mediaMetadata.title?.toString().orEmpty())
    }

    /** Agrega canciones de YouTube a una playlist de tu cuenta. */
    fun addToAccountPlaylist(
        playlist: PlaylistItem,
        videoIds: List<String>,
    ) {
        scope.launch {
            var added = 0
            videoIds.forEach { id -> if (YouTube.addToPlaylist(playlist.id.removePrefix("VL"), id).isSuccess) added++ }
            onMessage(if (added == videoIds.size) "+ ${playlist.title}" else "Se agregaron $added de ${videoIds.size} a ${playlist.title}")
        }
    }

    /** La canción completa de YouTube (con ids de artista y álbum), que el MediaItem no guarda. */
    private suspend fun currentSong(): SongItem? {
        val id = player.currentId?.takeIf(::isYouTube) ?: return null
        return YouTube.next(WatchEndpoint(videoId = id)).getOrNull()?.items?.firstOrNull { it.id == id }
    }

    fun openCurrentArtist(onOpened: () -> Unit) {
        scope.launch {
            val song = currentSong()?.takeIf { s -> s.artists.any { it.id != null } } ?: return@launch onMessage("No encontré al artista")
            openArtistOf(song)
            onOpened()
        }
    }

    fun openCurrentAlbum(onOpened: () -> Unit) {
        scope.launch {
            val album = currentSong()?.album ?: return@launch onMessage("Esta canción no tiene álbum")
            nav.open(Page.Album(album.id, album.name))
            onOpened()
        }
    }

    /** "No recomendar este artista": se bloquea como los géneros bloqueados y se salta la canción. */
    fun blockCurrentArtist() {
        val artist = player.current?.artist?.toString()?.substringBefore(", ")?.trim().orEmpty()
        if (artist.isBlank()) return
        Settings.blockArtist(artist)
        GenreBlock.addBlockedArtists(listOf(artist))
        // Fuera de la cola lo que quede de ese artista
        player.queue
            .withIndex()
            .filter { (i, item) -> i > player.currentIndex && GenreBlock.isBlockedArtist(item.mediaMetadata.artist?.toString()) }
            .map { it.index }
            .sortedDescending()
            .forEach(player::removeAt)
        player.next()
        onMessage("⊘ no se recomendará $artist (Ajustes para deshacer)")
    }

    /** Las canciones de un álbum, playlist o artista (radio), ya sin géneros bloqueados. */
    private suspend fun songsFor(item: YTItem): Result<List<SongItem>> {
        val endpoint =
            when (item) {
                is SongItem -> return Result.success(listOf(item))
                is AlbumItem -> WatchEndpoint(playlistId = item.playlistId)
                is PlaylistItem -> item.playEndpoint ?: WatchEndpoint(playlistId = item.id.removePrefix("VL"))
                is ArtistItem -> item.radioEndpoint ?: item.shuffleEndpoint ?: item.playEndpoint
                else -> null
            } ?: return Result.failure(IllegalStateException("no se puede reproducir"))
        return YouTube.next(endpoint).map { it.items.withoutBlockedGenres(context) }
    }
}

fun YTItem.icon() =
    when (this) {
        is SongItem -> "♪"
        is AlbumItem -> "◉"
        is PlaylistItem -> "≡"
        is ArtistItem -> "◆"
        else -> "·"
    }

fun YTItem.subtitle(): String? =
    when (this) {
        is SongItem -> artists.joinToString(", ") { Titles.cleanArtist(it.name) }
        is AlbumItem -> listOfNotNull(artists?.joinToString(", ") { it.name }, year?.toString()).joinToString(" · ")
        is PlaylistItem -> author?.name
        is ArtistItem -> monthlyListenerCountText ?: subscriberCountText
        else -> null
    }

fun YTItem.detail(): String =
    when (this) {
        is SongItem -> formatSeconds(duration)
        is AlbumItem -> "álbum"
        is PlaylistItem -> songCountText.orEmpty()
        is ArtistItem -> "artista"
        else -> ""
    }

fun RecentSong.toMediaItem(): MediaItem =
    MediaItem
        .Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata
                .Builder()
                .setTitle(title)
                .setArtist(artist)
                .setArtworkUri(artworkUri?.toUri())
                .setExtras(Bundle().apply { durationSeconds?.let { putInt(EXTRA_DURATION, it) } })
                .build(),
        ).build()
        .withPlayableUri()

/**
 * Fila de algo de YouTube. Canciones: toque reproduce (o selecciona, ver [ItemRow]), deslizar a la derecha
 * la manda a la cola y a la izquierda pone su radio. Artistas, álbumes y playlists: un toque abre su página.
 * Mantener abre el menú.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YTItemRow(
    item: YTItem,
    selected: Boolean,
    player: PlayerConnection,
    actions: Actions,
    onSelect: () -> Unit,
    onDoubleClick: () -> Unit = { actions.play(item) },
    icon: String = item.icon(),
    marks: String = "",
    showArt: Boolean = true,
) {
    val row: @Composable () -> Unit = {
        ItemRow(
            icon = icon,
            title = if (item is SongItem) Titles.clean(item.title) else item.title,
            subtitle = item.subtitle(),
            detail = listOf(marks, item.detail()).filter(String::isNotEmpty).joinToString("  "),
            selected = selected,
            art = if (showArt) item.thumbnail ?: "" else null,
            nowPlaying = item is SongItem && item.id == player.currentId,
            isPlaying = player.isPlaying,
            song = item is SongItem,
            likedArt = item is PlaylistItem && item.id.removePrefix("VL") == "LM",
            onClick = { if (item is SongItem) onSelect() else actions.open(item) },
            onDoubleClick = onDoubleClick,
            onLongClick = {
                onSelect()
                actions.showMenu(item)
            },
        )
    }
    if (item !is SongItem) return row()
    val state =
        rememberSwipeToDismissBoxState(
            confirmValueChange = { value ->
                when (value) {
                    SwipeToDismissBoxValue.StartToEnd -> actions.queue(item)
                    SwipeToDismissBoxValue.EndToStart -> actions.radio(item)
                    SwipeToDismissBoxValue.Settled -> Unit
                }
                false // la fila regresa a su lugar
            },
            positionalThreshold = { it * 0.35f },
        )
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            // Solo se dibuja mientras se desliza: la fila es transparente y si no el "◎ radio" se ve encima de la duración.
            if (state.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
            val toQueue = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Row(
                Modifier.fillMaxSize().background(Ctos.Selection).padding(horizontal = 16.dp),
                horizontalArrangement = if (toQueue) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (toQueue) "+ cola" else "◎ radio", color = Ctos.Cyan, fontSize = 13.sp)
            }
        },
    ) { row() }
}

fun SongItem.toDownloadRequest() =
    DownloadRequest(
        id = id,
        title = title,
        artist = artists.joinToString(", ") { it.name },
        album = album?.name,
        artworkUrl = thumbnail,
        durationSeconds = duration,
    )
