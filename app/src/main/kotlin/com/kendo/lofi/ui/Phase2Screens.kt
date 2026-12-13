package com.kendo.lofi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.data.Discover
import com.kendo.lofi.data.Genres
import com.kendo.lofi.data.History
import com.kendo.lofi.data.LyricLine
import com.kendo.lofi.data.Lyrics
import com.kendo.lofi.data.Play
import com.kendo.lofi.data.QueueEntry
import com.kendo.lofi.data.QueueHistory
import com.kendo.lofi.data.RecentSong
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.SleepTimer
import com.kendo.lofi.download.DownloadRequest
import com.kendo.lofi.download.Downloaded
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.download.JobState
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.models.SongItem

// --- carátula propia de "Música que me gusta" ----------------------------------------

/** Carátula de "Música que me gusta" al estilo ctOS: ♥ entre las esquinas 「 」 (en vez del pulgar de YouTube). */
@Composable
fun LikedArt(modifier: Modifier = Modifier) {
    Box(modifier.background(Ctos.Panel, Ctos.shape).border(1.dp, Ctos.Blue.copy(alpha = 0.7f), Ctos.shape)) {
        if (Ctos.brackets) {
            Text("「", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
            Text("」", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp))
        }
        Text("♥︎", color = Ctos.Cyan, fontSize = 34.sp, modifier = Modifier.align(Alignment.Center))
    }
}

// --- letra ------------------------------------------------------------------------------

/**
 * Letra sincronizada (LRCLIB) en el lugar de la carátula de Sonando: toda la letra, la línea que suena
 * resaltada y centrada sola; tocar una línea salta a ese momento.
 */
