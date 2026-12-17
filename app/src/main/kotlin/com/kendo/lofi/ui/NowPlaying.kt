package com.kendo.lofi.ui

import android.content.Context
import android.media.AudioManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.kendo.lofi.data.SleepTimer
import com.kendo.lofi.local.isOnSdCard
import com.kendo.lofi.download.Downloads
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.combinedClickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.BoxScope
import com.kendo.lofi.ui.theme.Effect
import com.kendo.lofi.ui.theme.NowLayout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import com.kendo.lofi.data.Genres
import com.kendo.lofi.data.Likes
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.data.NowPlayingInfo
import com.kendo.lofi.lastfm.LastFm
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.TrackMood
import com.kendo.lofi.playback.EXTRA_DURATION
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Género y mood de lo que suena (o null mientras Last.fm responde). */
@Composable
private fun currentMood(player: PlayerConnection): TrackMood? {
    val info by NowPlayingInfo.mood.collectAsState()
    return info?.takeIf { it.first == player.currentId }?.second
}

/** 「 SD 」 o 「 TELÉFONO 」 si lo que suena es del teléfono (en ámbar, como la pantalla TELÉFONO). */
/** ¿Se está ahorrando datos ahora? (para la etiqueta 「 AHORRO 」 del mini reproductor) */
@Composable
private fun savingData(): Boolean {
    val level by Settings.dataSaver.collectAsState()
    val metered by DataSaver.metered.collectAsState()
    return level == DataSaver.Level.ALWAYS || (level == DataSaver.Level.MOBILE && metered)
}

private fun sourceBadge(player: PlayerConnection): String? {
    val id = player.currentId ?: return null
    if (!id.startsWith("content://")) return null
    return if (isOnSdCard(id)) Ctos.label("SD") else Ctos.label("TELÉFONO")
}

/** ♡ / ♥ de la canción que suena (solo canciones de YouTube con sesión). */
@Composable
private fun LikeToggle(
    player: PlayerConnection,
    loggedIn: Boolean,
    big: Boolean,
) {
    val id = player.currentId ?: return
    if (!loggedIn || id.startsWith("content://")) return
    val likes by Likes.ids.collectAsState()
    val scope = rememberCoroutineScope()
    val liked = id in likes
    val toggle: () -> Unit = { scope.launch { Likes.toggle(id, player.current?.title?.toString(), player.current?.artist?.toString()) } }
    if (big) {
        KeyButton(if (liked) "♥\uFE0E te gusta" else "♡ me gusta", onClick = toggle, color = if (liked) Ctos.Cyan else Ctos.Blue)
    } else {
        Text(
            if (liked) "♥\uFE0E" else "♡",
            color = if (liked) Ctos.Cyan else Ctos.TextDim,
            fontSize = 18.sp,
            modifier = Modifier.clickable(onClick = toggle).padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}

/** Carátula con ♪ de fondo (se ve si la canción no tiene). */
@Composable
internal fun Artwork(
    url: String?,
    modifier: Modifier,
    glyphSize: Int = 14,
    corners: Boolean = false,
    onError: (() -> Unit)? = null,
) {
    val shape = if (glyphSize >= 30) Ctos.shape else Ctos.smallShape
    Box(modifier.clip(shape).border(1.dp, Ctos.Border, shape).background(Ctos.Surface, shape), contentAlignment = Alignment.Center) {
        Text("♪", color = Ctos.TextDim, fontSize = glyphSize.sp)
        url?.let {
            AsyncImage(
                model = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = onError?.let { retry -> { _ -> retry() } },
            )
        }
        // Toque ctOS: esquinas 「 」 sobre las carátulas grandes
        if (corners && Ctos.brackets) {
            Text("「", color = Ctos.Blue, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopStart).padding(start = 3.dp, top = 1.dp))
            Text("」", color = Ctos.Blue, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(end = 3.dp, bottom = 1.dp))
        }
    }
}

/**
 * Mini reproductor de una línea encima de las pestañas: carátula, título, artista, ❚❚ y progreso.
 * Tocarlo o deslizarlo hacia arriba abre la pantalla Sonando.
 */
@Composable
fun MiniPlayer(
    player: PlayerConnection,
    loggedIn: Boolean,
    onOpen: () -> Unit,
    onLogin: () -> Unit,
) {
    val meta = player.current ?: return
    val saving = savingData()
    Column(
        Modifier
            .fillMaxWidth()
            .background(Ctos.Panel, Ctos.shape)
            .border(1.dp, Ctos.Border, Ctos.shape)
            .clickable(onClick = onOpen)
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount -> if (dragAmount < -12) onOpen() }
            }.padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Artwork(meta.artworkUri?.toString(), Modifier.size(40.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    meta.title?.toString().orEmpty(),
                    color = Ctos.Text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val mood = currentMood(player)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = Ctos.Cyan)) { append(meta.artist?.toString().orEmpty()) }
                        sourceBadge(player)?.let { withStyle(SpanStyle(color = Ctos.Phone)) { append("  $it") } }
                        if (saving && player.currentId?.startsWith("content://") == false) withStyle(SpanStyle(color = Ctos.Warning)) { append("  " + Ctos.label("AHORRO")) }
                        mood?.takeIf { it.genre != Genres.UNKNOWN }?.let {
                            withStyle(SpanStyle(color = Ctos.TextDim)) { append("  " + Ctos.label(it.genre)) }
                        }
                    },
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LikeToggle(player, loggedIn, big = false)
            Text(
                playPauseGlyph(player),
                color = Ctos.Blue,
                fontSize = 18.sp,
                modifier = Modifier.clickable { player.togglePlay() }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            Text(
                "▶▶",
                color = Ctos.Blue,
                fontSize = 14.sp,
                modifier = Modifier.clickable { player.next() }.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        if (player.isLoading) {
            LoadingIndicator(player, Modifier.padding(top = 2.dp))
        } else {
            ProgressDraw(fraction(player), fontSize = 7, modifier = Modifier.fillMaxWidth())
        }
        PlayerError(player, loggedIn, onLogin)
    }
}

