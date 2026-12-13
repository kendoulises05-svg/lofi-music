package com.kendo.lofi.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.produceState
import com.kendo.lofi.local.FileInfo
import com.kendo.lofi.local.LocalFiles
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.kendo.lofi.data.Settings
import com.kendo.lofi.local.LocalMusic
import com.kendo.lofi.local.primaryArtist
import com.kendo.lofi.local.sameNameKey
import com.kendo.lofi.local.LocalSong
import com.kendo.lofi.local.toMediaItem
import com.kendo.lofi.local.toRecentSong
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.launch
import java.text.Normalizer

/** Pestañas de la pantalla TELÉFONO (la música guardada en el teléfono y la SD, estilo Stellio). */
enum class PhoneTab(
    val label: String,
    val unit: String,
    val icon: String,
) {
    SONGS("canciones", "canciones", LineIcons.SONGS),
    ALBUMS("álbumes", "álbumes", LineIcons.ALBUMS),
    ARTISTS("artistas", "artistas", LineIcons.ARTISTS),
    FOLDERS("carpetas", "carpetas", LineIcons.FOLDER),
    GENRES("géneros", "géneros", LineIcons.GENRES),
}

/** Formas de ordenar. Las de grupos (álbumes, artistas, carpetas) son Nombre, Cantidad y Fecha. */
enum class LocalSort(
    val label: String,
    val hint: String,
    val forSongs: Boolean = true,
    val forGroups: Boolean = false,
    val alphabetical: Boolean = false,
    val newestFirst: Boolean = false,
) {
    TITLE("Título", "A → Z", forGroups = true, alphabetical = true),
    ARTIST("Artista", "A → Z", alphabetical = true),
    ALBUM("Álbum", "A → Z", alphabetical = true),
    MODIFIED("Fecha de modificación", "lo último que copiaste", forGroups = true, newestFirst = true),
    ADDED("Fecha agregada", "cuándo llegó al teléfono", newestFirst = true),
    DURATION("Duración", "corta → larga"),
    FOLDER("Carpeta", "por ruta", alphabetical = true),
    COUNT("Cantidad de canciones", "más → menos", forSongs = false, forGroups = true, newestFirst = true),
    ;

    fun labelFor(groups: Boolean) = if (groups && this == TITLE) "Nombre" else label
}

private data class SortChoice(
    val sort: LocalSort,
    val descending: Boolean,
)

/** Espacios repetidos en nombres de álbum (compilada una vez: se usa por cada canción al agrupar). */
private val spaces = Regex("\\s+")

private fun sortChoice(
    tab: PhoneTab,
    saved: String?,
): SortChoice {
    val sort = saved?.substringBefore(':')?.let { name -> LocalSort.entries.firstOrNull { it.name == name } }
    val fallback = if (tab == PhoneTab.SONGS) LocalSort.MODIFIED else LocalSort.TITLE
    val chosen = sort?.takeIf { if (tab == PhoneTab.SONGS) it.forSongs else it.forGroups } ?: fallback
    val descending = saved?.substringAfter(':', "")?.let { it == "desc" } ?: chosen.newestFirst
    return SortChoice(chosen, descending)
}

/** Álbum, artista o carpeta con sus canciones. */
private data class LocalGroup(
    /** Clave del grupo (sin mayúsculas, acentos ni espacios de más); las carpetas usan su ruta. */
    val name: String,
    val songs: List<LocalSong>,
    /** Cómo se muestra: la forma más usada entre sus canciones («yuragi» y «Yuragi» → la más común). */
    val label: String = name,
) {
    val modified = songs.maxOf { it.modified }
    /** Carátulas a probar en orden: las guardadas al descargar primero (seguro existen), luego las del archivo. */
    val arts: List<String> =
        songs
            .mapNotNull { it.artworkUri }
            .distinct()
            .sortedBy { if (it.startsWith("file:")) 0 else 1 }
            .take(4)
}

/** Lo que se muestra del grupo de esta canción (álbum, artista principal o carpeta). */
/** Lo que hace falta para agrupar: géneros conocidos, artistas sueltos y descargas que no traían álbum. */
private class Grouping(
    val genreOf: (LocalSong) -> String,
    val soloArtists: Set<String>,
    /** URIs de descargas sin álbum: Android les pone el nombre de la carpeta como álbum. */
    val noAlbum: Set<String>,
)

private fun LocalSong.groupLabel(
    tab: PhoneTab,
    g: Grouping,
) = when (tab) {
        PhoneTab.GENRES -> g.genreOf(this)
        PhoneTab.ALBUMS -> album?.trim()?.replace(spaces, " ")?.takeIf { it.isNotBlank() && uri !in g.noAlbum } ?: "Sin álbum"
        PhoneTab.ARTISTS -> primaryArtist(artist, g.soloArtists)
        else -> folder
    }

