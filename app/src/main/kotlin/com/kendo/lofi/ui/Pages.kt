package com.kendo.lofi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import com.kendo.lofi.data.Likes
import com.kendo.lofi.download.Downloads
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.knownSafe
import com.kendo.lofi.block.withoutBlockedGenres
import com.kendo.lofi.block.withoutBlockedGenresInChunks
import com.kendo.lofi.ui.theme.Ctos
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.pages.ArtistPage
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/** La página de arriba de la pila, a pantalla completa. */
@Composable
fun PageHost(
    page: Page,
    player: PlayerConnection,
    actions: Actions,
    menu: MenuHost,
    phoneSearch: PhoneSearch,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    // El ◀ / ≡ y el título están en la barra de arriba (una sola barra)
    Column(
        Modifier
            .fillMaxSize()
            // Se queda con los toques que no son de nadie: no deben llegar a las pestañas escondidas debajo
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {}
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Box(Modifier.weight(1f)) {
            when (page) {
                is Page.Artist -> ArtistPageScreen(page, player, actions)
                is Page.Album -> SongListPage("album:${page.browseId}", player, actions, albumPager(page.browseId))
                is Page.Playlist -> SongListPage("playlist:${page.id}", player, actions, playlistPager(page.id))
                is Page.Mood -> MoodPageScreen(page, player, actions)
                is Page.Downloads -> DownloadsPage(page.folder, player, menu)
                is Page.Library -> LibraryListPage(page, player, actions)
                Page.Moods -> MoodsListPage(actions)
                is Page.Settings -> SettingsPage(page.section, actions)
                is Page.Phone -> PhoneScreen(page.tab, player, menu, phoneSearch)
                Page.MyPlaylists -> MyPlaylistsPage(player, actions, menu)
                is Page.MyPlaylist -> MyPlaylistPage(page, player, menu)
            }
        }
    }
}

/** Encabezado de una página: imagen, nombre, detalle y botones. */
data class PageHeader(
    val title: String,
    val subtitle: String?,
    val image: String?,
    val round: Boolean = false,
    val liked: Boolean = false,
    /** Cuántas dice YouTube que tiene (cuenta también las que ya no están disponibles). */
    val total: Int? = null,
)

private data class SongList(
    val header: PageHeader,
    val songs: List<SongItem>,
    /** Ya llegaron todas las páginas y Last.fm revisó a todos los artistas. */
    val complete: Boolean = false,
    /** Las que se quitaron por géneros bloqueados (para que la cuenta cuadre con la de YouTube). */
    val hidden: Int = 0,
    /** Las que YouTube cuenta pero ya no entrega (borradas, privadas o bloqueadas en tu país). */
    val unavailable: Int = 0,
)

/** Carga un álbum o playlist por páginas: [onPage] recibe el encabezado y cada página de canciones. */
private typealias SongPager = suspend (onPage: suspend (PageHeader, List<SongItem>) -> Unit) -> Result<Unit>

private fun albumPager(browseId: String): SongPager =
    { onPage ->
        YouTube.album(browseId).map { page ->
            onPage(
                PageHeader(
                    page.album.title,
                    listOfNotNull(page.album.artists?.joinToString(", ") { it.name }, page.album.year?.toString(), songCount(page.songs.size))
                        .joinToString(" · "),
                    hiResArtwork(page.album.thumbnail),
                ),
                page.songs,
            )
        }
    }

private fun playlistPager(id: String): SongPager =
    { onPage ->
        YouTube.playlist(id).mapCatching { page ->
            val header =
                PageHeader(
                    page.playlist.title,
                    listOfNotNull(page.playlist.author?.name, page.playlist.songCountText).joinToString(" · "),
                    // "Música que me gusta": carátula propia en vez del pulgar de YouTube
                    if (id == "LM") null else hiResArtwork(page.playlist.thumbnail),
                    liked = id == "LM",
                    total = page.playlist.songCountText?.filter(Char::isDigit)?.toIntOrNull(),
                )
            onPage(header, page.songs)
            // Las playlists grandes (p. ej. Música que me gusta) vienen de 100 en 100
            var continuation = page.songsContinuation ?: page.continuation
            var pages = 0
            while (continuation != null && pages++ < MAX_PLAYLIST_PAGES) {
                val next = YouTube.playlistContinuation(continuation, id).getOrNull() ?: break
                onPage(header, next.songs)
                continuation = next.continuation
            }
        }
    }

private const val MAX_PLAYLIST_PAGES = 30

/** Carga algo de YouTube mostrando el spinner; null mientras carga. */
@Composable
internal fun <T> rememberLoad(
    key: Any,
    load: suspend () -> Result<T>,
): Result<T>? =
    produceState<Result<T>?>(null, key) { value = load() }.value

