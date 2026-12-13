package com.kendo.lofi.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.knownSafe
import com.kendo.lofi.block.withoutBlockedGenres
import com.kendo.lofi.data.Likes
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.Titles
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.flow.MutableStateFlow
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem

/** Pestañas de 「 RED 」 (lo que viene de internet), como las de TELÉFONO. */
enum class RedTab(
    val label: String,
    val noun: String,
    val browseId: String?,
) {
    FOR_YOU("para ti", "", null),
    LIKED("me gusta", "canciones", null),
    ALBUMS("álbumes", "álbumes", "FEmusic_liked_albums"),
    ARTISTS("artistas", "artistas", "FEmusic_library_corpus_track_artists"),
    PLAYLISTS("playlists", "playlists", "FEmusic_liked_playlists"),
}

/** Pestaña abierta de RED; el cajón la cambia ("Me gusta", "Álbumes"…). */
class RedState {
    var tab by mutableStateOf(RedTab.FOR_YOU)

    /** Sube con ↻ en la barra de arriba: vuelve a cargar la pestaña. */
    var reload by mutableIntStateOf(0)
}

/** Cómo se ordena una pestaña de la biblioteca. AGREGADA = el orden de YouTube (lo más reciente primero). */
private enum class RedSort(
    val label: String,
    val forSongs: Boolean = true,
) {
    ADDED("agregada"),
    TITLE("título"),
    ARTIST("artista"),
    DURATION("duración", forSongs = true),
}

private data class RedSortChoice(
    val sort: RedSort,
    val descending: Boolean,
)

private fun redSort(saved: String?): RedSortChoice {
    val (name, dir) = saved?.split(':')?.takeIf { it.size == 2 } ?: return RedSortChoice(RedSort.ADDED, true)
    return RedSortChoice(RedSort.entries.firstOrNull { it.name == name } ?: RedSort.ADDED, dir == "desc")
}

private fun YTItem.sortTitle() = (if (this is SongItem) Titles.clean(title) else title).lowercase()

private fun YTItem.sortArtist() =
    when (this) {
        is SongItem -> artists.firstOrNull()?.name
        is AlbumItem -> artists?.firstOrNull()?.name
        is PlaylistItem -> author?.name
        is ArtistItem -> title
        else -> null
    }.orEmpty().lowercase()

private fun <T : YTItem> List<T>.sortedBy(choice: RedSortChoice): List<T> {
    val asc =
        when (choice.sort) {
            // YouTube ya los da de la más reciente a la más vieja
            RedSort.ADDED -> asReversed().toList()
            RedSort.TITLE -> sortedBy { it.sortTitle() }
            RedSort.ARTIST -> sortedWith(compareBy<T> { it.sortArtist() }.thenBy { it.sortTitle() })
            RedSort.DURATION -> sortedBy { (it as? SongItem)?.duration ?: 0 }
        }
    return if (choice.descending) asc.asReversed() else asc
}

/** Álbumes, artistas y playlists de la cuenta, guardados mientras la app está abierta. */
private object RedLibrary {
    private const val MAX_PAGES = 20
    private val lists = mutableMapOf<RedTab, MutableStateFlow<Result<List<YTItem>>?>>()

    fun flow(tab: RedTab) = lists.getOrPut(tab) { MutableStateFlow(null) }

    suspend fun load(
        context: Context,
        tab: RedTab,
        force: Boolean = false,
    ) {
        val state = flow(tab)
        if (!force && state.value?.isSuccess == true) return
        if (force) state.value = null
        val first = YouTube.library(tab.browseId ?: return).getOrElse { state.value = Result.failure(it); return }
        val items = first.items.toMutableList()
        var continuation = first.continuation
        var pages = 0
        while (continuation != null && pages++ < MAX_PAGES) {
            val next = YouTube.libraryContinuation(continuation).getOrNull() ?: break
            items += next.items
            continuation = next.continuation
        }
        state.value = Result.success(items.distinctBy { it.id }.withoutBlockedGenres(context))
    }
}

/**
 * 「 RED 」: todo lo que viene de YouTube Music con la forma de TELÉFONO (estilo Stellio):
 * para ti · me gusta · álbumes · artistas · playlists. Ordenar y A–Z solo en la biblioteca.
 */