/**
 * Clave para juntar: «Yuragi» = «yuragi», « Angel Eyes» = «Angel Eyes», «Beyoncé» = «Beyonce».
 * Antes se separaban por esas diferencias mínimas.
 */
private fun LocalSong.groupKey(
    tab: PhoneTab,
    g: Grouping,
) = when (tab) {
        PhoneTab.ALBUMS, PhoneTab.ARTISTS, PhoneTab.GENRES -> sameNameKey(groupLabel(tab, g))
        else -> folder
    }

private fun sortSongs(
    songs: List<LocalSong>,
    choice: SortChoice,
): List<LocalSong> {
    val text = String.CASE_INSENSITIVE_ORDER
    val comparator: Comparator<LocalSong> =
        when (choice.sort) {
            LocalSort.ARTIST -> compareBy(text) { it: LocalSong -> it.artist }.thenBy(text) { it.title }
            LocalSort.ALBUM -> compareBy(text) { it: LocalSong -> it.album.orEmpty() }.thenBy(text) { it.title }
            LocalSort.MODIFIED -> compareBy { it.modified }
            LocalSort.ADDED -> compareBy { it.added }
            LocalSort.DURATION -> compareBy { it.durationMs }
            LocalSort.FOLDER -> compareBy(text) { it: LocalSong -> it.folder }.thenBy(text) { it.title }
            else -> compareBy(text) { it: LocalSong -> it.title }
        }
    return songs.sortedWith(if (choice.descending) comparator.reversed() else comparator)
}

private fun sortGroups(
    groups: List<LocalGroup>,
    choice: SortChoice,
): List<LocalGroup> {
    val comparator: Comparator<LocalGroup> =
        when (choice.sort) {
            LocalSort.COUNT -> compareBy { it.songs.size }
            LocalSort.MODIFIED -> compareBy { it.modified }
            else -> compareBy(String.CASE_INSENSITIVE_ORDER) { it: LocalGroup -> it.label.trim() }
        }
    return groups.sortedWith(if (choice.descending) comparator.reversed() else comparator)
}