/**
 * Pantalla Sonando: carátula grande (deslizar a los lados cambia de canción, o la letra en su lugar),
 * título con ♥, barra de rayitas, controles y abajo letra · cola · radio. Lo demás va en ⋮.
 * Deslizar hacia abajo la cierra.
 */
@Composable
fun FullPlayer(
    player: PlayerConnection,
    actions: Actions,
    loggedIn: Boolean,
    onClose: () -> Unit,
    onLogin: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    var showSheet by remember { mutableStateOf(false) }
    BackHandler(onBack = { if (showSheet) showSheet = false else onClose() })
    val meta = player.current
    val showLyrics by Settings.showLyrics.collectAsState()
    val scope = rememberCoroutineScope()
    val dragY = remember { Animatable(0f) }
    val closeAt = with(LocalDensity.current) { 140.dp.toPx() }
    // 16 dp de margen, o más si las esquinas redondeadas de la pantalla se meten más
    val corners = rememberCornerInsets()
    val side = maxOf(16.dp, corners.top, corners.bottom)
    val look = Ctos.look
    val artwork = hiResArtwork(meta?.artworkUri?.toString(), px = 1080)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = dragY.value }
                .background(Ctos.Background)
                .clipToBounds()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (dragY.value > closeAt) onClose() else scope.launch { dragY.animateTo(0f) }
                        },
                        onDragCancel = { scope.launch { dragY.animateTo(0f) } },
                    ) { change, amount ->
                        change.consume()
                        scope.launch { dragY.snapTo((dragY.value + amount).coerceAtLeast(0f)) }
                    }
                },
        ) {
            NowBackdrop(artwork)
            val glitch = Modifier.glitchOn(player.currentId)
            val header: @Composable () -> Unit = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.semantics { contentDescription = "cerrar" }.pressable(onClick = onClose).padding(10.dp)) {
                        LineIcon(LineIcons.CLOSE_DOWN, tint = Ctos.Text, size = 26.dp, strokeWidth = 2.2f)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { SectionTitle("sonando") }
                    Box(Modifier.clickable { showSheet = true }.padding(10.dp)) {
                        LineIcon(LineIcons.MORE, tint = Ctos.Text, size = 24.dp, strokeWidth = 3f)
                    }
                }
            }
            val art: @Composable () -> Unit = {
                when {
                    showLyrics -> Box(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) { LyricsPanel(player) }
                    // La carátula ya está de fondo: aquí solo queda el gesto para cambiar de canción
                    look.layout == NowLayout.FULL -> SwipeToSkip(player) {}
                    look.layout == NowLayout.DISC ->
                        Box(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) {
                            SwipeToSkip(player) { Disc(artwork, player.isPlaying, Modifier.fillMaxSize(0.94f).align(Alignment.Center)) }
                        }
                    else -> Box(Modifier.aspectRatio(1f, matchHeightConstraintsFirst = true)) { SwipeArtwork(player, artwork) }
                }
            }
            val controls: @Composable () -> Unit = {
                Box(glitch) { TitleRow(player, loggedIn, meta) }
                // En horizontal la altura no alcanza: el visualizador se hace bajito para que quepan los botones
                if (look.has(Effect.VISUALIZER)) {
                    val wide = isLandscape()
                    SpectrumVisualizer(player.isPlaying, Modifier.padding(top = if (wide) 4.dp else 10.dp), height = if (wide) 24.dp else 34.dp)
                }
                SeekBar(player, Modifier.padding(top = 8.dp))
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.clickable { player.toggleShuffle() }.padding(10.dp)) {
                        LineIcon(LineIcons.SHUFFLE, tint = if (player.shuffle) Ctos.Blue else Ctos.TextDim, size = 30.dp)
                    }
                    Text("◀◀", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.clickable { player.previous() }.padding(10.dp))
                    PlayButton(playPauseGlyph(player), onClick = { player.togglePlay() })
                    Text("▶▶", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.clickable { player.next() }.padding(10.dp))
                    Box(Modifier.clickable { player.cycleRepeat() }.padding(10.dp)) {
                        LineIcon(
                            if (player.repeatMode == Player.REPEAT_MODE_ONE) LineIcons.REPEAT_ONE else LineIcons.REPEAT,
                            tint = if (player.repeatMode != Player.REPEAT_MODE_OFF) Ctos.Blue else Ctos.TextDim,
                            size = 30.dp,
                        )
                    }
                }
                PlayerError(player, loggedIn, onLogin)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BottomKey("≣ letra", active = showLyrics, onClick = Settings::toggleLyrics)
                    BottomKey("≡ cola", onClick = onOpenQueue)
                    // En radio: el botón en blanco, como en lofi de terminal; mantener = ver la cola de la radio
                    BottomKey(
                        if (player.inRadio) "◎ en radio" else "◎ radio",
                        onClick = actions::radioFromCurrent,
                        onLongClick = onOpenQueue,
                        highlight = player.inRadio,
                    )
                }
            }
            Box(Modifier.fillMaxSize().padding(horizontal = side, vertical = 4.dp)) {
                if (isLandscape()) {
                    // Horizontal: carátula (o letra) a la izquierda y todo lo demás a la derecha
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Box(
                            Modifier.weight(0.42f).fillMaxHeight().padding(vertical = 8.dp).then(glitch),
                            contentAlignment = Alignment.Center,
                        ) { art() }
                        Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
                            header()
                            Spacer(Modifier.weight(1f))
                            controls()
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        header()
                        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp).then(glitch), contentAlignment = Alignment.Center) { art() }
                        controls()
                    }
                }
            }
            OverlayEffects()
        }
        if (showSheet) SongSheet(player, actions, onDismiss = { showSheet = false }, onClosePlayer = onClose, onOpenQueue = onOpenQueue)
    }
}

