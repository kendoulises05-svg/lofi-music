package com.kendo.lofi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.withoutBlockedGenres
import com.kendo.lofi.data.Recents
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import moe.rukamori.archivetune.innertube.models.YTItem

/** Pestañas de Buscar: «todo» mezcla lo parecido (resumen de YouTube); las demás filtran un tipo. */
private enum class SearchKind(
    val label: String,
    val filter: YouTube.SearchFilter?,
) {
    ALL("TODO", null),
    SONGS("CANCIONES", YouTube.SearchFilter.FILTER_SONG),
    ARTISTS("ARTISTAS", YouTube.SearchFilter.FILTER_ARTIST),
    ALBUMS("ÁLBUMES", YouTube.SearchFilter.FILTER_ALBUM),
    PLAYLISTS("PLAYLISTS", YouTube.SearchFilter.FILTER_FEATURED_PLAYLIST),
}

/** Secciones del resumen que no son música para Lofi Music (los videos van en Lofi Video). */
private val VIDEO_SECTIONS = setOf("videos", "episodes", "episodios", "podcasts", "profiles", "perfiles")

/** Un video (oficial, de usuario o episodio) en vez de una canción. */
private fun isVideo(item: YTItem): Boolean {
    // Si YouTube no dice el tipo, los videos se delatan por las vistas («16 K visualizaciones»); las canciones no las traen
    if (VIEWS.containsMatchIn(item.detail())) return true
    val song = item as? SongItem ?: return false
    val type = song.endpoint?.watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType
    return song.isPodcast || (type != null && type != MUSIC_VIDEO_TYPE_ATV)
}

private val VIEWS = Regex("visualizaci|vistas|views", RegexOption.IGNORE_CASE)

/** YouTube a veces manda los títulos de las secciones en inglés. */
private fun sectionTitle(title: String) =
    when (title.trim().lowercase()) {
        "top result", "top results" -> "lo más parecido"
        "songs" -> "canciones"
        "albums" -> "álbumes"
        "artists" -> "artistas"
        "community playlists", "featured playlists", "playlists" -> "playlists"
        else -> title
    }

/** Estado de la búsqueda; vive mientras la app está abierta para no perder resultados al cambiar de pestaña. */
class SearchState {
    var query by mutableStateOf("")
    var searchedQuery by mutableStateOf("")
    var kind by mutableIntStateOf(0)
    var results by mutableStateOf<List<YTItem>>(emptyList())