/** Letra para el índice A–Z: sin acentos, # para números y símbolos. */
internal fun indexLetter(text: String): String {
    val first = Normalizer.normalize(text.trim().take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: return "#"
    return if (first in 'A'..'Z') first.toString() else "#"
}

/**
 * Lo de TELÉFONO que vive fuera de la pantalla: el 🔍 (botón en la barra de arriba, campo en la
 * pantalla) y la pestaña, que se elige en la barra de abajo propia del teléfono.
 */
class PhoneSearch {
    var open by androidx.compose.runtime.mutableStateOf(false)
        private set

    var tab by androidx.compose.runtime.mutableStateOf(PhoneTab.SONGS)

    /** Cuenta los toques en la barra de abajo: cada uno cierra el álbum o carpeta abierto. */
    var taps by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun select(t: PhoneTab) {
        tab = t
        taps++
    }

    fun toggle() {
        open = !open
    }

    fun close() {
        open = false
    }
}

/** TELÉFONO: canciones · álbumes · artistas · carpetas, con orden, aleatorio, ▶ todo y selección múltiple. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneScreen(
    initialTab: PhoneTab,
    player: PlayerConnection,
    menu: MenuHost,
    search: PhoneSearch,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val all by LocalMusic.songs.collectAsState()
    val sorts by Settings.sorts.collectAsState()
    // La pestaña la comparte la barra de abajo; al abrir TELÉFONO desde el cajón empieza en la pedida
    remember(initialTab) {
        search.tab = initialTab
        initialTab
    }
    var tab by search::tab
    var openGroup by remember(initialTab) { mutableStateOf<String?>(null) }
    val bottomTabs by Settings.showTabs.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    val searching = search.open
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { search.close() } }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(searching) { if (!searching) query = "" }
    // Selección múltiple: uris de canciones o nombres de grupos (según la vista)
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var toDelete by remember { mutableStateOf<List<LocalSong>?>(null) }
    var info by remember { mutableStateOf<LocalSong?>(null) }

    fun endSelection() {
        selecting = false
        picked = emptySet()
    }
    LaunchedEffect(search.taps) {
        if (search.taps > 0) {
            openGroup = null
            endSelection()
        }
    }

    fun refresh(force: Boolean = true) {
        scope.launch {
            refreshing = true
            LocalMusic.cached(context)
            if (force) LocalMusic.refresh(context) else LocalMusic.refreshIfStale(context)
            refreshing = false
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            LocalMusic.watch(context)
            refresh()
        }
    // Abre con lo ya leído al instante; solo se vuelve a leer si hace falta. Lo nuevo (descargas, archivos
    // copiados o borrados) llega solo: Android avisa a LocalMusic.watch
    LaunchedEffect(Unit) { if (LocalMusic.hasPermission(context)) refresh(force = false) else permission.launch(LocalMusic.permission) }
    val downloaded by com.kendo.lofi.download.Downloads.items.collectAsState()
    // Atrás por pasos dentro de TELÉFONO (antes salía directo a RED): selección → búsqueda → álbum/carpeta
    // abierto → pestaña «canciones» → (la pantalla de inicio o salir, lo decide MainActivity)
    BackHandler(enabled = tab != PhoneTab.SONGS && openGroup == null && !selecting && !searching) { tab = PhoneTab.SONGS }
    BackHandler(enabled = openGroup != null && !selecting && !searching) { openGroup = null }
    BackHandler(enabled = searching && !selecting) { search.close() }
    BackHandler(enabled = selecting) { endSelection() }

    val songs = remember(all, query) { all?.let { LocalMusic.filter(it, query) } }
    // Géneros: de la etiqueta del archivo, de lo anotado al bajarla o de Last.fm (se clasifica por detrás)
    val knownGenres by com.kendo.lofi.local.LocalGenres.known.collectAsState()
    val classifying by com.kendo.lofi.local.LocalGenres.working.collectAsState()
    val genreOf: (LocalSong) -> String =
        remember(knownGenres, downloaded) {
            val fromDownloads = com.kendo.lofi.local.LocalGenres.fromDownloads()
            ({ s: LocalSong -> com.kendo.lofi.local.LocalGenres.of(s, knownGenres, fromDownloads) ?: com.kendo.lofi.data.Genres.UNKNOWN })
        }
    LaunchedEffect(Unit) { com.kendo.lofi.local.LocalGenres.load(context) }
    // Artistas que aparecen solos (sin «&» ni « x »): con ellos se junta «J. Cole & X» con «J. Cole»
    val soloArtists = remember(all) { all.orEmpty().mapTo(HashSet()) { sameNameKey(primaryArtist(it.artist)) } }
    val grouping =
        remember(genreOf, soloArtists, downloaded) {
            Grouping(genreOf, soloArtists, downloaded.filter { it.album.isNullOrBlank() }.mapTo(HashSet()) { it.uri })
        }
    LaunchedEffect(tab == PhoneTab.GENRES, all) {
        val list = all
        if (tab == PhoneTab.GENRES && list != null) com.kendo.lofi.local.LocalGenres.classify(context, list)
    }
    val inGroup = tab != PhoneTab.SONGS && openGroup != null
    val showingSongs = tab == PhoneTab.SONGS || inGroup
    val choice = sortChoice(if (inGroup) PhoneTab.SONGS else tab, sorts[if (inGroup) PhoneTab.SONGS.name else tab.name])
    val songChoice = sortChoice(PhoneTab.SONGS, sorts[PhoneTab.SONGS.name])
    val group = openGroup
    // Ordenar y agrupar ~500 canciones cuesta: solo se rehace cuando cambia algo de esto (no en cada repintado)
    val songList =
        remember(songs, inGroup, group, tab, grouping, choice) {
            songs?.let { sortSongs(if (inGroup) it.filter { s -> s.groupKey(tab, grouping) == group } else it, choice) }.orEmpty()
        }
    // Nombre del grupo abierto tal como se ve (la clave va sin mayúsculas)
    val groupTitle =
        remember(songList, inGroup, group, tab, grouping) {
            if (inGroup) songList.groupingBy { it.groupLabel(tab, grouping) }.eachCount().maxByOrNull { it.value }?.key ?: group else group
        }
    val groups =
        remember(songs, showingSongs, tab, grouping, choice) {
            if (showingSongs || songs == null) {
                emptyList()
            } else {
                sortGroups(
                    songs.groupBy { it.groupKey(tab, grouping) }.map { (key, list) ->
                        val label = list.groupingBy { it.groupLabel(tab, grouping) }.eachCount().maxByOrNull { it.value }!!.key
                        // Solo las carpetas son rutas: de ellas se muestra la última parte (un álbum puede llevar «/»)
                        LocalGroup(key, list, if (tab == PhoneTab.FOLDERS) label.substringAfterLast('/') else label)
                    },
                    choice,
                )
            }
        }
    // Lo elegido, ya como canciones (los grupos se expanden en sus canciones)
    val pickedSongs =
        if (showingSongs) {
            songList.filter { it.uri in picked }
        } else {
            groups.filter { it.name in picked }.flatMap { sortSongs(it.songs, songChoice) }
        }

    fun toggle(key: String) {
        picked = if (key in picked) picked - key else picked + key
        if (picked.isEmpty()) selecting = false
    }

    fun play(
        from: List<LocalSong>,
        start: Int = 0,
        title: String = groupTitle ?: "teléfono",
    ) = player.play(from.map { it.toMediaItem() }, startIndex = start, title = title)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) {
                val total = if (showingSongs) songList.size else groups.size
                Row(
                    Modifier.fillMaxWidth().background(Ctos.PhoneSelection, Ctos.shape).border(1.dp, Ctos.Phone.copy(alpha = 0.6f), Ctos.shape).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("✕", color = Ctos.Phone, fontSize = 18.sp, modifier = Modifier.clickable { endSelection() }.padding(horizontal = 12.dp, vertical = 8.dp))
                    Text(
                        if (showingSongs) "${picked.size} ${if (picked.size == 1) "seleccionada" else "seleccionadas"}" else "${picked.size} · ${songCount(pickedSongs.size)}",
                        color = Ctos.Phone,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    ToolButton(if (picked.size == total) "☐ ninguna" else "☑ todas ($total)", active = true, onClick = {
                        picked = if (picked.size == total) emptySet() else if (showingSongs) songList.map { it.uri }.toSet() else groups.map { it.name }.toSet()
                    })
                }
            } else {
                // El título y 🔍 están en la barra de arriba. Solo la lectura lenta (archivos nuevos de una
                // carpeta elegida) avisa; la rápida no (antes «actualizando…» aparecía y movía la lista)
                val reading by LocalMusic.progress.collectAsState()
                reading?.let { Text("▰ $it", color = Ctos.Phone, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)) }
            }
            if (searching) {
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Ctos.Text, fontFamily = Ctos.BodyFont, fontSize = 14.sp),
                    cursorBrush = SolidColor(Ctos.Phone),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).border(1.dp, Ctos.Phone.copy(alpha = 0.6f), Ctos.shape).padding(10.dp),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) Text("título, artista, álbum o carpeta…", color = Ctos.TextDim, fontSize = 14.sp)
                            inner()
                        }
                    },
                )
            }
            // Con las pestañas abajo (de fábrica) van en la barra propia del teléfono; si no, aquí arriba
            if (!bottomTabs) Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                PhoneTab.entries.forEach { t ->
                    val active = t == tab
                    Column(
                        Modifier.weight(1f).clickable {
                            tab = t
                            openGroup = null
                            endSelection()
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            t.label,
                            color = if (active) Ctos.Phone else Ctos.TextDim,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                        Box(Modifier.fillMaxWidth().height(2.dp).background(if (active) Ctos.Phone else Ctos.Border))
                    }
                }
            }
            if (tab == PhoneTab.FOLDERS && openGroup == null && !selecting) LocalFolders(onChanged = ::refresh)

            when {
                songs == null -> Spinner("leyendo el teléfono…")
                songs.isEmpty() && query.isNotBlank() -> Message("Nada coincide con \"$query\".")
                songs.isEmpty() ->
                    Message(
                        if (!LocalMusic.hasPermission(context) && Settings.musicFolders.value.isEmpty()) {
                            "Sin permiso para leer la música. En carpetas: + carpeta."
                        } else {
                            "No hay música en el teléfono."
                        },
                    )
                showingSongs -> {
                    if (!selecting) {
                        Toolbar(
                            count = songCount(songList.size),
                            back = if (inGroup) ({ openGroup = null }) else null,
                            title = groupTitle?.let { if (tab == PhoneTab.FOLDERS) it.substringAfterLast('/') else it },
                            sort = choice,
                            groups = false,
                            onSort = { showSort = true },
                            onShuffle = { play(songList.shuffled()) },
                            onPlayAll = { play(songList) },
                        )
                    }
                    val songKeys = remember(songList) { songList.map { it.uri } }
                    val songLetters = remember(songList, choice) { if (choice.sort.alphabetical) songList.map { indexLetter(sortText(it, choice.sort)) } else null }
                    IndexedList(
                        keys = songKeys,
                        letters = songLetters,
                        resetKey = Triple(tab, group, choice),
                    ) { index ->
                        val song = songList[index]
                        LocalSongRow(
                            song = song,
                            checked = if (selecting) song.uri in picked else null,
                            nowPlaying = song.uri == player.currentId,
                            isPlaying = player.isPlaying,
                            onClick = { if (selecting) toggle(song.uri) },
                            onDoubleClick = { if (selecting) toggle(song.uri) else play(songList, index) },
                            onLongClick = {
                                selecting = true
                                toggle(song.uri)
                            },
                        )
                    }
                    if (!selecting) GestureHint("doble toque ▶ · mantener: seleccionar", songs = true)
                }
                else -> {
                    if (!selecting) {
                        Toolbar(
                            count = "${groups.size} ${tab.unit}" + if (tab == PhoneTab.GENRES && classifying) " · clasificando…" else "",
                            sort = choice,
                            groups = true,
                            onSort = { showSort = true },
                            onShuffle = { play(songs.shuffled(), title = "teléfono · aleatorio") },
                            onPlayAll = null,
                        )
                    }
                    val groupKeys = remember(groups) { groups.map { "g-${it.name}" } }
                    val groupLetters = remember(groups, choice) { if (choice.sort.alphabetical) groups.map { indexLetter(it.label.trim()) } else null }
                    // Álbumes: rejilla de carátulas (como Stellio); lo demás, renglones
                    val albumGrid = tab == PhoneTab.ALBUMS
                    IndexedList(
                        keys = groupKeys,
                        letters = groupLetters,
                        resetKey = tab to choice,
                        columns = if (albumGrid) adaptiveColumns(3, minCellDp = 140) else null,
                    ) { index ->
                        val g = groups[index]
                        if (albumGrid) {
                            AlbumTile(
                                group = g,
                                checked = if (selecting) g.name in picked else null,
                                onClick = { if (selecting) toggle(g.name) else openGroup = g.name },
                                onDoubleClick = { if (selecting) toggle(g.name) else play(sortSongs(g.songs, songChoice), title = g.label) },
                                onLongClick = {
                                    selecting = true
                                    toggle(g.name)
                                },
                            )
                            return@IndexedList
                        }
                        LocalGroupRow(
                            group = g,
                            subtitle = if (tab == PhoneTab.FOLDERS) g.name else null,
                            checked = if (selecting) g.name in picked else null,
                            onClick = { if (selecting) toggle(g.name) else openGroup = g.name },
                            onDoubleClick = { if (selecting) toggle(g.name) else play(sortSongs(g.songs, songChoice), title = g.label) },
                            onLongClick = {
                                selecting = true
                                toggle(g.name)
                            },
                        )
                    }
                    if (!selecting) GestureHint("toque: abrir · doble toque ▶ · mantener: seleccionar")
                }
            }
            if (selecting && pickedSongs.isNotEmpty()) {
                SelectionBar(
                    onPlay = {
                        play(pickedSongs)
                        endSelection()
                    },
                    onNext = {
                        player.playNext(pickedSongs.map { it.toMediaItem() })
                        endSelection()
                    },
                    onQueue = {
                        player.addToQueue(pickedSongs.map { it.toMediaItem() })
                        endSelection()
                    },
                    onPlaylist = {
                        PlaylistPicker.open(pickedSongs.map { it.toRecentSong() }, if (pickedSongs.size == 1) pickedSongs[0].title else "${pickedSongs.size} canciones")
                        endSelection()
                    },
                    onDelete = { toDelete = pickedSongs },
                    onMore = {
                        val folders = pickedSongs.map { it.folder }.distinct()
                        val single = pickedSongs.singleOrNull()
                        menu.show(
                            if (single != null) single.title else "${pickedSongs.size} canciones",
                            null,
                            *buildList {
                                if (single != null) add(MenuAction("ℹ información") { info = single })
                                add(
                                    MenuAction(if (folders.size == 1) "⊘ ocultar la carpeta ${folders[0].substringAfterLast('/')}" else "⊘ ocultar ${folders.size} carpetas") {
                                        folders.forEach(Settings::hideFolder)
                                        LocalMusic.reapplyFilters()
                                        endSelection()
                                    },
                                )
                            }.toTypedArray(),
                        )
                    },
                )
            }
        }
        toDelete?.let { list ->
            DeleteSheet(
                songs = list,
                player = player,
                onDone = {
                    toDelete = null
                    endSelection()
                },
                onCancel = { toDelete = null },
            )
        }
        info?.let { InfoSheet(it, onDismiss = { info = null }) }
        if (showSort) {
            val sortGroupsNow = !showingSongs
            SortSheet(
                choice = choice,
                groups = sortGroupsNow,
                onPick = { p -> Settings.saveSort(if (sortGroupsNow) tab.name else PhoneTab.SONGS.name, "${p.sort.name}:${if (p.descending) "desc" else "asc"}") },
                onDismiss = { showSort = false },
            )
        }
    }
}

/** Barra de abajo en modo selección: ▶ · ⇥ siguiente · + cola · ≡ playlist · ✕ eliminar · ⋯ más. */
@Composable
private fun SelectionBar(
    onPlay: () -> Unit,
    onNext: () -> Unit,
    onQueue: () -> Unit,
    onPlaylist: () -> Unit,
    onDelete: () -> Unit,
    onMore: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().background(Ctos.Surface, Ctos.shape).border(1.dp, Ctos.Phone.copy(alpha = 0.6f), Ctos.shape)) {
        listOf(
            Triple("▶", "reproducir", onPlay),
            Triple("⇥", "siguiente", onNext),
            Triple("+", "cola", onQueue),
            Triple("≡", "playlist", onPlaylist),
            Triple("✕", "eliminar", onDelete),
            Triple("⋯", "más", onMore),
        ).forEach { (icon, label, action) ->
            val color = if (label == "eliminar") Ctos.Error else Ctos.Text
            Column(
                Modifier.weight(1f).clickable(onClick = action).padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(icon, color = color, fontSize = 17.sp)
                Text(label, color = color, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

/** Confirmación antes de borrar archivos: cuántos, cuánto pesan y dónde están. Luego, el diálogo de Android. */
@Composable
private fun DeleteSheet(
    songs: List<LocalSong>,
    player: PlayerConnection,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uris = remember(songs) { songs.map { it.uri } }
    val size = produceState<Long?>(null, uris) { value = LocalFiles.totalSize(context, uris) }.value
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }

    fun finish(mediaDeleted: Boolean) {
        scope.launch {
            // Lo que se borra no puede seguir en la cola
            player.queue.withIndex().filter { it.value.mediaId in uris }.map { it.index }.sortedDescending().forEach(player::removeAt)
            val failed = LocalFiles.deleteDirect(context, uris, mediaAlreadyDeleted = mediaDeleted)
            LocalFiles.afterDelete(context, uris)
            working = false
            if (failed == 0) onDone() else result = "No se pudieron borrar $failed (vuelve a elegir su carpeta con + carpeta para dar permiso)."
        }
    }
    val systemConfirm =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            if (r.resultCode == android.app.Activity.RESULT_OK) {
                finish(mediaDeleted = true)
            } else {
                working = false
            }
        }
    androidx.activity.compose.BackHandler(onBack = onCancel)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Ctos.Surface, Ctos.shape)
                .border(1.dp, Ctos.Error.copy(alpha = 0.7f), Ctos.shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(Ctos.label("ELIMINAR DEL TELÉFONO"), color = Ctos.Error, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(
                "${songs.size} ${if (songs.size == 1) "canción" else "canciones"}" + (size?.let { " · ${formatSize(it)}" } ?: ""),
                color = Ctos.Text,
                fontSize = 13.sp,
            )
            Column(Modifier.fillMaxWidth().border(1.dp, Ctos.Border, Ctos.shape).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                songs.forEach { song ->
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Text(song.title, color = Ctos.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.folder, color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Text(
                "Se borran los archivos de la memoria o la SD. No se puede deshacer. Android te pedirá confirmar una vez más.",
                color = Ctos.Phone,
                fontSize = 12.sp,
            )
            Text("También se quitan de Mis playlists y de la cola.", color = Ctos.TextDim, fontSize = 11.sp)
            result?.let { Text(it, color = Ctos.Error, fontSize = 12.sp) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).height(46.dp).border(1.dp, Ctos.Border, Ctos.shape).clickable(onClick = onCancel), contentAlignment = Alignment.Center) {
                    Text("cancelar", color = Ctos.Text, fontSize = 13.sp)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .background(Ctos.Error.copy(alpha = 0.15f), Ctos.shape)
                        .border(1.dp, Ctos.Error, Ctos.shape)
                        .clickable(enabled = !working) {
                            working = true
                            result = null
                            val request = LocalFiles.deleteRequest(context, uris)
                            if (request != null) {
                                systemConfirm.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            } else {
                                finish(mediaDeleted = false)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) { Text(if (working) "borrando…" else "✕ eliminar ${songs.size}", color = Ctos.Error, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** ℹ información: archivo, carpeta, tamaño, formato, calidad aproximada y fechas. */
@Composable
private fun InfoSheet(
    song: LocalSong,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val file = produceState<FileInfo?>(null, song.uri) { value = LocalFiles.info(context, song.uri) }.value
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val date = remember { java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale("es", "MX")) }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(Modifier.fillMaxWidth().background(Ctos.Surface, Ctos.shape).border(1.dp, Ctos.Phone.copy(alpha = 0.7f), Ctos.shape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Ctos.label("INFORMACIÓN"), color = Ctos.Phone, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            val kbps = file?.sizeBytes?.takeIf { song.durationMs > 0 }?.let { it * 8 / song.durationMs }
            listOf(
                "título" to song.title,
                "artista" to song.artist.ifBlank { "—" },
                "álbum" to (song.album ?: "—"),
                "archivo" to (file?.name ?: "…"),
                "carpeta" to song.folder,
                "tamaño" to (file?.sizeBytes?.let(::formatSize) ?: "…"),
                "formato" to (file?.mime ?: "…") + (kbps?.let { " · ~$it kbps" } ?: ""),
                "duración" to formatTime(song.durationMs),
                "modificado" to (if (song.modified > 0) date.format(java.util.Date(song.modified * 1000)) else "—"),
            ).forEach { (label, value) ->
                Row {
                    Text(label, color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.width(96.dp))
                    Text(value, color = Ctos.Text, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatSize(bytes: Long) =
    when {
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        else -> "${bytes / 1000} KB"
    }

private fun sortText(
    song: LocalSong,
    sort: LocalSort,
) = when (sort) {
    LocalSort.ARTIST -> song.artist
    LocalSort.ALBUM -> song.album.orEmpty()
    LocalSort.FOLDER -> song.folder.substringAfterLast('/')
    else -> song.title
}

/** 312 canciones · ⇅ fecha ▼ · ⤮ · ▶ todo (y ◀ nombre dentro de un álbum, artista o carpeta). */
@Composable
private fun Toolbar(
    count: String,
    sort: SortChoice,
    groups: Boolean,
    onSort: () -> Unit,
    onShuffle: () -> Unit,
    onPlayAll: (() -> Unit)?,
    back: (() -> Unit)? = null,
    title: String? = null,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) {
            Text("◀", color = Ctos.Phone, fontSize = 15.sp, modifier = Modifier.clickable(onClick = back).padding(horizontal = 8.dp, vertical = 6.dp))
        }
        Column(Modifier.weight(1f)) {
            title?.let { Text(it, color = Ctos.Phone, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(count, color = Ctos.TextDim, fontSize = 12.sp)
        }
        val arrow = if (sort.descending) "▼" else "▲"
        ToolButton("⇅ ${sort.sort.labelFor(groups).substringBefore(' ').lowercase()} $arrow", active = true, onClick = onSort)
        ToolButton("aleatorio", icon = LineIcons.SHUFFLE, onClick = onShuffle)
        onPlayAll?.let { ToolButton("▶ todo", onClick = it) }
    }
}

@Composable
internal fun ToolButton(
    label: String,
    active: Boolean = false,
    accent: Color = Ctos.Phone,
    /** Ícono de línea en vez del texto (el ⤮ de las letras queda diminuto en algunas). */
    icon: String? = null,
    onClick: () -> Unit,
) {
    // Al menos 44 dp para el dedo (el ⤮ solo quedaba chico)
    Box(
        Modifier
            .padding(start = 6.dp)
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .pressable(onClick = onClick)
            .border(1.dp, if (active) accent else Ctos.Border, Ctos.shape)
            .semantics { contentDescription = label }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            LineIcon(icon, tint = if (active) accent else Ctos.Text, size = 20.dp)
        } else {
            Text(label, color = if (active) accent else Ctos.Text, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** Lista con índice A–Z a la derecha (tocar o arrastrar salta a esa letra), como Stellio. */
@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.IndexedList(
    keys: List<String>,
    letters: List<String>?,
    resetKey: Any,
    columns: Int? = null,
    row: @Composable (Int) -> Unit,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // A lo ancho, 2 canciones por renglón (el salto A–Z va al renglón de esa canción)
    val cols = columns ?: listColumns()
    // Otro orden, pestaña o carpeta: de vuelta arriba (si no, la lista sigue a la fila que estaba arriba)
    LaunchedEffect(resetKey) { listState.scrollToItem(0) }
    Row(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            adaptiveItemsIndexed(keys, cols, key = { _, key -> key }) { index, _ -> row(index) }
        }
        if (letters != null && keys.size > 20) {
            val index = remember(letters) { letters.withIndex().distinctBy { it.value } }
            fun jump(y: Float, height: Int) {
                val i = ((y / height) * index.size).toInt().coerceIn(0, index.lastIndex)
                scope.launch { listState.scrollToItem(index[i].index / cols) }
            }
            Column(
                Modifier
                    .width(20.dp)
                    .fillMaxHeight()
                    .pointerInput(index) { detectTapGestures { jump(it.y, size.height) } }
                    .pointerInput(index) { detectVerticalDragGestures { change, _ -> jump(change.position.y, size.height) } },
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                index.forEach { Text(it.value, color = Ctos.TextDim, fontSize = 9.sp) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocalSongRow(
    song: LocalSong,
    checked: Boolean?,
    nowPlaying: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    // Al seleccionar, el toque marca; si no, con «un toque reproduce» suena al momento
    val tapToPlay by com.kendo.lofi.data.Settings.tapToPlay.collectAsState()
    val direct = checked == null && tapToPlay
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (checked == true || nowPlaying) Ctos.PhoneSelection else Color.Transparent)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = if (direct) onDoubleClick else onClick,
                onDoubleClick = if (direct) null else onDoubleClick,
                onLongClick = onLongClick,
            ).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        checked?.let { Check(it) }
        Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
            Artwork(song.artworkUri, Modifier.fillMaxSize())
            if (nowPlaying) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Equalizer(isPlaying) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                song.title,
                color = if (nowPlaying) Ctos.Phone else Ctos.Text,
                fontSize = 13.sp,
                fontWeight = if (nowPlaying) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(song.artist.ifBlank { "Desconocido" }, song.folder.substringAfterLast('/')).joinToString(" · "),
                color = Ctos.TextDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(formatTime(song.durationMs), color = Ctos.TextDim, fontSize = 11.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LocalGroupRow(
    group: LocalGroup,
    subtitle: String?,
    checked: Boolean?,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (checked == true) Ctos.PhoneSelection else Color.Transparent)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = onLongClick,
            ).padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        checked?.let { Check(it) }
        FallbackArtwork(group.arts, Modifier.size(46.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            // Dos renglones: «…Volume 2» y «…Volume 3» se veían iguales cortados en uno
            Text(group.label, color = Ctos.Text, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle ?: songCount(group.songs.size), color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("${group.songs.size}", color = Ctos.Phone, fontSize = 12.sp)
    }
}

/** Carátula que, si una no carga (la canción no trae), prueba la siguiente del grupo. */
@Composable
private fun FallbackArtwork(
    urls: List<String>,
    modifier: Modifier,
    glyphSize: Int = 14,
) {
    var index by remember(urls) { mutableStateOf(0) }
    Artwork(urls.getOrNull(index), modifier, glyphSize = glyphSize, onError = { if (index < urls.lastIndex) index++ })
}

/** Álbum en la rejilla: carátula cuadrada, nombre (2 renglones) y artista · canciones. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumTile(
    group: LocalGroup,
    checked: Boolean?,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (checked == true) Ctos.PhoneSelection else Ctos.Background, Ctos.shape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = onLongClick,
            ).padding(4.dp),
    ) {
        Box {
            FallbackArtwork(group.arts, Modifier.fillMaxWidth().aspectRatio(1f), glyphSize = 28)
            checked?.let { Box(Modifier.align(Alignment.TopStart).background(Ctos.Background.copy(alpha = 0.7f), Ctos.smallShape).padding(start = 4.dp)) { Check(it) } }
        }
        // Siempre 2 renglones de alto: así la rejilla queda pareja
        Text(group.label, color = Ctos.Text, fontSize = 12.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        val artist = remember(group) { group.songs.groupingBy { it.artist }.eachCount().maxByOrNull { it.value }?.key.orEmpty() }
        Text(
            listOf(artist.ifBlank { null }, songCount(group.songs.size)).filterNotNull().joinToString(" · "),
            color = Ctos.TextDim,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Check(on: Boolean) {
    Text(if (on) "☑" else "☐", color = if (on) Ctos.Phone else Ctos.TextDim, fontSize = 18.sp, modifier = Modifier.padding(end = 8.dp))
}

/** Hoja para ordenar: las opciones de la pestaña y ▼ / ▲. Se recuerda por pestaña. */
@Composable
private fun SortSheet(
    choice: SortChoice,
    groups: Boolean,
    onPick: (SortChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val options = LocalSort.entries.filter { if (groups) it.forGroups else it.forSongs }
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
                .border(1.dp, Ctos.Phone.copy(alpha = 0.7f), Ctos.shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(Ctos.label("ORDENAR"), color = Ctos.Phone, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
            options.forEach { option ->
                val active = option == choice.sort
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (active) Ctos.PhoneSelection else Ctos.Surface)
                        .clickable {
                            onPick(SortChoice(option, option.newestFirst))
                        }.padding(horizontal = 8.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(if (active) "●" else "○", color = Ctos.Phone, fontSize = 13.sp, modifier = Modifier.width(24.dp))
                    Text(option.labelFor(groups), color = if (active) Ctos.Phone else Ctos.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(option.hint, color = Ctos.TextDim, fontSize = 11.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "▼ descendente", false to "▲ ascendente").forEach { (descending, label) ->
                    val active = descending == choice.descending
                    Box(
                        Modifier
                            .weight(1f)
                            .height(44.dp)
                            .background(if (active) Ctos.PhoneSelection else Ctos.Surface, Ctos.shape)
                            .border(1.dp, if (active) Ctos.Phone else Ctos.Border, Ctos.shape)
                            .clickable { onPick(choice.copy(descending = descending)) },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = if (active) Ctos.Phone else Ctos.TextDim, fontSize = 13.sp) }
                }
            }
            // La hoja ya no se cierra al tocar una opción (no dejaba elegir también ▼/▲): se cierra aquí
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(48.dp)
                    .background(Ctos.Phone, Ctos.shape)
                    .pressable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Text("listo", color = Ctos.Background, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            Hint("Cada pestaña recuerda su orden.")
        }
    }
}

/** Carpetas elegidas a mano (sirve para la tarjeta SD si MediaStore no la indexa): + carpeta, ✕ para quitar. */
@Composable
internal fun LocalFolders(onChanged: () -> Unit) {
    val context = LocalContext.current
    val folders by Settings.musicFolders.collectAsState()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            // Lectura y escritura (escritura para poder eliminar canciones desde TELÉFONO)
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .recoverCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            Settings.addMusicFolder(uri.toString())
            onChanged()
        }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CtosButton("+ carpeta", onClick = { picker.launch(null) })
        folders.forEach { folder ->
            CtosButton("${LocalMusic.folderLabel(folder)} ✕", color = Ctos.Cyan, onClick = {
                runCatching { context.contentResolver.releasePersistableUriPermission(folder.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                Settings.removeMusicFolder(folder)
                onChanged()
            })
        }
    }
}