@Composable
fun LyricsPanel(
    player: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val meta = player.current
    val id = player.currentId
    val lines =
        produceState<List<LyricLine>?>(null, id) {
            value = null
            if (id == null || meta == null || id.startsWith("content://")) {
                value = emptyList()
                return@produceState
            }
            val artist = meta.artist?.toString().orEmpty().substringBefore(", ")
            value = Lyrics.fetch(context, artist, meta.title?.toString().orEmpty(), (player.durationMs / 1000).toInt().takeIf { it > 0 }) ?: emptyList()
        }.value
    val current = lines?.let { Lyrics.currentLine(it, player.positionMs / 1000.0) }
    val listState = rememberLazyListState()
    LaunchedEffect(current) { current?.let { listState.animateScrollToItem((it - 3).coerceAtLeast(0)) } }
    Column(modifier.fillMaxSize().border(1.dp, Ctos.Border, Ctos.shape).background(Ctos.Surface, Ctos.shape)) {
        Text(Ctos.label("LETRA"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
        when {
            lines == null -> Spinner("buscando la letra…")
            lines.isEmpty() -> Message("Sin letra para esta canción.")
            else ->
                LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
                    itemsIndexed(lines) { i, line ->
                        Text(
                            line.text.ifBlank { "♪" },
                            color = if (i == current) Ctos.Cyan else Ctos.TextDim,
                            fontSize = if (i == current) 16.sp else 14.sp,
                            fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = line.seconds != null) {
                                        line.seconds?.let { s -> if (player.durationMs > 0) player.seekToFraction((s * 1000 / player.durationMs).toFloat()) }
                                    }.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
        }
    }
}

// --- descubrir --------------------------------------------------------------------------

/** Descubrir: una tanda por arranque de la app (y otra con ↻). */
class DiscoverState {
    var songs by mutableStateOf<Result<List<SongItem>>?>(null)
    var round by mutableIntStateOf(0)
}

@Composable
fun DiscoverScreen(
    state: DiscoverState,
    player: PlayerConnection,
    actions: Actions,
    loggedIn: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableIntStateOf(-1) }

    fun load() {
        state.songs = null
        state.round++
        scope.launch { state.songs = runCatching { Discover.batch(context) } }
    }
    LaunchedEffect(loggedIn) { if (state.songs == null && state.round == 0 && loggedIn) load() }

    Column(Modifier.fillMaxSize()) {
        Frame(null) {
            val buttons: @Composable () -> Unit = {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val songs = state.songs?.getOrNull().orEmpty()
                    KeyButton("▶ reproducir los ${songs.size}", active = songs.isNotEmpty(), onClick = {
                        if (songs.isNotEmpty()) actions.playList(songs, 0, "descubrimientos")
                    })
                    KeyButton("↻ otra tanda", onClick = { load() })
                }
            }
            // A lo ancho, el texto y los botones en un renglón (deja más lugar a la lista)
            if (isLandscape()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { Message("Canciones que nunca has escuchado, parecidas a lo que escuchas y te gusta. Máximo 2 por artista.") }
                    buttons()
                }
            } else {
                Message("Canciones que nunca has escuchado, parecidas a lo que escuchas y te gusta. Máximo 2 por artista.")
                buttons()
            }
        }
        Frame("canciones nuevas", Modifier.weight(1f).padding(top = 8.dp)) {
            val result = state.songs
            when {
                !loggedIn -> Message("Inicia sesión para descubrir música con tus me gusta.")
                result == null -> Spinner("buscando canciones nuevas para ti…")
                result.isFailure -> Message("No pude buscar canciones nuevas: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
                result.getOrThrow().isEmpty() -> Message("Escucha o dale ♡ a algunas canciones y aquí saldrán otras nuevas.")
                else -> {
                    val songs = result.getOrThrow()
                    val cols = listColumns()
                    LazyColumn(Modifier.weight(1f)) {
                        adaptiveItemsIndexed(songs, cols, key = { _, s -> s.id }) { index, song ->
                            YTItemRow(
                                song,
                                selected = index == selected,
                                player = player,
                                actions = actions,
                                onSelect = { selected = index },
                                onDoubleClick = { actions.playList(songs, index, "descubrimientos") },
                            )
                        }
                    }
                    GestureHint("doble toque ▶ · desliza → cola · ← radio · mantener ⋯", songs = true)
                }
            }
        }
    }
}

// --- estadísticas -----------------------------------------------------------------------

private data class Stats(
    val plays: Int,
    val hours: Double,
    val genres: List<Pair<String, Int>>,
    val moods: List<Pair<String, Int>>,
    val artists: List<Pair<String, Int>>,
)

/** Los [top] más repetidos; «yuragi» y «Yuragi» cuentan como uno (se muestra la forma más usada). */
private fun List<String>.ranked(top: Int) =
    groupBy { it.trim().lowercase() }
        .values
        .map { spellings -> spellings.groupingBy { it }.eachCount().maxBy { it.value }.key to spellings.size }
        .sortedByDescending { it.second }
        .take(top)

/** Lo que más escuchas en 30 días; tocar un género, mood o artista lo pone en aleatorio. */
@Composable
fun StatsScreen(player: PlayerConnection) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    val stats =
        produceState<Stats?>(null, reload) {
            val plays = History.plays(context, days = 30)
            value =
                Stats(
                    plays = plays.size,
                    hours = plays.sumOf { it.seconds } / 3600.0,
                    genres = plays.map { it.genre }.filter { it.isNotBlank() && it != Genres.UNKNOWN }.ranked(8),
                    moods = plays.flatMap { it.moods }.ranked(6),
                    artists = plays.map { it.artist }.filter(String::isNotBlank).ranked(8),
                )
        }.value

    /** Tu música de un género, mood o artista (del historial), en aleatorio. */
    fun playCategory(
        name: String,
        match: (Play) -> Boolean,
    ) {
        scope.launch {
            val songs =
                History
                    .plays(context)
                    .filter(match)
                    .distinctBy { it.id }
                    .shuffled()
                    .map { RecentSong(it.id, it.title, it.artist, it.art, null).toMediaItem() }
            if (songs.isNotEmpty()) player.play(songs, title = "$name · aleatorio")
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(Ctos.label("LO QUE MÁS ESCUCHAS · 30 DÍAS"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("↻", color = Ctos.TextDim, fontSize = 16.sp, modifier = Modifier.clickable { reload++ }.padding(8.dp))
            }
            // Last.fm conectado: el perfil completo está allá
            val lastFmUser by com.kendo.lofi.lastfm.LastFm.user.collectAsState()
            val context = androidx.compose.ui.platform.LocalContext.current
            lastFmUser?.let { user ->
                Text(
                    "ver mi perfil de Last.fm ↗",
                    color = Ctos.Cyan,
                    fontSize = 12.sp,
                    modifier =
                        Modifier
                            .clickable {
                                context.startActivity(
                                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.last.fm/user/" + android.net.Uri.encode(user))),
                                )
                            }.padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
        when {
            stats == null -> item { Spinner("contando…") }
            stats.plays == 0 -> item { Message("Aún no hay historial: cada canción cuenta cuando pasa de los 30 segundos.") }
            else -> {
                item {
                    Text(
                        (if (stats.plays == 1) "1 canción" else "${stats.plays} canciones") + " · " +
                            (if (stats.hours < 1) "${Math.round(stats.hours * 60)} min" else "${"%.1f".format(stats.hours)} h") + " de música",
                        color = Ctos.Text,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    GestureHint("toca un género, mood o artista para escucharlo en aleatorio")
                }
                chart("géneros", stats.genres) { g -> playCategory(g) { it.genre == g } }
                chart("moods", stats.moods) { m -> playCategory(m) { m in it.moods } }
                chart("artistas", stats.artists) { a -> playCategory(a) { it.artist.equals(a, ignoreCase = true) } }
            }
        }
    }
}

/** Barras de bloques ▰▱ con porcentaje, como el `chart` de lofi de terminal. */
private fun LazyListScope.chart(
    title: String,
    rows: List<Pair<String, Int>>,
    onClick: (String) -> Unit,
) {
    item {
        Text(
            Ctos.label(title),
            color = Ctos.Blue,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 4.dp),
        )
    }
    if (rows.isEmpty()) {
        item { Hint("—") }
        return
    }
    val total = rows.sumOf { it.second }.toDouble()
    val peak = rows.first().second
    items(rows, key = { "$title-${it.first}" }) { (name, count) ->
        val filled = maxOf(1, Math.round(12.0 * count / peak).toInt())
        Row(
            Modifier.fillMaxWidth().clickable { onClick(name) }.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, color = Ctos.Text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(120.dp))
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = Ctos.Blue)) { append("▰".repeat(filled)) }
                    withStyle(SpanStyle(color = Ctos.Border)) { append("▱".repeat(12 - filled)) }
                },
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
            )
            Text("${Math.round(100 * count / total)}%", color = Ctos.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End)
            Text(" ($count)", color = Ctos.TextDim, fontSize = 11.sp)
        }
    }
}