@Composable
private fun Header(
    header: PageHeader,
    buttons: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (header.liked) {
            LikedArt(Modifier.size(88.dp))
        } else {
            Box(Modifier.size(88.dp).border(1.dp, Ctos.Border, Ctos.shape).background(Ctos.Surface, Ctos.shape), contentAlignment = Alignment.Center) {
                Text(if (header.round) "◆" else "◉", color = Ctos.TextDim, fontSize = 24.sp)
                header.image?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
        }
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(header.title, color = Ctos.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            header.subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Ctos.TextDim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) { buttons() }
}

/**
 * Álbum o playlist: encabezado y canciones numeradas; doble toque reproduce desde esa.
 * Se muestra al instante lo de artistas ya revisados y lo demás conforme Last.fm confirma.
 */
@Composable
private fun SongListPage(
    key: String,
    player: PlayerConnection,
    actions: Actions,
    pager: SongPager,
) {
    val context = LocalContext.current
    val result =
        produceState<Result<SongList>?>(null, key) {
            var header: PageHeader? = null
            val all = mutableListOf<SongItem>()
            val allowed = mutableSetOf<String>()
            val pending = mutableListOf<SongItem>()
            fun emit(complete: Boolean = false) {
                header?.let { h ->
                    val shown = all.filter { it.id in allowed }
                    val loaded = all.distinctBy { it.id }.size
                    value =
                        Result.success(
                            SongList(
                                h, shown, complete,
                                hidden = if (complete) loaded - shown.distinctBy { it.id }.size else 0,
                                unavailable = if (complete) ((h.total ?: loaded) - loaded).coerceAtLeast(0) else 0,
                            ),
                        )
                }
            }
            val loaded =
                pager { h, songs ->
                    header = h
                    all += songs
                    // En un álbum, su propio artista es de confianza
                    val trusted = if (key.startsWith("album:")) songs.flatMap { s -> s.artists.map { it.name } }.toSet() else emptySet()
                    val safe = songs.knownSafe(trusted)
                    safe.mapTo(allowed) { it.id }
                    pending += songs.filter { it !in safe }
                    emit()
                }
            if (loaded.isFailure && header == null) {
                value = Result.failure(loaded.exceptionOrNull()!!)
                return@produceState
            }
            pending.withoutBlockedGenresInChunks(context, chunkSize = 10) { ok ->
                ok.mapTo(allowed) { it.id }
                emit()
            }
            emit(complete = true)
        }.value
    var selected by remember { mutableStateOf(-1) }
    // ↓ antes de que cargue todo: se espera a la lista completa (antes bajaba solo lo revisado, p. ej. 400 de 657)
    var wantDownload by remember(key) { mutableStateOf(false) }
    val current = result?.getOrNull()
    LaunchedEffect(wantDownload, current?.complete) {
        if (wantDownload && current?.complete == true) {
            wantDownload = false
            actions.downloadSongs(current.songs, current.header.title)
        }
    }
    when {
        result == null -> Spinner("cargando…")
        result.isFailure -> Message("No se pudo abrir: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
        else -> {
            val list = result.getOrThrow()
            val cols = listColumns()
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Header(list.header) {
                        KeyButton("▶ reproducir", onClick = { actions.playList(list.songs, 0, list.header.title) })
                        KeyButton("⤮ aleatorio", onClick = { actions.playList(list.songs.shuffled(), 0, "${list.header.title} · aleatorio") })
                        KeyButton(if (wantDownload) "↓ …" else "↓", onClick = {
                            if (list.complete) {
                                actions.downloadSongs(list.songs, list.header.title)
                            } else {
                                wantDownload = true
                                actions.notify("↓ esperando a que cargue toda la lista (${list.songs.size} hasta ahora)…")
                            }
                        })
                    }
                }
                frameItems(
                    "canciones · ${list.songs.size}" +
                        if (!list.complete) {
                            " · cargando…"
                        } else {
                            listOfNotNull(
                                "${list.hidden} ocultas por géneros bloqueados".takeIf { list.hidden > 0 },
                                "${list.unavailable} ya no están disponibles".takeIf { list.unavailable > 0 },
                            ).joinToString(" · ", prefix = if (list.hidden + list.unavailable > 0) " · " else "")
                        },
                ) {
                    adaptiveItemsIndexed(list.songs, cols, key = { i, s -> "$i-${s.id}" }) { index, song ->
                        YTItemRow(
                            song,
                            selected = index == selected,
                            player = player,
                            actions = actions,
                            onSelect = { selected = index },
                            onDoubleClick = { actions.playList(list.songs, index, list.header.title) },
                            icon = "%2d".format(index + 1),
                            // En un álbum todas tienen la misma portada: ahí van los números
                            showArt = !key.startsWith("album:"),
                        )
                    }
                }
                item { GestureHint("doble toque ▶ · desliza → cola · ← radio · mantener ⋯", songs = true) }
            }
        }
    }
}