/** Título, artista, género/moods y ♥ (debajo de la carátula). */
@Composable
private fun TitleRow(
    player: PlayerConnection,
    loggedIn: Boolean,
    meta: androidx.media3.common.MediaMetadata?,
) {
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    meta?.title?.toString() ?: "Nada sonando",
                    color = Ctos.Text,
                    fontSize = if (Ctos.brackets) 19.sp else 23.sp,
                    fontWeight = if (Ctos.brackets) FontWeight.Medium else FontWeight.SemiBold,
                    style = Ctos.titleStyle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (Ctos.look.has(Effect.CURSOR)) BlinkCursor(19)
            }
            Text(
                meta?.artist?.toString() ?: "—",
                color = Ctos.Cyan,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            MoodRow(player)
        }
        LikeToggle(player, loggedIn, big = false)
    }
}

/** Género (en su etiqueta), moods y si es del teléfono. */
@Composable
private fun MoodRow(player: PlayerConnection) {
    val mood = currentMood(player)
    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sourceBadge(player)?.let { Text(it, color = Ctos.Phone, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        when {
            mood == null -> Text(Ctos.label("…"), color = Ctos.TextDim, fontSize = 12.sp)
            else -> {
                Text(Ctos.label(mood.genre), color = Ctos.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                mood.moods.forEach { Text(it.lowercase(), color = Ctos.Warning, fontSize = 12.sp) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RowScope.BottomKey(
    label: String,
    active: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    highlight: Boolean = false,
) {
    val color = if (highlight) Ctos.Text else if (active) Ctos.Blue else Ctos.TextDim
    Box(
        Modifier
            .weight(1f)
            .height(44.dp)
            .background(if (highlight) Ctos.Text.copy(alpha = 0.12f) else Color.Transparent, Ctos.shape)
            .border(1.dp, if (highlight) Ctos.Text else if (active) Ctos.Blue.copy(alpha = 0.6f) else Ctos.Border, Ctos.shape)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = color, fontSize = 13.sp, fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal) }
}

/** Lo que se desliza para cambiar de canción: ← siguiente, → anterior. */
@Composable
private fun SwipeToSkip(
    player: PlayerConnection,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val dragX = remember { Animatable(0f) }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { translationX = dragX.value }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val limit = size.width * 0.25f
                        when {
                            dragX.value < -limit -> player.next()
                            dragX.value > limit -> player.previous()
                        }
                        scope.launch { dragX.animateTo(0f) }
                    },
                    onDragCancel = { scope.launch { dragX.animateTo(0f) } },
                ) { change, amount ->
                    change.consume()
                    scope.launch { dragX.snapTo(dragX.value + amount) }
                }
            },
    ) { content() }
}

/** Carátula con 「 」 que se desliza: ← siguiente, → anterior. */
@Composable
private fun SwipeArtwork(
    player: PlayerConnection,
    url: String?,
) {
    SwipeToSkip(player) {
        Artwork(url, Modifier.fillMaxSize(), glyphSize = 48)
        if (Ctos.brackets) {
            Text("「", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
            Text("」", color = Ctos.Blue, fontSize = 22.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
        }
    }
}

/** Menú ⋮ de Sonando: rejilla de 4 con lo que se usa a ratos, y abajo ir al artista/álbum o bloquearlo. */
@Composable
private fun SongSheet(
    player: PlayerConnection,
    actions: Actions,
    onDismiss: () -> Unit,
    onClosePlayer: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val meta = player.current
    val youtube = player.currentId?.startsWith("content://") == false
    val showLyrics by Settings.showLyrics.collectAsState()
    val sleep by SleepTimer.mode.collectAsState()
    val downloads by Downloads.items.collectAsState()
    val queued by Downloads.queued.collectAsState()
    val downloadLabel =
        when (player.currentId) {
            in downloads.map { it.id } -> "✓ guardada"
            in queued -> "↓ en cola"
            else -> "descargar"
        }
    val sleepLabel =
        when (val m = sleep) {
            SleepTimer.Mode.Off -> "dormir"
            SleepTimer.Mode.EndOfSong -> "al terminar"
            is SleepTimer.Mode.Minutes -> "${(m.deadlineMs - System.currentTimeMillis()).coerceAtLeast(0) / 60_000 + 1} min"
        }
    fun then(run: () -> Unit): () -> Unit = {
        onDismiss()
        run()
    }
    val tiles =
        listOf(
            SheetTile("≣", "letra", showLyrics, then(Settings::toggleLyrics)),
            SheetTile("◎", "radio", false, then(actions::radioFromCurrent)),
            SheetTile("+", "playlist", false, then(actions::addCurrentToPlaylist)),
            SheetTile("↓", downloadLabel, false, then(actions::downloadCurrent)),
            SheetTile("☾", sleepLabel, sleep != SleepTimer.Mode.Off) { SleepTimer.cycle() },
            SheetTile("⇪", "compartir", false, then(actions::shareCurrent)),
            SheetTile("≡", "cola", false, then(onOpenQueue)),
            SheetTile("»", if (player.speed == 1f) "velocidad" else "${String.format(java.util.Locale.ROOT, "%.2f", player.speed).trimEnd('0').trimEnd('.')}×", player.speed != 1f) { player.cycleSpeed() },
        )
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
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 3.dp).background(Ctos.Border))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Artwork(meta?.artworkUri?.toString(), Modifier.size(48.dp))
                Column {
                    Text(meta?.title?.toString().orEmpty(), color = Ctos.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(meta?.artist?.toString().orEmpty(), color = Ctos.Cyan, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            tiles.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (icon, label, active, onClick) ->
                        Column(
                            Modifier
                                .weight(1f)
                                .height(76.dp)
                                .background(Ctos.Panel, Ctos.shape)
                                .border(1.dp, if (active) Ctos.Blue.copy(alpha = 0.6f) else Ctos.Border, Ctos.shape)
                                .clickable(onClick = onClick),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(icon, color = Ctos.Blue, fontSize = 20.sp)
                            Text(label, color = if (active) Ctos.Blue else Ctos.Text, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    repeat(4 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
            if (youtube) {
                Column {
                    SheetRow("◉  ir al artista", Ctos.Text, then { actions.openCurrentArtist(onClosePlayer) })
                    SheetRow("◍  ir al álbum", Ctos.Text, then { actions.openCurrentAlbum(onClosePlayer) })
                    SheetRow("⊘  no recomendar este artista", Ctos.Error, then(actions::blockCurrentArtist))
                }
            }
        }
    }
}

private data class SheetTile(
    val icon: String,
    val label: String,
    val active: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun SheetRow(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
        Text(label, color = color, fontSize = 13.sp, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 14.dp))
    }
}

private fun playPauseGlyph(player: PlayerConnection) =
    when {
        player.isLoading -> "…"
        player.isPlaying -> "❚❚"
        else -> "▶"
    }

private fun fraction(player: PlayerConnection) = if (player.durationMs > 0) player.positionMs.toFloat() / player.durationMs else 0f

/**
 * Barra de progreso (en el estilo elegido) con ◆ para adelantar. La zona de toque es más alta que la barra; el arrastre
 * solo empieza si el dedo se mueve de lado (si va hacia arriba o abajo es scroll y no adelanta),
 * y mientras se arrastra se ve el tiempo al que va a saltar. Soltar fuera de la barra lo cancela.
 */
@Composable
private fun SeekBar(
    player: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragFraction else fraction(player)
    val canSeek = player.durationMs > 0
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(canSeek) {
                    if (!canSeek) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val slop = viewConfiguration.touchSlop
                        var moved = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (!change.pressed) {
                                val inside = change.position.y in -size.height.toFloat()..size.height * 2f
                                when {
                                    dragging && inside -> player.seekToFraction(dragFraction)
                                    // Toque limpio (sin moverse): salta ahí
                                    !dragging && !moved -> player.seekToFraction((change.position.x / size.width).coerceIn(0f, 1f))
                                }
                                break
                            }
                            if (!dragging) {
                                // Otro (el scroll) ya tomó el gesto, o el dedo va en vertical: no es para la barra
                                if (change.isConsumed || abs(dy) > slop) break
                                // Solo de lado y claramente más horizontal que vertical
                                if (abs(dx) > slop && abs(dx) > abs(dy) * 2) dragging = true else continue
                            }
                            moved = true
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                            change.consume()
                        }
                        dragging = false
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            ProgressDraw(shown, fontSize = 12, thumb = true, modifier = Modifier.fillMaxWidth(), fadeFrom = fadeStart(player))
        }
        val fadingFrom by NowPlayingInfo.fadingFrom.collectAsState()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatTime(player.positionMs), color = Ctos.TextDim, fontSize = 12.sp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                if (!dragging) LoadingIndicator(player)
                // Last.fm: ya quedó anotada
                val scrobbled by LastFm.scrobbled.collectAsState()
                if (!dragging && !player.isLoading && scrobbled != null && scrobbled == player.currentId) {
                    Text("✓ last.fm", color = Ctos.Cyan, fontSize = 12.sp)
                }
                if (dragging) {
                    Text(
                        "→ ${formatTime((player.durationMs * dragFraction).toLong())}",
                        color = Ctos.Cyan,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Text(formatTime(player.durationMs), color = Ctos.TextDim, fontSize = 12.sp)
        }
        fadingFrom?.let { Text("≈ fundiendo desde $it", color = Ctos.Warning, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Dónde empieza el fundido con la siguiente (fracción de la barra), o null si no habrá. */
@Composable
private fun fadeStart(player: PlayerConnection): Float? {
    val on by Settings.crossfade.collectAsState()
    val seconds by Settings.crossfadeSeconds.collectAsState()
    if (!on || player.durationMs <= 0 || player.currentIndex >= player.queue.size - 1) return null
    if (player.durationMs < seconds * 3000L) return null
    return 1f - seconds * 1000f / player.durationMs
}

/**
 * Como en lofi de terminal: `OBTENIENDO AUDIO ▱▰▰▰▱▱` (un bloque que recorre la barra) mientras se
 * pide la URL, y `CARGANDO ▰▰▰▱▱▱ 45%` mientras baja lo que hace falta para empezar a sonar.
 */
@Composable
private fun LoadingIndicator(
    player: PlayerConnection,
    modifier: Modifier = Modifier,
) {
    if (!player.isLoading) return
    val ahead = player.bufferedMs - player.positionMs
    val percent = if (ahead > 0) (ahead * 100 / START_BUFFER_MS).toInt().coerceIn(0, 99) else null
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(250)
            tick++
        }
    }
    val cells = 12
    val filled = (0 until cells).map { i -> if (percent == null) abs(i - tick % cells) <= 1 else i < cells * percent / 100 }
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Ctos.TextDim)) { append(if (percent == null) "OBTENIENDO AUDIO  " else "CARGANDO  ") }
            filled.forEach { on -> withStyle(SpanStyle(color = if (on) Ctos.Blue else Ctos.Border)) { append(if (on) "▰" else "▱") } }
            if (percent != null) withStyle(SpanStyle(color = Ctos.TextDim)) { append(" %3d%%".format(percent)) }
        },
        fontSize = 11.sp,
        maxLines = 1,
        modifier = modifier,
    )
}

/** Lo que ExoPlayer junta antes de empezar a sonar (bufferForPlaybackMs por defecto). */
private const val START_BUFFER_MS = 2_500L

@Composable
private fun PlayerError(
    player: PlayerConnection,
    loggedIn: Boolean,
    onLogin: () -> Unit,
) {
    val error = player.error ?: return
    val forbidden = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
    // El código real (antes siempre decía 403 aunque fuera 407)
    val code = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 403
    val needsLogin = forbidden || error.errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION
    // Sin red la causa viene en inglés («Unable to resolve host…»): se dice claro y que sigue sola
    val offline =
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            generateSequence(error as Throwable) { it.cause }.any {
                it is java.net.UnknownHostException || it is java.net.ConnectException || it is java.net.SocketTimeoutException
            }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(
            when {
                offline -> "Sin internet · sigue sola cuando vuelva la red"
                forbidden && !loggedIn -> "YouTube rechazó el audio ($code). Inicia sesión."
                forbidden -> "YouTube rechazó el audio ($code). Prueba otra vez."
                else -> error.cause?.message ?: error.message ?: "Error al reproducir"
            },
            color = Ctos.Error,
            fontSize = 12.sp,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
        if (needsLogin && !loggedIn) KeyButton("iniciar sesión", onClick = onLogin)
    }
}

/** VOL ▰▰▰▱▱: volumen de música del teléfono; tocar un bloque lo fija. */
@Composable
private fun VolumeBar() {
    val audio = LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    var level by remember { mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    LaunchedEffect(Unit) {
        while (true) {
            level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            delay(1_000)
        }
    }
    val blocks = 10
    val filled = if (max > 0) (level * blocks + max / 2) / max else 0
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("VOL ", color = Ctos.TextDim, fontSize = 12.sp)
        (1..blocks).forEach { i ->
            Text(
                if (i <= filled) "▰" else "▱",
                color = if (i <= filled) Ctos.Blue else Ctos.Border,
                fontSize = 16.sp,
                modifier =
                    Modifier.pointerInput(max) {
                        detectTapGestures {
                            val newLevel = if (i == 1 && filled == 1) 0 else (i * max + blocks / 2) / blocks
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, newLevel, 0)
                            level = newLevel
                        }
                    },
            )
        }
    }
}

/** Pestaña Sonando: la cola o el historial de colas. */
@Composable
fun QueueScreen(
    player: PlayerConnection,
    menu: MenuHost,
) {
    var showHistory by remember { mutableStateOf(false) }
    // Acostado no hay alto de sobra: «historial» va junto a guardar · ⤮ · vaciar
    val compact = isLandscape()
    Column(Modifier.fillMaxSize()) {
        if (!compact || showHistory) {
            Row(Modifier.padding(bottom = 4.dp)) {
                CtosButton("cola", active = !showHistory, onClick = { showHistory = false })
                CtosButton("historial", active = showHistory, onClick = { showHistory = true })
            }
        }
        if (showHistory) {
            Frame("historial de sonando", Modifier.weight(1f)) {
                QueueHistoryList(player, menu, Modifier.weight(1f))
                GestureHint("toque: volver a poner · mantener ⋯")
            }
        } else {
            CurrentQueue(player, menu, Modifier.weight(1f), onHistory = if (compact) ({ showHistory = true }) else null)
        }
    }
}

/**
 * La cola actual: ⠿ se arrastra para mover, deslizar ← quita y → la pone a continuación,
 * doble toque salta a esa canción y mantener abre el menú. Arriba: guardar como playlist, ⤮ y vaciar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrentQueue(
    player: PlayerConnection,
    menu: MenuHost,
    modifier: Modifier,
    onHistory: (() -> Unit)? = null,
) {
    var selected by remember { mutableIntStateOf(-1) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val listState = rememberLazyListState()
    LaunchedEffect(player.currentIndex) {
        if (player.currentIndex >= 0) listState.animateScrollToItem((player.currentIndex - 2).coerceAtLeast(0))
    }
    val remaining = player.queue.drop(player.currentIndex.coerceAtLeast(0)).sumOf { it.mediaMetadata.extras?.getInt(EXTRA_DURATION) ?: 0 }
    Frame("cola · ${player.queue.size}", modifier.fillMaxSize()) {
        if (player.queue.isEmpty()) {
            Message("La cola está vacía. Busca algo en Buscar o abre TELÉFONO.")
            return@Frame
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CtosButton("≡ guardar", onClick = { PlaylistPicker.open(player.queue.map { it.toRecentSong() }, "la cola") })
            ToolButton("aleatorio", active = player.shuffle, accent = Ctos.Blue, icon = LineIcons.SHUFFLE, onClick = { player.toggleShuffle() })
            CtosButton("✕ vaciar", color = Ctos.Error, onClick = {
                menu.show("vaciar la cola", "se detiene la música", MenuAction("✕ sí, vaciar") { player.clearQueue() })
            })
            onHistory?.let { CtosButton("historial", onClick = it) }
            Box(Modifier.weight(1f))
            if (remaining > 0) Text("queda ${formatLong(remaining)}", color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 4.dp))
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            itemsIndexed(player.queue, key = { index, item -> "$index-${item.mediaId}" }) { index, item ->
                val meta = item.mediaMetadata
                val swipe =
                    rememberSwipeToDismissBoxState(
                        confirmValueChange = { value ->
                            when (value) {
                                SwipeToDismissBoxValue.EndToStart -> player.removeAt(index)
                                SwipeToDismissBoxValue.StartToEnd -> if (index > player.currentIndex) player.move(index, player.currentIndex + 1)
                                SwipeToDismissBoxValue.Settled -> Unit
                            }
                            false
                        },
                        positionalThreshold = { it * 0.35f },
                    )
                val dragging = dragFrom == index
                SwipeToDismissBox(
                    state = swipe,
                    enableDismissFromStartToEnd = index > player.currentIndex,
                    modifier =
                        Modifier
                            .onSizeChanged { rowHeight = it.height.coerceAtLeast(1) }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer { translationY = if (dragging) dragOffset else 0f },
                    backgroundContent = {
                        if (swipe.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
                        val toNext = swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                        Row(
                            Modifier.fillMaxSize().background(if (toNext) Ctos.Selection else Ctos.Error.copy(alpha = 0.2f)).padding(horizontal = 16.dp),
                            horizontalArrangement = if (toNext) Arrangement.Start else Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Text(if (toNext) "⇥ a continuación" else "✕ quitar", color = if (toNext) Ctos.Cyan else Ctos.Error, fontSize = 13.sp) }
                    },
                ) {
                    Row(
                        // Transparente como en las playlists (se ven las olas del XMB); el fondo de deslizar solo sale al deslizar
                        Modifier.fillMaxWidth().background(if (dragging) Ctos.Panel else Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            ItemRow(
                                icon = "%2d".format(index + 1),
                                title = meta.title?.toString().orEmpty(),
                                subtitle = meta.artist?.toString(),
                                detail = formatSeconds(meta.extras?.getInt(EXTRA_DURATION)?.takeIf { it > 0 }),
                                selected = index == selected,
                                nowPlaying = index == player.currentIndex,
                                isPlaying = player.isPlaying,
                                iconColor = if (item.mediaId.startsWith("content://")) Ctos.Phone else Ctos.Blue,
                                song = true,
                                onClick = { selected = index },
                                onDoubleClick = { player.playAt(index) },
                                onLongClick = {
                                    selected = index
                                    menu.show(
                                        meta.title?.toString().orEmpty(),
                                        meta.artist?.toString(),
                                        MenuAction("▶ reproducir") { player.playAt(index) },
                                        MenuAction("⇥ reproducir a continuación") { player.move(index, player.currentIndex + if (index > player.currentIndex) 1 else 0) },
                                        MenuAction("≡ agregar a playlist") { PlaylistPicker.open(listOf(item.toRecentSong()), meta.title?.toString().orEmpty()) },
                                        MenuAction("✕ quitar de la cola") {
                                            player.removeAt(index)
                                            selected = -1
                                        },
                                    )
                                },
                            )
                        }
                        // ⠿ agarradera: arrastrar sube o baja la canción
                        Text(
                            "⠿",
                            color = if (dragging) Ctos.Cyan else Ctos.TextDim,
                            fontSize = 20.sp,
                            modifier =
                                Modifier
                                    .pointerInput(index) {
                                        detectDragGestures(
                                            onDragStart = {
                                                dragFrom = index
                                                dragOffset = 0f
                                            },
                                            onDragEnd = {
                                                val to = (dragFrom + (dragOffset / rowHeight).roundToInt()).coerceIn(0, player.queue.lastIndex)
                                                player.move(dragFrom, to)
                                                dragFrom = -1
                                                dragOffset = 0f
                                            },
                                            onDragCancel = {
                                                dragFrom = -1
                                                dragOffset = 0f
                                            },
                                        ) { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                        }
                                    }.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
        GestureHint("⠿ arrastrar · ← quitar · → a continuación · doble toque ▶", songs = true)
    }
}

private fun formatLong(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    return if (h > 0) "$h h $m min" else "$m min"
}

/** MINI: la ventana flotante. Solo carátula, título y artista; los botones son los del sistema. */
@Composable
fun MiniWindow(player: PlayerConnection) {
    val meta = player.current
    Box(Modifier.fillMaxSize().background(Ctos.Background)) {
        Artwork(hiResArtwork(meta?.artworkUri?.toString()), Modifier.fillMaxSize(), glyphSize = 32)
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Ctos.Background.copy(alpha = 0.85f))
                .padding(horizontal = 6.dp, vertical = 3.dp),
        ) {
            Text(meta?.title?.toString() ?: "Nada sonando", color = Ctos.Text, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta?.artist?.toString().orEmpty(), color = Ctos.Cyan, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ProgressDraw(fraction(player), fontSize = 5, modifier = Modifier.fillMaxWidth())
        }
    }
}