@Composable
fun RedScreen(
    state: RedState,
    accountName: String?,
    player: PlayerConnection,
    actions: Actions,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    val reload = state.reload
    // A lo ancho la altura es lo que falta: pestañas más bajitas
    val tabPadding = if (isLandscape()) 6.dp else 10.dp
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            RedTab.entries.forEach { t ->
                val active = t == state.tab
                Column(Modifier.width(IntrinsicSize.Max).clickable { state.tab = t }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        t.label,
                        color = if (active) Ctos.Blue else Ctos.TextDim,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = tabPadding),
                    )
                    Box(Modifier.height(2.dp).fillMaxWidth().background(if (active) Ctos.Blue else Color.Transparent))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
        if (accountName == null) {
            Frame(null, Modifier.padding(top = 8.dp)) {
                Message("Inicia sesión de YouTube para ver tus recomendaciones, tu biblioteca y escuchar sin el error 403.")
                KeyButton("▶ iniciar sesión", onClick = onLogin, modifier = Modifier.padding(8.dp))
            }
            return@Column
        }
        when (state.tab) {
            RedTab.FOR_YOU -> ForYouContent(accountName, reload, player, actions, onLogout, onTab = { state.tab = it })
            RedTab.LIKED -> LikedContent(player, actions)
            else -> {
                LaunchedEffect(state.tab, reload) { RedLibrary.load(context, state.tab, force = reload > 0) }
                LibraryContent(state.tab, player, actions)
            }
        }
    }
}

/** Una sección de Para ti, ya sin géneros bloqueados. */
private data class HomeSection(
    val title: String,
    val items: List<YTItem>,
)

/**
 * Para ti: las secciones de inicio de YouTube Music con tu sesión. Las de álbumes y playlists en
 * rejilla de carátulas; las de canciones en lista densa. Sin sesión no se carga (el inicio anónimo
 * viene de México y está lleno de géneros bloqueados).
 */