/** Título de sección dentro de una lista larga (el marco completo no cabe en una LazyColumn). */
private fun LazyListScope.frameItems(
    title: String,
    content: LazyListScope.() -> Unit,
) {
    item {
        Text(
            Ctos.label(title),
            color = Ctos.Blue,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
        )
    }
    content()
}

@Composable
private fun ArtistPageScreen(
    page: Page.Artist,
    player: PlayerConnection,
    actions: Actions,
) {
    val context = LocalContext.current
    // Primero lo que ya se sabe seguro (el propio artista y artistas revisados); luego todo tras Last.fm
    val result = produceState<Result<ArtistPage>?>(null, page.browseId) {
        // Los artistas de la biblioteca vienen como "MPLA" + canal y esa página pide sesión: se abre el canal
        val loaded = YouTube.artist(page.browseId.removePrefix("MPLA"))
        val artist = loaded.getOrElse { value = Result.failure(it); return@produceState }
        val trusted = setOf(page.name, artist.artist.title)
        fun clean(filter: (List<YTItem>) -> List<YTItem>) =
            artist.copy(
                sections =
                    artist.sections
                        .filterNot { GenreBlock.hasBlockedKeyword(it.title) }
                        .map { it.copy(items = filter(it.items)) }
                        .filter { it.items.isNotEmpty() },
            )
        value = Result.success(clean { it.knownSafe(trusted) })
        val checked = artist.sections.associate { it.title to it.items.withoutBlockedGenres(context) }
        value = Result.success(clean { items -> checked.values.flatten().let { ok -> items.filter { it in ok } } })
    }.value
    var selected by remember { mutableStateOf<String?>(null) }
    var tab by remember(page.browseId) { mutableIntStateOf(0) }
    var fullSections by remember(page.browseId) { mutableStateOf(mapOf<String, List<YTItem>>()) }
    val likes by Likes.ids.collectAsState()
    val downloads by Downloads.items.collectAsState()
    val downloaded = remember(downloads) { downloads.mapTo(mutableSetOf()) { it.id } }
    when {
        result == null -> Spinner("cargando ${page.name}…")
        result.isFailure -> Message("No se pudo abrir: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
        GenreBlock.isBlockedArtist(page.name) -> Message("Artista bloqueado.")
        else -> {
            val artist = result.getOrThrow()
            val section = artist.sections.getOrNull(tab) ?: artist.sections.firstOrNull()
            // YouTube manda 5 por pestaña y un «ver todo»: aquí se carga el resto en la misma lista
            LaunchedEffect(section?.title) {
                val current = section ?: return@LaunchedEffect
                val endpoint = current.moreEndpoint ?: return@LaunchedEffect
                if (current.title in fullSections) return@LaunchedEffect
                val more =
                    YouTube.artistItems(endpoint).getOrNull()?.items?.withoutBlockedGenres(context)
                        ?.filterNot { GenreBlock.isBlockedArtist(it.title) }
                fullSections = fullSections + (current.title to (more?.takeIf { it.size > current.items.size } ?: current.items))
            }
            val topSongs = artist.sections.firstOrNull { s -> s.items.any { it is SongItem } }?.items?.filterIsInstance<SongItem>().orEmpty()
            val cols = listColumns()
            LazyColumn(Modifier.fillMaxSize()) {
                // Estilo Stellio: la foto grande arriba con el nombre encima
                item(key = "foto") {
                    Box(Modifier.fillMaxWidth().height(150.dp).border(1.dp, Ctos.Border, Ctos.shape).background(Ctos.Surface, Ctos.shape)) {
                        hiResArtwork(artist.artist.thumbnail)?.let {
                            AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Column(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .background(Ctos.Background.copy(alpha = 0.82f))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                Ctos.label(artist.artist.title),
                                color = Ctos.Blue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            (artist.artist.monthlyListenerCountText ?: artist.artist.subscriberCountText)?.let {
                                Text(it, color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }
                }
                item(key = "botones") {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KeyButton(
                            "▶ reproducir",
                            onClick = { if (topSongs.isNotEmpty()) actions.playList(topSongs, 0, artist.artist.title) else actions.play(artist.artist) },
                            modifier = Modifier.weight(1f),
                        )
                        ToolButton("aleatorio", accent = Ctos.Blue, icon = LineIcons.SHUFFLE, onClick = { actions.shuffle(artist.artist) })
                        KeyButton("◎ radio", active = false, onClick = { actions.play(artist.artist) })
                    }
                }
                item(key = "pestañas") {
                    Column {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                            artist.sections.forEachIndexed { i, s ->
                                val active = s == section
                                Column(Modifier.width(IntrinsicSize.Max).clickable { tab = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        shortTab(s.title),
                                        color = if (active) Ctos.Blue else Ctos.TextDim,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                    Box(Modifier.height(2.dp).fillMaxWidth().background(if (active) Ctos.Blue else Color.Transparent))
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
                    }
                }
                section?.let { current ->
                    val all = fullSections[current.title] ?: current.items
                    val songs = all.filterIsInstance<SongItem>()
                    adaptiveItemsIndexed(all, cols, key = { i, it -> "${current.title}-$i-${it.id}" }) { i, item ->
                        val marks =
                            listOfNotNull("♥\uFE0E".takeIf { item.id in likes }, "↓".takeIf { item.id in downloaded }).joinToString(" ")
                        YTItemRow(
                            item,
                            selected = item.id == selected,
                            player = player,
                            actions = actions,
                            onSelect = { selected = item.id },
                            onDoubleClick = {
                                if (item is SongItem) actions.playList(songs, songs.indexOf(item), "${artist.artist.title} · ${current.title}") else actions.play(item)
                            },
                            icon = if (item is SongItem) "%2d".format(i + 1) else item.icon(),
                            marks = marks,
                        )
                    }
                    if (current.moreEndpoint != null && current.title !in fullSections) item(key = "más") { Spinner("cargando el resto…") }
                }
                item { GestureHint("♥\uFE0E en tus me gusta · ↓ descargada · doble toque ▶ · mantener ⋯", songs = true) }
            }
        }
    }
}

/** Nombres cortos para las pestañas del artista ("canciones más escuchadas" → "canciones"). */
private fun shortTab(title: String): String {
    val t = title.lowercase()
    return when {
        "canciones" in t || "songs" in t -> "canciones"
        "single" in t || "sencillo" in t -> "sencillos"
        "fans" in t || "también" in t || "like" in t -> "parecidos"
        "álbum" in t || "album" in t -> "álbumes"
        "video" in t -> "videos"
        "playlist" in t || "lista" in t -> "playlists"
        else -> t
    }
}

/** Mood o género de YouTube Music: sus secciones de playlists (sin géneros bloqueados). */
@Composable
private fun MoodPageScreen(
    page: Page.Mood,
    player: PlayerConnection,
    actions: Actions,
) {
    val context = LocalContext.current
    val result =
        rememberLoad(page.endpoint.browseId + page.endpoint.params) {
            YouTube.browse(page.endpoint.browseId, page.endpoint.params).mapCatching { browse ->
                browse.items
                    .filterNot { GenreBlock.hasBlockedKeyword(it.title) }
                    .map { it.title.orEmpty() to it.items.withoutBlockedGenres(context) }
                    .filter { it.second.isNotEmpty() }
            }
        }
    var selected by remember { mutableStateOf<String?>(null) }
    when {
        result == null -> Spinner("cargando ${page.title}…")
        result.isFailure -> Message("No se pudo abrir: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
        else -> {
            val cols = listColumns()
            LazyColumn(Modifier.fillMaxSize()) {
                result.getOrThrow().forEach { (title, items) ->
                    frameItems(title.ifBlank { page.title }) {
                        adaptiveItemsIndexed(items, cols, key = { i, it -> "$title-$i-${it.id}" }) { _, item: YTItem ->
                            YTItemRow(item, item.id == selected, player, actions, onSelect = { selected = item.id })
                        }
                    }
                }
            }
        }
    }
}

/** Tarjeta del resultado principal de una búsqueda (artista): nombre y botones. */
@Composable
fun TopArtistCard(
    artist: ArtistItem,
    actions: Actions,
) {
    // A lo ancho, los botones van en el mismo renglón que el nombre (ocupa la mitad de alto)
    val landscape = isLandscape()
    val buttons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            KeyButton("◎ radio", onClick = { actions.play(artist) })
            KeyButton("⤮ aleatorio", onClick = { actions.shuffle(artist) })
            KeyButton("→ ver", onClick = { actions.open(artist) })
        }
    }
    Frame("artista", Modifier.padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable { actions.open(artist) }.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).border(1.dp, Ctos.Border, Ctos.shape).background(Ctos.Surface, Ctos.shape), contentAlignment = Alignment.Center) {
                Text("◆", color = Ctos.TextDim)
                artist.thumbnail?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text(artist.title, color = Ctos.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                (artist.monthlyListenerCountText ?: artist.subscriberCountText)?.let {
                    Text(it, color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1)
                }
            }
            if (landscape) buttons()
        }
        if (!landscape) buttons()
    }
}