    /** «todo»: secciones del resumen de YouTube (resultado principal, canciones, videos, álbumes…). */
    var sections by mutableStateOf<List<Pair<String, List<YTItem>>>>(emptyList())
    var topArtist by mutableStateOf<ArtistItem?>(null)
    var selected by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var suggestions by mutableStateOf<List<String>>(emptyList())
    var focused by mutableStateOf(false)
    var job: Job? = null
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchScreen(
    state: SearchState,
    player: PlayerConnection,
    actions: Actions,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val recentSearches by Recents.searches.collectAsState()
    val haptics = LocalHapticFeedback.current

    fun search(text: String = state.query) {
        state.query = text
        val query = text.trim()
        val kind = SearchKind.entries[state.kind]
        focus.clearFocus()
        keyboard?.hide()
        state.suggestions = emptyList()
        if (query.isEmpty()) return
        Recents.addSearch(query)
        state.searchedQuery = query
        state.job?.cancel()
        state.selected = null
        state.loading = true
        state.status = null
        state.job =
            scope.launch {
                // En «todo» y CANCIONES también se pide el resumen (artista principal arriba; en «todo», todas sus secciones)
                val summary = if (kind == SearchKind.ALL || kind == SearchKind.SONGS) async { YouTube.searchSummary(query).getOrNull() } else null
                if (kind == SearchKind.ALL) {
                    val page = summary?.await()
                    state.results = emptyList()
                    state.sections =
                        page?.summaries.orEmpty()
                            .filterNot { GenreBlock.hasBlockedKeyword(it.title) }
                            // Los videos (covers, IA, en vivo, episodios) van en Lofi Video, no aquí
                            .filterNot { it.title.trim().lowercase() in VIDEO_SECTIONS }
                            .map { sectionTitle(it.title) to it.items.filterNot(::isVideo).withoutBlockedGenres(context) }
                            .filter { it.second.isNotEmpty() }
                    state.status = if (page == null) "No se pudo buscar" else if (state.sections.isEmpty()) "Sin resultados" else null
                } else {
                    state.sections = emptyList()
                    YouTube
                        .search(query, kind.filter!!)
                        .onSuccess { result ->
                            state.results = result.items.withoutBlockedGenres(context)
                            state.status = if (state.results.isEmpty()) "Sin resultados" else null
                        }.onFailure {
                            state.results = emptyList()
                            state.status = "No se pudo buscar: ${it.message}"
                        }
                }
                state.topArtist =
                    summary
                        ?.await()
                        ?.summaries
                        ?.firstOrNull()
                        ?.items
                        ?.firstOrNull()
                        ?.let { it as? ArtistItem }
                        ?.let { listOf(it).withoutBlockedGenres(context).firstOrNull() }
                state.loading = false
            }
    }

    // Sugerencias mientras escribe (300 ms sin teclear), sin géneros bloqueados
    LaunchedEffect(state.query, state.focused) {
        val query = state.query.trim()
        if (!state.focused || query.length < 2 || query == state.searchedQuery) {
            state.suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        state.suggestions =
            YouTube
                .searchSuggestions(query)
                .getOrNull()
                ?.queries
                ?.filterNot(GenreBlock::hasBlockedKeyword)
                ?.take(6)
                .orEmpty()
    }

    Column(Modifier.fillMaxSize()) {
        Frame(null) {
            val landscape = isLandscape()
            val searchField: @Composable (Modifier) -> Unit = { fieldModifier ->
                BasicTextField(
                    value = state.query,
                    onValueChange = { state.query = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Ctos.Text, fontFamily = Ctos.BodyFont, fontSize = 14.sp),
                    cursorBrush = SolidColor(Ctos.Blue),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = fieldModifier.onFocusChanged { state.focused = it.isFocused },
                    decorationBox = { inner ->
                        Row(Modifier.heightIn(min = 48.dp).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("❯ ", color = Ctos.Blue, fontSize = 14.sp)
                            // El texto de ayuda va en el mismo renglón que lo que se escribe (antes quedaba arriba y el ❯ abajo)
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (state.query.isEmpty()) Text("artista, canción, álbum…", color = Ctos.TextDim, fontSize = 14.sp)
                                inner()
                            }
                            if (state.query.isNotEmpty()) {
                                Text("✕", color = Ctos.TextDim, fontSize = 14.sp, modifier = Modifier.clickable { state.query = "" }.padding(horizontal = 14.dp, vertical = 12.dp))
                            }
                        }
                    },
                )
            }
            val kindTabs: @Composable (Modifier) -> Unit = { rowModifier ->
                Row(rowModifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SearchKind.entries.forEachIndexed { i, kind ->
                        CtosButton(kind.label.lowercase(), active = i == state.kind, onClick = {
                            state.kind = i
                            if (state.searchedQuery.isNotEmpty()) search(state.searchedQuery)
                        })
                    }
                }
            }
            // A lo ancho: campo y pestañas en un solo renglón (la altura es lo que falta)
            if (landscape) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    searchField(Modifier.weight(0.45f))
                    kindTabs(Modifier.weight(0.55f))
                }
            } else {
                searchField(Modifier.fillMaxWidth())
            }
            // Sugerencias mientras escribe
            state.suggestions.forEach { suggestion ->
                Text(
                    "⌕ $suggestion",
                    color = Ctos.Text,
                    fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().clickable { search(suggestion) }.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            // Recientes cuando el campo está vacío
            if (state.query.isEmpty() && recentSearches.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("recientes:", color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
                    // Toque = buscar · mantener presionada = quitarla (se acumulaban sin forma de borrarlas)
                    recentSearches.forEach { recent ->
                        Box(
                            Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                                .combinedClickable(
                                    onClick = { search(recent) },
                                    onLongClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        Recents.removeSearch(recent)
                                    },
                                ).padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(recent, color = Ctos.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                    CtosButton("✕ todo", color = Ctos.Error, onClick = Recents::clearSearches)
                }
                GestureHint("mantén presionada una reciente para quitarla")
            }
            if (!landscape) kindTabs(Modifier.fillMaxWidth())
        }
        val kind = SearchKind.entries[state.kind]
        val landscape = isLandscape()
        // A lo ancho, la tarjeta del artista va dentro de la lista (se desplaza con ella) para no tapar resultados
        val showArtist = kind == SearchKind.ALL || kind == SearchKind.SONGS
        if (showArtist && !landscape) state.topArtist?.let { TopArtistCard(it, actions) }
        Frame(kind.label, Modifier.weight(1f).padding(top = 8.dp)) {
            if (state.loading) Spinner("buscando…")
            state.status?.let { Message(it) }
            if (!state.loading && state.status == null && state.results.isEmpty() && state.sections.isEmpty()) {
                Message("Escribe un artista, canción, álbum o playlist.")
            }
            val cols = listColumns()
            LazyColumn(Modifier.weight(1f)) {
                if (showArtist && landscape) state.topArtist?.let { artist -> item(key = "artista") { TopArtistCard(artist, actions) } }
                // «todo»: cada sección del resumen con su título (lo parecido a lo que buscaste)
                state.sections.forEach { (title, items) ->
                    item(key = "t-$title") {
                        Text(
                            Ctos.label(title),
                            color = Ctos.Blue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
                        )
                    }
                    adaptiveItemsIndexed(items, cols, key = { i, item -> "$title-$i-${item.id}" }) { _, item ->
                        YTItemRow(item, selected = item.id == state.selected, player = player, actions = actions, onSelect = { state.selected = item.id })
                    }
                }
                adaptiveItemsIndexed(state.results, cols, key = { i, item -> "$i-${item.id}" }) { _, item ->
                    YTItemRow(item, selected = item.id == state.selected, player = player, actions = actions, onSelect = { state.selected = item.id })
                }
            }
            if (state.results.isNotEmpty() || state.sections.isNotEmpty()) {
                GestureHint(if (kind == SearchKind.SONGS) "doble toque ▶ · desliza → cola · ← radio · mantener ⋯" else "toque: abrir · doble toque ▶ · mantener ⋯", songs = kind == SearchKind.SONGS)
            }
        }
    }
}