// --- historial de sonando ---------------------------------------------------------------

/** Las colas que sonaron (álbumes, playlists, radios…); tocar una la vuelve a poner. */
@Composable
fun QueueHistoryList(
    player: PlayerConnection,
    menu: MenuHost,
    modifier: Modifier = Modifier,
) {
    val entries by QueueHistory.entries.collectAsState()
    if (entries.isEmpty()) {
        Message("Aún no hay colas guardadas. Pon un álbum, playlist o radio.")
        return
    }
    fun restore(entry: QueueEntry) = player.play(entry.songs.map { it.toMediaItem() }, entry.startIndex, entry.title)
    LazyColumn(modifier) {
        items(entries, key = { "${it.savedAt}-${it.title}" }) { entry ->
            ItemRow(
                icon = "≡",
                title = entry.title,
                subtitle = "${songCount(entry.songs.size)} · ${ago(entry.savedAt)}",
                detail = "",
                selected = false,
                onClick = { restore(entry) },
                onDoubleClick = { restore(entry) },
                onLongClick = {
                    menu.show(
                        entry.title,
                        songCount(entry.songs.size),
                        MenuAction("▶ volver a poner") { restore(entry) },
                        MenuAction("✕ borrar del historial") { QueueHistory.remove(entry) },
                    )
                },
            )
        }
    }
}

private fun ago(millis: Long): String {
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> "ahora"
        minutes < 60 -> "hace $minutes min"
        minutes < 24 * 60 -> "hace ${minutes / 60} h"
        else -> "hace ${minutes / (24 * 60)} d"
    }
}

// --- descargas --------------------------------------------------------------------------


/** Cómo se ordenan las descargas: «recientes» sigue el orden de la lista de donde salieron (tus me gusta). */
private enum class DownloadSort(
    val label: String,
) {
    RECENT("recientes"),
    TITLE("título"),
    ARTIST("artista"),
}

/**
 * Descargas: arriba lo que baja (o espera, o falló) con su barra; abajo lo ya descargado, con carátula.
 * Las canciones se reproducen desde el archivo, sin internet.
 */