@Composable
private fun ForYouContent(
    accountName: String,
    reload: Int,
    player: PlayerConnection,
    actions: Actions,
    onLogout: () -> Unit,
    onTab: (RedTab) -> Unit,
) {
    val context = LocalContext.current
    // Arriba, tus playlists en rejilla (con "Música que me gusta")
    LaunchedEffect(Unit) { RedLibrary.load(context, RedTab.PLAYLISTS) }
    val playlists by RedLibrary.flow(RedTab.PLAYLISTS).collectAsState()
    // Primero lo seguro sin red (artistas ya revisados); luego todo tras Last.fm
    val sections =
        produceState<Result<List<HomeSection>>?>(null, accountName, reload) {
            value = null
            val home = YouTube.home().getOrElse { value = Result.failure(it); return@produceState }
            // La primera página trae pocas secciones: se piden un par más
            val all = home.sections.toMutableList()
            var continuation = home.continuation
            var pages = 0
            while (continuation != null && pages++ < HOME_PAGES) {
                val next = YouTube.home(continuation = continuation).getOrNull() ?: break
                all += next.sections
                continuation = next.continuation
            }
            val raw =
                all
                    .filterNot { GenreBlock.hasBlockedKeyword(it.title) }
                    .map { HomeSection(it.title, it.items) }
            fun build(filter: (List<YTItem>) -> List<YTItem>) = raw.map { it.copy(items = filter(it.items)) }.filter { it.items.isNotEmpty() }
            value = Result.success(build { it.knownSafe() })
            val checked = raw.flatMap { it.items }.withoutBlockedGenres(context).toSet()
            value = Result.success(build { items -> items.filter { it in checked } })
        }.value
    val hiddenMoods by Settings.hiddenMoods.collectAsState()
    val moods = rememberLoad("red-moods") { YouTube.moodAndGenres().map { it.firstOrNull()?.items.orEmpty() } }
    var selected by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }

    // A lo ancho caben más recuadros por renglón y las canciones van en 2 columnas
    val cols = adaptiveColumns(3)
    val listCols = listColumns()
    LazyColumn(Modifier.fillMaxSize().padding(top = 4.dp)) {
        playlists?.getOrNull()?.takeIf { it.isNotEmpty() }?.let { mine ->
            item(key = "tus-playlists-t") {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Ctos.label("TUS PLAYLISTS"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("ver todo ▸", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.clickable { onTab(RedTab.PLAYLISTS) }.padding(6.dp))
                }
            }
            mine.take(cols * 2).chunked(cols).forEachIndexed { row, items ->
                item(key = "tus-playlists-$row") {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.forEach { CoverTile(it, actions, Modifier.weight(1f)) }
                        repeat(cols - items.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        when {
            sections == null -> item { Spinner("cargando tus recomendaciones…") }
            sections.isFailure -> item { Message("No se pudo cargar: ${sections.exceptionOrNull()?.message}", color = Ctos.Error) }
            else ->
                sections.getOrThrow().forEach { section ->
                    val grid = section.items.count { it !is SongItem } * 2 > section.items.size
                    val open = section.title in expanded
                    val limit = if (grid) cols * 2 else 5 * listCols
                    val shown = if (open) section.items else section.items.take(limit)
                    item(key = "t-${section.title}") {
                        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                Ctos.label(section.title),
                                color = Ctos.Blue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (section.items.size > limit) {
                                Text(
                                    if (open) "menos ▴" else "ver todo ▸",
                                    color = Ctos.TextDim,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { expanded = if (open) expanded - section.title else expanded + section.title }.padding(6.dp),
                                )
                            }
                        }
                    }
                    if (grid) {
                        shown.chunked(cols).forEachIndexed { row, items ->
                            item(key = "g-${section.title}-$row") {
                                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items.forEach { CoverTile(it, actions, Modifier.weight(1f)) }
                                    repeat(cols - items.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    } else {
                        val songs = section.items.filterIsInstance<SongItem>()
                        adaptiveItemsIndexed(shown, listCols, key = { _, it -> "s-${section.title}-${it.id}" }) { _, item ->
                            YTItemRow(
                                item,
                                item.id == selected,
                                player,
                                actions,
                                onSelect = { selected = item.id },
                                onDoubleClick = {
                                    if (item is SongItem) actions.playList(songs, songs.indexOf(item), section.title) else actions.play(item)
                                },
                            )
                        }
                    }
                }
        }
        moods?.getOrNull()?.filter { it.title !in hiddenMoods && !GenreBlock.isBlockedCategory(it.title) && !GenreBlock.hasBlockedKeyword(it.title) }
            ?.takeIf { it.isNotEmpty() }
            ?.let { list ->
                item(key = "moods") {
                    Column(Modifier.padding(start = 4.dp, top = 16.dp)) {
                        Text(Ctos.label("MOODS"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            list.forEach { mood ->
                                Text(
                                    "◇ ${mood.title}",
                                    color = Ctos.Text,
                                    fontSize = 12.sp,
                                    modifier =
                                        Modifier
                                            .border(1.dp, Ctos.Border, Ctos.shape)
                                            .clickable { actions.openPage(Page.Mood(mood.title, mood.endpoint)) }
                                            .padding(horizontal = 10.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        item(key = "cuenta") {
            Frame("cuenta", Modifier.padding(top = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text("Sesión: ", color = Ctos.TextDim, fontSize = 12.sp)
                    Text(accountName, color = Ctos.Cyan, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    KeyButton("cerrar sesión", active = false, onClick = onLogout)
                }
            }
            GestureHint("carátula: abrir · canción: toque elige, doble toque ▶ · mantener ⋯", songs = true)
        }
    }
}

private const val HOME_PAGES = 3

/** Carátula cuadrada con su nombre debajo (rejilla de Para ti). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverTile(
    item: YTItem,
    actions: Actions,
    modifier: Modifier,
) {
    Column(
        modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = { if (item is SongItem) actions.play(item) else actions.open(item) },
            onLongClick = { actions.showMenu(item) },
        ),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            if (item is PlaylistItem && item.id.removePrefix("VL") == "LM") {
                LikedArt(Modifier.fillMaxSize())
            } else {
                Artwork(hiResArtwork(item.thumbnail), Modifier.fillMaxSize(), glyphSize = 22, corners = true)
            }
            Text(
                item.icon(),
                color = Ctos.Blue,
                fontSize = 12.sp,
                modifier = Modifier.align(Alignment.BottomStart).background(Ctos.Background.copy(alpha = 0.8f)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
        Text(item.title, color = Ctos.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        item.subtitle()?.let { Text(it, color = Ctos.TextDim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Me gusta: "Música que me gusta" de la cuenta con orden, ⤮, ▶ todo y A–Z. */
@Composable
private fun LikedContent(
    player: PlayerConnection,
    actions: Actions,
) {
    val context = LocalContext.current
    val all by Likes.songs.collectAsState()
    val sorts by Settings.sorts.collectAsState()
    val choice = redSort(sorts["red_${RedTab.LIKED.name}"])
    // Lo seguro al instante; lo demás cuando Last.fm confirma
    // (lista, ¿ya revisó Last.fm a todos?)
    val loaded =
        produceState<Pair<List<SongItem>, Boolean>?>(null, all) {
            val list = all ?: return@produceState
            value = list.knownSafe() to false
            value = list.withoutBlockedGenres(context) to true
        }.value
    val songs = loaded?.first
    LaunchedEffect(Unit) { if (all == null) actions.refreshLikes() }
    when {
        songs == null -> Spinner("cargando tus me gusta…")
        songs.isEmpty() -> Message("Aún no hay canciones con ♥ en tu cuenta.")
        else -> SongTable(RedTab.LIKED, songs.sortedBy(choice), choice, "me gusta", player, actions, complete = loaded.second)
    }
}

/** Un álbum, artista o playlist de la biblioteca y tus canciones con ♥ de ahí (como los grupos de TELÉFONO). */
private data class LibraryEntry(
    val item: YTItem,
    val liked: List<SongItem>,
)

/**
 * Álbumes, artistas o playlists con orden y A–Z. Los álbumes salen de tus me gusta (como Stellio
 * con los archivos) más los que guardaste en YouTube; a los artistas se les cuenta cuántas tienes con ♥.
 */
@Composable
private fun LibraryContent(
    tab: RedTab,
    player: PlayerConnection,
    actions: Actions,
) {
    val result by RedLibrary.flow(tab).collectAsState()
    val likedSongs by Likes.songs.collectAsState()
    val sorts by Settings.sorts.collectAsState()
    val choice = redSort(sorts["red_${tab.name}"])
    var showSort by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (likedSongs == null) actions.refreshLikes() }
    val entries =
        remember(result, likedSongs, tab) {
            // Los álbumes se ven aunque la biblioteca no cargue: salen de tus me gusta
            val saved =
                result?.getOrNull()
                    ?: if (tab == RedTab.ALBUMS && likedSongs != null) emptyList() else return@remember null
            val liked = likedSongs.orEmpty()
            when (tab) {
                RedTab.ALBUMS -> {
                    val fromLikes =
                        liked.filter { it.album != null }.groupBy { it.album!!.id }.map { (id, songs) ->
                            val first = songs.first()
                            LibraryEntry(
                                AlbumItem(browseId = id, playlistId = "", title = first.album!!.name, artists = first.artists, thumbnail = first.thumbnail),
                                songs,
                            )
                        }
                    val known = fromLikes.mapTo(mutableSetOf()) { it.item.id }
                    fromLikes + saved.filter { it.id !in known }.map { LibraryEntry(it, emptyList()) }
                }
                RedTab.ARTISTS -> {
                    val byArtist = liked.groupBy { it.artists.firstOrNull()?.id }
                    saved.map { LibraryEntry(it, byArtist[it.id.removePrefix("MPLA")].orEmpty()) }
                }
                else -> saved.map { LibraryEntry(it, emptyList()) }
            }
        }
    val current = result
    Box(Modifier.fillMaxSize()) {
        when {
            entries == null && current?.isFailure == true -> Message("No se pudo cargar: ${current.exceptionOrNull()?.message}", color = Ctos.Error)
            entries == null -> Spinner("cargando ${tab.noun}…")
            entries.isEmpty() -> Message("Aún no hay ${tab.noun} en tu biblioteca.")
            else -> {
                val byItem = entries.associateBy { it.item.id }
                val list = entries.map { it.item }.sortedBy(choice).map { byItem.getValue(it.id) }
                Column(Modifier.fillMaxSize()) {
                    RedToolbar("${list.size} ${tab.noun}", choice, onSort = { showSort = true }, onShuffle = null, onPlayAll = null)
                    IndexedList(
                        keys = list.map { it.item.id },
                        letters = list.map { indexLetter(if (choice.sort == RedSort.ARTIST) it.item.sortArtist() else it.item.title) }
                            .takeIf { choice.sort == RedSort.TITLE || choice.sort == RedSort.ARTIST },
                        resetKey = choice to tab,
                    ) { index ->
                        val entry = list[index]
                        val item = entry.item
                        RedRow(
                            item = item,
                            title = item.title,
                            subtitle = if (item is ArtistItem) null else item.subtitle(),
                            detail = if (entry.liked.isNotEmpty()) "${entry.liked.size} ♥\uFE0E" else if (item is ArtistItem || item is AlbumItem) "" else item.detail(),
                            marks = "",
                            highlighted = false,
                            isPlaying = false,
                            onClick = { actions.open(item) },
                            onDoubleClick = { if (entry.liked.isNotEmpty()) actions.playList(entry.liked, 0, item.title) else actions.play(item) },
                            onLongClick = { actions.showMenu(item) },
                        )
                    }
                    GestureHint("toque: abrir · doble toque ▶ ${if (tab == RedTab.PLAYLISTS) "" else "tus ♥\uFE0E de ahí "}· mantener ⋯")
                }
            }
        }
        if (showSort) RedSortSheet(choice, songs = false, onPick = { Settings.saveSort("red_${tab.name}", "${it.sort.name}:${if (it.descending) "desc" else "asc"}") }, onDismiss = { showSort = false })
    }
}

/** Lista de canciones de RED: barra (⇅ · ⤮ · ▶ todo), filas con carátula, marca ↓ si está descargada. */
@Composable
private fun SongTable(
    tab: RedTab,
    songs: List<SongItem>,
    choice: RedSortChoice,
    title: String,
    player: PlayerConnection,
    actions: Actions,
    complete: Boolean = true,
) {
    val downloads by Downloads.items.collectAsState()
    val downloaded = remember(downloads) { downloads.mapTo(mutableSetOf()) { it.id } }
    var selected by remember { mutableStateOf<String?>(null) }
    var showSort by remember { mutableStateOf(false) }
    // «descargar todas» mientras Last.fm aún revisa: se espera a la lista completa
    var wantDownload by remember { mutableStateOf(false) }
    LaunchedEffect(wantDownload, complete) {
        if (wantDownload && complete) {
            wantDownload = false
            actions.downloadSongs(songs, title.replaceFirstChar { it.uppercase() })
        }
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            RedToolbar(
                songCount(songs.size),
                choice,
                onSort = { showSort = true },
                onShuffle = { actions.playList(songs.shuffled(), 0, "$title · aleatorio") },
                onPlayAll = { actions.playList(songs, 0, title) },
                // Bajan en el orden de la lista (así quedan también en Teléfono)
                onDownload = {
                    if (complete) {
                        actions.downloadSongs(songs, title.replaceFirstChar { it.uppercase() })
                    } else {
                        wantDownload = true
                        actions.notify("↓ esperando a que se revisen todas (${songs.size} hasta ahora)…")
                    }
                },
            )
            IndexedList(
                keys = songs.map { it.id },
                letters = songs.map { indexLetter(if (choice.sort == RedSort.ARTIST) it.sortArtist() else Titles.clean(it.title)) }
                    .takeIf { choice.sort == RedSort.TITLE || choice.sort == RedSort.ARTIST },
                resetKey = choice,
            ) { index ->
                val song = songs[index]
                RedRow(
                    item = song,
                    title = Titles.clean(song.title),
                    subtitle = song.subtitle(),
                    detail = formatSeconds(song.duration),
                    marks = if (song.id in downloaded) "↓" else "",
                    highlighted = song.id == player.currentId || song.id == selected,
                    isPlaying = song.id == player.currentId && player.isPlaying,
                    nowPlaying = song.id == player.currentId,
                    onClick = { selected = song.id },
                    onDoubleClick = { actions.playList(songs, index, title) },
                    onLongClick = {
                        selected = song.id
                        actions.showMenu(song)
                    },
                )
            }
        }
        if (showSort) RedSortSheet(choice, songs = true, onPick = { Settings.saveSort("red_${tab.name}", "${it.sort.name}:${if (it.descending) "desc" else "asc"}") }, onDismiss = { showSort = false })
    }
}

/** 486 canciones · ⇅ agregada ▼ · ⤮ · ▶ todo (en azul: lo de RED). */
@Composable
private fun RedToolbar(
    count: String,
    choice: RedSortChoice,
    onSort: () -> Unit,
    onShuffle: (() -> Unit)?,
    onPlayAll: (() -> Unit)?,
    onDownload: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(count, color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
        ToolButton("⇅ ${choice.sort.label} ${if (choice.descending) "▼" else "▲"}", active = true, accent = Ctos.Blue, onClick = onSort)
        onShuffle?.let { ToolButton("aleatorio", accent = Ctos.Blue, icon = LineIcons.SHUFFLE, onClick = it) }
        onDownload?.let { ToolButton("descargar todas", accent = Ctos.Blue, icon = LineIcons.DOWNLOADS, onClick = it) }
        onPlayAll?.let { ToolButton("▶ todo", accent = Ctos.Blue, onClick = it) }
    }
}

/** Fila estilo Stellio: carátula 44 dp, título, artista, marcas (↓) y duración o tipo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RedRow(
    item: YTItem,
    title: String,
    subtitle: String?,
    detail: String,
    marks: String,
    highlighted: Boolean,
    isPlaying: Boolean,
    nowPlaying: Boolean = false,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // Canciones: un toque reproduce (Ajustes › pantalla); álbumes y playlists se abren con un toque
    val tapToPlay by com.kendo.lofi.data.Settings.tapToPlay.collectAsState()
    val direct = item is SongItem && tapToPlay
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (highlighted) Ctos.Selection else Color.Transparent)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = if (direct) onDoubleClick else onClick,
                onDoubleClick = if (direct) null else onDoubleClick,
                onLongClick = onLongClick,
            ).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (item is PlaylistItem && item.id.removePrefix("VL") == "LM") LikedArt(Modifier.size(44.dp)) else Artwork(item.thumbnail, Modifier.size(44.dp))
            if (nowPlaying) Box(Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Equalizer(isPlaying) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                title,
                color = if (nowPlaying) Ctos.Blue else Ctos.Text,
                fontWeight = if (nowPlaying) FontWeight.Bold else FontWeight.Normal,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                subtitle?.let { Text(it, color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)) }
                if (marks.isNotEmpty()) Text("  $marks", color = Ctos.Warning, fontSize = 11.sp)
            }
        }
        Text(detail, color = Ctos.TextDim, fontSize = 11.sp)
    }
}

/** Hoja para ordenar una pestaña de RED (se recuerda por pestaña). */
@Composable
private fun RedSortSheet(
    choice: RedSortChoice,
    songs: Boolean,
    onPick: (RedSortChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val options = RedSort.entries.filter { songs || it != RedSort.DURATION }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Ctos.Surface, Ctos.shape)
                .border(1.dp, Ctos.Blue.copy(alpha = 0.7f), Ctos.shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(Ctos.label("ORDENAR"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
            options.forEach { option ->
                val active = option == choice.sort
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (active) Ctos.Selection else Ctos.Surface)
                        .clickable {
                            onPick(RedSortChoice(option, option == RedSort.ADDED))
                        }.padding(horizontal = 8.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (active) "●" else "○", color = Ctos.Blue, fontSize = 13.sp, modifier = Modifier.width(24.dp))
                    Text(option.label, color = if (active) Ctos.Blue else Ctos.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (option == RedSort.ADDED) Text("como en YouTube", color = Ctos.TextDim, fontSize = 11.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "▼ descendente", false to "▲ ascendente").forEach { (descending, label) ->
                    val active = descending == choice.descending
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .background(if (active) Ctos.Selection else Ctos.Surface, Ctos.shape)
                            .border(1.dp, if (active) Ctos.Blue else Ctos.Border, Ctos.shape)
                            .clickable { onPick(choice.copy(descending = descending)) },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (active) Ctos.Blue else Ctos.TextDim, fontSize = 13.sp) }
                }
            }
            // La hoja ya no se cierra al tocar una opción (no dejaba elegir también ▼/▲): se cierra aquí
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(48.dp)
                    .background(Ctos.Blue, Ctos.shape)
                    .pressable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Text("listo", color = Ctos.Background, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            Hint("Cada pestaña recuerda su orden.")
        }
    }
}
