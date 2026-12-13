package com.kendo.lofi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.data.MyPlaylist
import com.kendo.lofi.data.MyPlaylists
import com.kendo.lofi.data.RecentSong
import com.kendo.lofi.ui.theme.Ctos
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.PlaylistItem

private fun RecentSong.isLocal() = id.startsWith("content://")

/** Pedido de "agregar a playlist" (desde ⋮ de Sonando o mantener presionado una canción, álbum o carpeta). */
object PlaylistPicker {
    data class Request(
        val songs: List<RecentSong>,
        val title: String,
    )

    var request by mutableStateOf<Request?>(null)
        private set

    fun open(
        songs: List<RecentSong>,
        title: String,
    ) {
        if (songs.isNotEmpty()) request = Request(songs, title)
    }

    fun close() {
        request = null
    }
}

/** Campo de una línea para nombrar o renombrar una playlist. */
@Composable
private fun NameField(
    initial: String,
    button: String,
    onDone: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            textStyle = TextStyle(color = Ctos.Text, fontFamily = Ctos.BodyFont, fontSize = 14.sp),
            cursorBrush = SolidColor(Ctos.Cyan),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onDone(name) }),
            modifier = Modifier.weight(1f).border(1.dp, Ctos.Cyan.copy(alpha = 0.6f), Ctos.shape).padding(10.dp),
            decorationBox = { inner ->
                Box {
                    if (name.isEmpty()) Text("nombre de la playlist", color = Ctos.TextDim, fontSize = 14.sp)
                    inner()
                }
            },
        )
        KeyButton(button, onClick = { if (name.isNotBlank()) onDone(name) }, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Hoja "agregar a playlist": Mis playlists (mezcladas) y, si son de YouTube, las de tu cuenta. */
@Composable
fun BoxScope.PlaylistPickerSheet(
    actions: Actions,
    onMessage: (String) -> Unit,
) {
    val request = PlaylistPicker.request ?: return
    BackHandler(onBack = PlaylistPicker::close)
    val mine by MyPlaylists.all.collectAsState()
    var creating by remember(request) { mutableStateOf(mine.isEmpty()) }
    val onlyYouTube = request.songs.none { it.isLocal() }
    val account by AuthStore.account.collectAsState()
    val accountPlaylists =
        produceState<List<PlaylistItem>?>(null, request, account) {
            value =
                if (!onlyYouTube || account == null) {
                    emptyList()
                } else {
                    YouTube.library("FEmusic_liked_playlists").getOrNull()?.items?.filterIsInstance<PlaylistItem>()?.let { all ->
                        val own = all.filterNot { it.id.removePrefix("VL") == "LM" || it.id.startsWith("RD") }
                        own.filter { it.isEditable }.ifEmpty { own }
                    } ?: emptyList()
                }
        }.value

    fun addToMine(id: String) {
        val playlist = MyPlaylists.get(id) ?: return
        val added = MyPlaylists.add(id, request.songs)
        onMessage(if (added == 0) "Ya estaba en ${playlist.name}" else "+ $added a ${playlist.name}")
        PlaylistPicker.close()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = PlaylistPicker::close),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .background(Ctos.Surface, Ctos.shape)
                .border(1.dp, Ctos.Cyan.copy(alpha = 0.7f), Ctos.shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Text(Ctos.label("AGREGAR A PLAYLIST"), color = Ctos.Cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(
                if (request.songs.size == 1) request.title else "${request.title} · ${songCount(request.songs.size)}",
                color = Ctos.TextDim,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            LazyColumn {
                item {
                    Text("MIS PLAYLISTS · RED y teléfono juntos", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
                }
                item {
                    if (creating) {
                        NameField("", "crear") { name -> addToMine(MyPlaylists.create(name)) }
                    } else {
                        SheetLine("+ nueva playlist", Ctos.Cyan) { creating = true }
                    }
                }
                items(mine, key = { it.id }) { playlist ->
                    SheetLine("≡ ${playlist.name}", Ctos.Text, detail = "${playlist.songs.size}") { addToMine(playlist.id) }
                }
                if (onlyYouTube && account != null) {
                    item {
                        Text("TU CUENTA DE RED · solo canciones de RED", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    }
                    when (val list = accountPlaylists) {
                        null -> item { Spinner("cargando tus playlists…") }
                        else ->
                            items(list, key = { "yt-${it.id}" }) { playlist ->
                                SheetLine("≡ ${playlist.title}", Ctos.Blue) {
                                    actions.addToAccountPlaylist(playlist, request.songs.map { it.id })
                                    PlaylistPicker.close()
                                }
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetLine(
    label: String,
    color: Color,
    detail: String = "",
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = color, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
        Text(detail, color = Ctos.TextDim, fontSize = 12.sp)
    }
}

/** Lista de Mis playlists (cajón ≡). */
@Composable
fun MyPlaylistsPage(
    player: PlayerConnection,
    actions: Actions,
    menu: MenuHost,
) {
    val mine by MyPlaylists.all.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(-1) }
    Column(Modifier.fillMaxSize()) {
        Hint("Se guardan en el teléfono y pueden mezclar canciones de RED y del teléfono.")
        if (creating) {
            NameField("", "crear") { name ->
                creating = false
                actions.openPage(Page.MyPlaylist(MyPlaylists.create(name)))
            }
        } else {
            CtosButton("+ nueva playlist", color = Ctos.Cyan, onClick = { creating = true })
        }
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(mine, key = { _, p -> p.id }) { index, playlist ->
                val local = playlist.songs.count { it.isLocal() }
                ItemRow(
                    icon = "≡",
                    iconColor = Ctos.Cyan,
                    title = playlist.name,
                    subtitle = mixLabel(playlist.songs.size, local),
                    detail = "${playlist.songs.size}",
                    selected = index == selected,
                    onClick = { actions.openPage(Page.MyPlaylist(playlist.id)) },
                    onDoubleClick = { player.play(playlist.songs.map { it.toMediaItem() }, title = playlist.name) },
                    onLongClick = {
                        selected = index
                        menu.show(
                            playlist.name,
                            mixLabel(playlist.songs.size, local),
                            MenuAction("▶ reproducir") { player.play(playlist.songs.map { it.toMediaItem() }, title = playlist.name) },
                            MenuAction("⤮ aleatorio") { player.play(playlist.songs.shuffled().map { it.toMediaItem() }, title = playlist.name) },
                            MenuAction("✕ borrar playlist") { MyPlaylists.delete(playlist.id) },
                        )
                    },
                )
            }
        }
        if (mine.isNotEmpty()) GestureHint("toque: abrir · doble toque ▶ · mantener ⋯")
    }
}

private fun mixLabel(
    total: Int,
    local: Int,
) = when {
    total == 0 -> "vacía"
    local == 0 -> "RED"
    local == total -> "teléfono"
    else -> "${total - local} de RED · $local del teléfono"
}

/** Una playlist propia: ▶ todo, ⤮, renombrar; cada canción se sube, se baja o se quita. */
@Composable
fun MyPlaylistPage(
    page: Page.MyPlaylist,
    player: PlayerConnection,
    menu: MenuHost,
) {
    val all by MyPlaylists.all.collectAsState()
    val playlist: MyPlaylist = all.firstOrNull { it.id == page.id } ?: return Message("Esta playlist ya no existe.")
    var renaming by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(-1) }
    val songs = playlist.songs
    fun play(
        from: List<RecentSong>,
        start: Int = 0,
    ) = player.play(from.map { it.toMediaItem() }, startIndex = start, title = playlist.name)
    Column(Modifier.fillMaxSize()) {
        if (renaming) {
            NameField(playlist.name, "listo") { name ->
                MyPlaylists.rename(playlist.id, name)
                renaming = false
            }
        } else {
            SectionTitle(playlist.name, Modifier.padding(4.dp))
        }
        Text(mixLabel(songs.size, songs.count { it.isLocal() }), color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp))
        Row(Modifier.padding(vertical = 4.dp)) {
            CtosButton("▶ todo", onClick = { play(songs) })
            CtosButton("⤮ aleatorio", onClick = { play(songs.shuffled()) })
            CtosButton("✎ renombrar", color = Ctos.TextDim, onClick = { renaming = !renaming })
        }
        if (songs.isEmpty()) Message("Vacía. Agrega canciones con ⋮ › playlist en Sonando, o manteniendo presionada una canción.")
        val cols = listColumns()
        LazyColumn(Modifier.weight(1f)) {
            adaptiveItemsIndexed(songs, cols, key = { i, s -> "$i-${s.id}" }) { index, song ->
                val local = song.isLocal()
                ItemRow(
                    icon = if (local) "♫" else "♪",
                    iconColor = if (local) Ctos.Phone else Ctos.Blue,
                    title = song.title,
                    subtitle = song.artist + if (local) "  · teléfono" else "",
                    detail = formatSeconds(song.durationSeconds),
                    selected = index == selected,
                    nowPlaying = song.id == player.currentId,
                    isPlaying = player.isPlaying,
                    song = true,
                    onClick = { selected = index },
                    onDoubleClick = { play(songs, index) },
                    onLongClick = {
                        selected = index
                        menu.show(
                            song.title,
                            song.artist,
                            MenuAction("▶ reproducir desde aquí") { play(songs, index) },
                            MenuAction("⇥ reproducir a continuación") { player.playNext(listOf(song.toMediaItem())) },
                            MenuAction("↑ subir") { MyPlaylists.move(playlist.id, index, index - 1) },
                            MenuAction("↓ bajar") { MyPlaylists.move(playlist.id, index, index + 1) },
                            MenuAction("✕ quitar de la playlist") { MyPlaylists.remove(playlist.id, index) },
                        )
                    },
                )
            }
        }
        if (songs.isNotEmpty()) GestureHint("♪ YouTube · ♫ teléfono · doble toque ▶ · mantener ⋯", songs = true)
    }
}