@Composable
fun DownloadsPage(
    folder: String?,
    player: PlayerConnection,
    menu: MenuHost,
) {
    val all by Downloads.items.collectAsState()
    var sort by remember { mutableStateOf(DownloadSort.RECENT) }
    // Filtro por género, como una playlist automática: los archivos no se mueven de carpeta
    val context = androidx.compose.ui.platform.LocalContext.current
    val knownGenres by com.kendo.lofi.local.LocalGenres.known.collectAsState()
    val classifying by com.kendo.lofi.local.LocalGenres.working.collectAsState()
    var genre by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(all.size) { com.kendo.lofi.local.LocalGenres.classifyDownloads(context) }
    val inFolder = remember(all, folder) { all.filter { folder == null || it.folder == folder }.distinctBy { it.uri } }
    val genres =
        remember(inFolder, knownGenres) {
            inFolder.groupingBy { com.kendo.lofi.local.LocalGenres.ofDownload(it, knownGenres) }.eachCount()
                .entries.sortedWith(compareBy<Map.Entry<String, Int>> { it.key == com.kendo.lofi.data.Genres.UNKNOWN }.thenByDescending { it.value })
        }
    val songs =
        remember(all, folder, sort, genre, knownGenres) {
            // Un mismo archivo puede estar dos veces (el sencillo y la del álbum): se muestra una
            val list =
                all.withIndex()
                    .filter { folder == null || it.value.folder == folder }
                    .distinctBy { it.value.uri }
                    .filter { genre == null || com.kendo.lofi.local.LocalGenres.ofDownload(it.value, knownGenres) == genre }
            when (sort) {
                // Las de antes de 2.0 no tienen fecha: quedan en el orden en que se bajaron
                DownloadSort.RECENT -> list.sortedWith(compareByDescending<IndexedValue<Downloaded>> { it.value.added }.thenByDescending { it.index })
                DownloadSort.TITLE -> list.sortedBy { it.value.title.lowercase() }
                DownloadSort.ARTIST -> list.sortedBy { "${it.value.artist} ${it.value.title}".lowercase() }
            }.map { it.value }
        }
    fun playFrom(index: Int) = player.play(songs.map { it.toMediaItem() }, index, "descargas · ${genre ?: folder ?: "todas"}")
    val cols = listColumns()
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "queue") { DownloadQueuePanel() }
        item(key = "buttons") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            ) {
                KeyButton("▶ reproducir", active = songs.isNotEmpty(), onClick = { if (songs.isNotEmpty()) playFrom(0) })
                KeyButton("⤮ aleatorio", active = songs.isNotEmpty(), onClick = {
                    if (songs.isNotEmpty()) player.play(songs.shuffled().map { it.toMediaItem() }, 0, "descargas · aleatorio")
                })
                Box(Modifier.weight(1f))
                // Un toque cambia el orden (como el de Stellio)
                KeyButton("⇅ ${sort.label}", onClick = { sort = DownloadSort.entries[(sort.ordinal + 1) % DownloadSort.entries.size] })
            }
        }
        if (genres.size > 1) {
            item(key = "genres") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GenreChip("todas · ${inFolder.size}", genre == null) { genre = null }
                    genres.forEach { (name, count) ->
                        GenreChip("$name · $count", genre == name) { genre = if (genre == name) null else name }
                    }
                    if (classifying) Text("clasificando…", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
        item(key = "path") {
            Text(
                "${songCount(songs.size)} · Música/${Settings.downloadDir}/${folder ?: ""}",
                color = Ctos.TextDim,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (songs.isEmpty()) {
            item(key = "empty") { Message("Aún no hay descargas. Toca ↓ en Sonando, o en el menú ⋯ de una canción, álbum o playlist.") }
        }
        adaptiveItemsIndexed(songs, cols, key = { _, d -> d.id }) { index, d ->
            ItemRow(
                icon = "↓",
                title = d.title,
                subtitle = listOfNotNull(d.artist.ifBlank { null }, d.album).joinToString(" · "),
                detail = formatSeconds(d.durationSeconds),
                selected = false,
                song = true,
                art = d.cover?.let { "file://$it" } ?: "",
                nowPlaying = d.id == player.currentId,
                isPlaying = player.isPlaying,
                onClick = { playFrom(index) },
                onDoubleClick = { playFrom(index) },
                onLongClick = {
                    menu.show(
                        d.title,
                        d.artist,
                        MenuAction("▶ reproducir") { playFrom(index) },
                        MenuAction("+ agregar a la cola") { player.addToQueue(listOf(d.toMediaItem())) },
                        MenuAction("✕ borrar descarga") { Downloads.delete(d) },
                    )
                },
            )
        }
        item(key = "hint") { GestureHint("toque ▶ · mantener ⋯ (borrar)") }
    }
}

/** Un género de la fila de Descargas: toque = filtrar; otro toque = quitar el filtro. */
@Composable
private fun GenreChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        label,
        color = if (selected) Ctos.Blue else Ctos.Text,
        fontSize = 12.sp,
        maxLines = 1,
        modifier =
            Modifier
                .heightIn(min = 40.dp)
                .pressable(onClick = onClick)
                .background(if (selected) Ctos.Selection else Ctos.Background, Ctos.shape)
                .border(1.dp, if (selected) Ctos.Blue else Ctos.Border, Ctos.shape)
                .padding(horizontal = 12.dp, vertical = 11.dp),
    )
}

/** Lo que baja, espera o falló. No ocupa nada si la cola está vacía. */
@Composable
private fun DownloadQueuePanel() {
    val jobs by Downloads.jobs.collectAsState()
    val progress by Downloads.progress.collectAsState()
    if (jobs.isEmpty()) return
    val active = jobs.filter { it.state != JobState.FAILED }
    val failed = jobs.filter { it.state == JobState.FAILED }
    var showQueue by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(Ctos.Panel, Ctos.shape)
            .border(1.dp, Ctos.Border, Ctos.shape)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
    ) {
        if (active.isNotEmpty()) {
            val current = active.firstOrNull { it.state == JobState.RUNNING || it.state == JobState.NETWORK } ?: active.first()
            val p = progress
            Text(
                when {
                    current.state == JobState.NETWORK -> if (Settings.wifiOnly.value) "Esperando wifi" else "Esperando internet"
                    p != null -> "Bajando ${minOf(p.done + 1, p.total)} de ${p.total}"
                    else -> "En cola · ${active.size}"
                },
                color = Ctos.Cyan,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(current.request.title, color = Ctos.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, end = 8.dp))
            current.error?.let { Text("reintentando · $it", color = Ctos.Warning, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val percent = if (current.state == JobState.RUNNING) p?.percent ?: 0 else 0
            ProgressLine(percent / 100f, Modifier.padding(top = 8.dp, end = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (active.size > 1) "${active.size - 1} más en cola" else "la última",
                    color = Ctos.TextDim,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                if (active.size > 1) TextAction(if (showQueue) "ocultar" else "ver cola") { showQueue = !showQueue }
                TextAction("cancelar todo") { Downloads.remove(active.map { it.id }) }
            }
            if (showQueue) {
                active.drop(1).take(50).forEach { job ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "· ${job.request.title}",
                            color = Ctos.TextDim,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextAction("✕") { Downloads.remove(listOf(job.id)) }
                    }
                }
                if (active.size > 51) Text("… y ${active.size - 51} más", color = Ctos.TextDim, fontSize = 11.sp)
            }
        }
        if (failed.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = if (active.isEmpty()) 0.dp else 6.dp)) {
                Text("${failed.size} con error", color = Ctos.Error, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextAction("reintentar") { Downloads.retry() }
                TextAction("quitar") { Downloads.clearFailed() }
            }
            failed.take(20).forEach { job ->
                Text(
                    "${job.request.title} — ${job.error ?: "error"}",
                    color = Ctos.TextDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp, bottom = 2.dp),
                )
            }
        }
    }
}

/** Botón de texto chico con área de toque de 44 dp. */
@Composable
private fun TextAction(
    label: String,
    onClick: () -> Unit,
) {
    Text(
        label,
        color = Ctos.Blue,
        fontSize = 12.sp,
        modifier = Modifier.heightIn(min = 44.dp).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 13.dp),
    )
}

/** Barra fina de avance, en el acento del tema. */
@Composable
fun ProgressLine(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxWidth().height(3.dp).background(Ctos.Border, Ctos.shape)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).background(Ctos.Blue, Ctos.shape))
    }
}

fun Downloaded.toMediaItem() =
    RecentSong(id, title, artist, cover?.let { "file://$it" }, durationSeconds).toMediaItem()
