package com.kendo.lofi.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import com.kendo.lofi.local.LocalMusic
import com.kendo.lofi.ui.theme.JetBrainsMono
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.withoutBlockedGenres
import com.kendo.lofi.data.Settings
import com.kendo.lofi.data.Backup
import com.kendo.lofi.lastfm.LastFm
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import com.kendo.lofi.ui.theme.Ctos
import moe.rukamori.archivetune.innertube.YouTube

/** Artistas, álbumes o playlists de la cuenta (cajón ≡). */
@Composable
fun LibraryListPage(
    page: Page.Library,
    player: PlayerConnection,
    actions: Actions,
) {
    val context = LocalContext.current
    val account by AuthStore.account.collectAsState()
    var selected by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        if (account == null) {
            Message("Inicia sesión (en Para ti) para ver tu biblioteca.")
            return@Column
        }
        val result = rememberLoad(page.browseId) { YouTube.library(page.browseId).map { it.items.withoutBlockedGenres(context) } }
        when {
            result == null -> Spinner("cargando…")
            result.isFailure -> Message("No se pudo cargar: ${result.exceptionOrNull()?.message}", color = Ctos.Error)
            result.getOrThrow().isEmpty() -> Message("Aún no hay nada aquí.")
            else -> {
                val cols = listColumns()
                LazyColumn(Modifier.weight(1f)) {
                    adaptiveItemsIndexed(result.getOrThrow(), cols, key = { _, it -> it.id }) { _, item ->
                        YTItemRow(item, item.id == selected, player, actions, onSelect = { selected = item.id })
                    }
                }
            }
        }
        GestureHint("toque: abrir · doble toque ▶ · mantener ⋯")
    }
}

/** Secciones de Ajustes (lienzo fila 15, prototipo: rejilla). */
enum class SettingsSection(
    val label: String,
    val icon: String,
) {
    APPEARANCE("apariencia", LineIcons.APPEARANCE),
    PLAYBACK("reproducción", LineIcons.PLAY),
    DOWNLOADS("descargas", LineIcons.DOWNLOADS),
    PHONE("teléfono", LineIcons.PHONE),
    BACKUP("respaldo", LineIcons.BACKUP),
    BLOCKED("bloqueados", LineIcons.BLOCK),
    LASTFM("last.fm", LineIcons.STATS),
    LOG("registro", LineIcons.LOG),
    UPDATES("actualizaciones", LineIcons.UPDATE),
}

/** Ajustes: rejilla de secciones con un resumen de lo elegido; cada una abre su página. */
@Composable
fun SettingsPage(
    section: SettingsSection?,
    actions: Actions,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        when (section) {
            null -> SettingsGrid(onOpen = { actions.openPage(Page.Settings(it)) })
            SettingsSection.APPEARANCE -> {
                val tabs by Settings.showTabs.collectAsState()
                val lyrics by Settings.showLyrics.collectAsState()
                val hints by Settings.showHints.collectAsState()
                val tapToPlay by Settings.tapToPlay.collectAsState()
                val startOnPhone by Settings.startOnPhone.collectAsState()
                AppearanceSettings()
                Group("pantalla")
                Toggle(
                    "inicio en teléfono",
                    if (startOnPhone) "Abre en tu música guardada; atrás regresa a ella" else "Abre en RED (YouTube); atrás regresa a RED",
                    startOnPhone,
                    Settings::toggleStartOnPhone,
                )
                Toggle("un toque reproduce", if (tapToPlay) "Tocar una canción la pone (como Stellio)" else "Toque elige, doble toque reproduce", tapToPlay, Settings::toggleTapToPlay)
                Toggle("pestañas abajo", "red · buscar · cola · stats; en TELÉFONO, las suyas (el cajón ≡ siempre está)", tabs, Settings::toggleTabs)
                Toggle("letra en sonando", "La letra en lugar de la carátula", lyrics, Settings::toggleLyrics)
                Toggle("pistas de ayuda", "«toque ▶ · mantener ⋯» al pie de las listas", hints, Settings::toggleHints)
            }
            SettingsSection.PLAYBACK -> {
                val even by Settings.even.collectAsState()
                val autoMini by Settings.autoMini.collectAsState()
                val context = LocalContext.current
                var noEqualizer by remember { mutableStateOf(false) }
                Toggle("≋ parejo", "Todas las canciones a un volumen parecido", even, Settings::toggleEven)
                Toggle("▭ mini al salir", "Ventana flotante con lo que suena al salir de la app", autoMini, Settings::toggleAutoMini)
                Row(
                    Modifier.fillMaxWidth().clickable { noEqualizer = !com.kendo.lofi.openEqualizer(context) }.padding(horizontal = 8.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("ecualizador", color = Ctos.Text, fontSize = 14.sp)
                        Text(if (noEqualizer) "Este teléfono no tiene ecualizador del sistema" else "El del sistema (SoundAlive en Samsung)", color = if (noEqualizer) Ctos.Warning else Ctos.TextDim, fontSize = 11.sp)
                    }
                    Text("›", color = Ctos.TextDim, fontSize = 16.sp)
                }
                Group("transición")
                CrossfadeSettings()
                Group("ahorro de datos")
                DataSaverSettings()
            }
            SettingsSection.DOWNLOADS -> {
                val wifiOnly by Settings.wifiOnly.collectAsState()
                val highQuality by Settings.highQuality.collectAsState()
                val notice by Settings.downloadNotice.collectAsState()
                DownloadPlace()
                Toggle("solo con wifi", "Con datos móviles las descargas esperan en la cola", wifiOnly, Settings::toggleWifiOnly)
                Toggle("calidad alta", "AAC 256k cuando RED la ofrece (si no, la normal de 128k)", highQuality, Settings::toggleHighQuality)
                Toggle("aviso al descargar", "La barrita de abajo con «cambiar» y «deshacer» (el avance también está en Descargas)", notice, Settings::toggleDownloadNotice)
                BatteryRow()
            }
            SettingsSection.PHONE -> PhoneSettings()
            SettingsSection.BACKUP -> BackupSettings()
            SettingsSection.BLOCKED -> BlockedArtists()
            SettingsSection.LASTFM -> LastFmSettings()
            SettingsSection.LOG -> LogSettings()
            SettingsSection.UPDATES -> UpdateSettings()
        }
    }
}

/**
 * Samsung (y otros) pausan las apps con la pantalla apagada aunque tengan su notificación. «Sin restricciones»
 * en la batería lo evita; aquí se ve si ya está y un toque abre la pantalla de la app para cambiarlo.
 */
@Composable
private fun BatteryRow() {
    val context = LocalContext.current
    val power = remember { context.getSystemService(android.os.PowerManager::class.java) }
    // Se vuelve a leer al regresar de Ajustes del sistema
    var free by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer =
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) free = power.isIgnoringBatteryOptimizations(context.packageName)
            }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                val intent =
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(android.net.Uri.fromParts("package", context.packageName, null))
                runCatching { context.startActivity(intent) }
            }.padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("bajar con la pantalla apagada", color = Ctos.Text, fontSize = 14.sp)
            Text(
                if (free) "Listo: la batería no limita a Lofi" else "Abre Batería › «Sin restricciones» (en Samsung, si no, se pausan)",
                color = if (free) Ctos.TextDim else Ctos.Warning,
                fontSize = 11.sp,
            )
        }
        Text(if (free) "✓" else "›", color = if (free) Ctos.Blue else Ctos.TextDim, fontSize = 16.sp)
    }
}

/** La rejilla de 2 columnas: ícono, nombre y lo elegido ahora. */
@Composable
private fun SettingsGrid(onOpen: (SettingsSection) -> Unit) {
    val look by Settings.look.collectAsState()
    val hints by Settings.showHints.collectAsState()
    val even by Settings.even.collectAsState()
    val fade by Settings.crossfade.collectAsState()
    val fadeSeconds by Settings.crossfadeSeconds.collectAsState()
    val saver by Settings.dataSaver.collectAsState()
    val place by Settings.downloadPlace.collectAsState()
    val wifiOnly by Settings.wifiOnly.collectAsState()
    val folders by Settings.musicFolders.collectAsState()
    val hidden by Settings.hiddenFolders.collectAsState()
    val last by Backup.last.collectAsState()
    val auto by Backup.auto.collectAsState()
    val blocked by Settings.blockedArtists.collectAsState()
    val lastFmUser by LastFm.user.collectAsState()
    val log by com.kendo.lofi.log.EventLog.entries.collectAsState()
    val updatesOn by com.kendo.lofi.update.UpdateChecker.enabled.collectAsState()
    val latestRelease by com.kendo.lofi.update.UpdateChecker.latest.collectAsState()

    fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
    val summaries =
        mapOf(
            SettingsSection.APPEARANCE to "${Settings.activePreset(look)?.name ?: "${Ctos.style.name} · propio"} · pistas ${if (hints) "sí" else "no"}",
            SettingsSection.PLAYBACK to
                listOfNotNull(
                    "parejo".takeIf { even },
                    if (fade) "fundido $fadeSeconds s" else "sin fundido",
                    "ahorro: ${saver.label}",
                ).joinToString(" · "),
            SettingsSection.DOWNLOADS to
                "${if (place.first == "external_primary") "memoria" else "SD"} · Música/${place.second}" + if (wifiOnly) " · solo wifi" else "",
            SettingsSection.PHONE to "${count(folders.size, "carpeta extra", "carpetas extra")} · ${count(hidden.size, "oculta", "ocultas")}",
            SettingsSection.BACKUP to (last?.let { "último: ${it.substringBefore(" · ")}" } ?: "sin respaldos") + if (auto) " · semanal" else "",
            SettingsSection.BLOCKED to if (blocked.isEmpty()) "ningún artista" else count(blocked.size, "artista", "artistas"),
            SettingsSection.LASTFM to (lastFmUser?.let { "conectado como $it" } ?: "sin conectar"),
            SettingsSection.UPDATES to
                when {
                    latestRelease?.isNewer == true -> "nueva: ${latestRelease?.versionName}"
                    updatesOn -> "versión ${com.kendo.lofi.BuildConfig.VERSION_NAME} · revisa cada día"
                    else -> "versión ${com.kendo.lofi.BuildConfig.VERSION_NAME} · apagado"
                },
            SettingsSection.LOG to log.count { it.isProblem }.let { if (it == 0) "sin errores" else count(it, "aviso o error", "avisos y errores") },
        )
    // Last.fm solo aparece si esta versión trae la llave
    val sections = SettingsSection.entries.filter { it != SettingsSection.LASTFM || LastFm.available }
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Ajustes en rejilla: 2 por renglón en vertical, más a lo ancho
        val perRow = adaptiveColumns(2, minCellDp = 260)
        sections.chunked(perRow).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { section ->
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .border(1.dp, Ctos.Border, Ctos.shape)
                            .clickable { onOpen(section) }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LineIcon(section.icon, tint = Ctos.Blue, size = 22.dp)
                        Text(section.label.replaceFirstChar { it.uppercase() }, color = Ctos.Text, fontSize = 14.sp)
                        Text(summaries.getValue(section), color = Ctos.TextDim, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                }
                repeat(perRow - pair.size) { Box(Modifier.weight(1f)) }
            }
        }
        Text("Lofi ${com.kendo.lofi.BuildConfig.VERSION_NAME} · GPL-3.0", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
    }
}

/** Ajustes › teléfono: carpetas extra, audios cortos y carpetas ocultas. */
@Composable
private fun PhoneSettings() {
    val hidden by Settings.hiddenFolders.collectAsState()
    val ignoreShort by Settings.ignoreShort.collectAsState()
    Group("carpetas extra")
    LocalFolders(onChanged = {})
    Hint("Por ejemplo de la tarjeta SD. Elige una carpeta dentro de la SD: Android no deja elegir la raíz.")
    Toggle("ignorar audios cortos", "Menos de 30 s (tonos, notas de voz)", ignoreShort) {
        Settings.toggleIgnoreShort()
        LocalMusic.reapplyFilters()
    }
    Group("carpetas ocultas")
    if (hidden.isEmpty()) Hint("Ninguna. En TELÉFONO: mantener una canción › ⋯ más › ocultar la carpeta.")
    hidden.forEach { folder ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(folder, color = Ctos.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            CtosButton("✕ mostrar", color = Ctos.TextDim, onClick = {
                Settings.unhideFolder(folder)
                LocalMusic.reapplyFilters()
            })
        }
    }
}

/** Ajustes › bloqueados: artistas que no se recomiendan (se agregan desde ⋮ en Sonando). */
@Composable
private fun BlockedArtists() {
    val blocked by Settings.blockedArtists.collectAsState()
    if (blocked.isEmpty()) Hint("Ninguno. En Sonando: ⋮ › no recomendar este artista.")
    blocked.forEach { name ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            CtosButton("✕ quitar", color = Ctos.TextDim, onClick = {
                Settings.unblockArtist(name)
                GenreBlock.removeBlockedArtist(name)
            })
        }
    }
}

/** Dónde se guardan las descargas: se elige con el explorador propio (árbol de Música/ en la memoria o la SD). */
@Composable
private fun DownloadPlace() {
    val place by Settings.downloadPlace.collectAsState()
    val ask by Settings.askForAlbums.collectAsState()
    val base = com.kendo.lofi.download.DownloadTarget(place.first, place.second)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable {
                DownloadUi.pick = FolderPick(base) { Settings.saveDownloadPlace(it.volume, it.path) }
            }.padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("carpeta de descargas", color = Ctos.Text, fontSize = 14.sp)
            Text(base.label, color = if (place.first == "external_primary") Ctos.Cyan else Ctos.Phone, fontSize = 12.sp)
            Text("Canciones sueltas en …/Canciones; un álbum o playlist en una carpeta con su nombre", color = Ctos.TextDim, fontSize = 11.sp)
        }
        Text("cambiar ›", color = Ctos.Blue, fontSize = 12.sp)
    }
    Toggle("preguntar con álbumes", "Al bajar un álbum o playlist entero, elegir antes a dónde va", ask, Settings::toggleAskForAlbums)
}

@Composable
private fun Group(title: String) {
    Text(
        Ctos.label(title),
        color = Ctos.Blue,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** Fila de ajuste: nombre, explicación y [ sí ] / [ no ]. Toda la fila se toca. */
@Composable
private fun Toggle(
    label: String,
    detail: String,
    on: Boolean,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Aire antes del sí/no, para que el texto largo no lo toque
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = Ctos.Text, fontSize = 14.sp)
            Text(detail, color = Ctos.TextDim, fontSize = 11.sp)
        }
        Text(
            if (on) " sí " else " no ",
            color = if (on) Ctos.Blue else Ctos.TextDim,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.border(1.dp, if (on) Ctos.Blue else Ctos.Border, Ctos.shape).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** Ajustes › transición suave (lienzo fila 12, opción A): sí/no, segundos en rayitas con − y +, y las dos opciones. */
@Composable
private fun CrossfadeSettings() {
    val on by Settings.crossfade.collectAsState()
    val seconds by Settings.crossfadeSeconds.collectAsState()
    val skipAlbum by Settings.crossfadeSkipAlbum.collectAsState()
    val onSkip by Settings.crossfadeOnSkip.collectAsState()
    Toggle("transición suave", "La que termina baja mientras la siguiente sube", on, Settings::toggleCrossfade)
    if (!on) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("segundos", color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text("$seconds s", color = Ctos.Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        KeyButton("−", onClick = { Settings.saveCrossfadeSeconds(seconds - 1) }, modifier = Modifier.size(44.dp))
        // 12 rayitas: tocar una elige esos segundos
        Row(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            (1..12).forEach { s ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(24.dp)
                        .clickable { Settings.saveCrossfadeSeconds(s) },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.fillMaxWidth().height(5.dp).background(if (s <= seconds) Ctos.Blue else Ctos.Border)) }
            }
        }
        KeyButton("+", onClick = { Settings.saveCrossfadeSeconds(seconds + 1) }, modifier = Modifier.size(44.dp))
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 64.dp)) {
        Text("1 s", color = Ctos.TextDim, fontSize = 10.sp, modifier = Modifier.weight(1f))
        Text("12 s", color = Ctos.TextDim, fontSize = 10.sp)
    }
    FadeDiagram(seconds)
    Toggle("no en álbumes seguidos", "Si suenan canciones del mismo álbum en orden, pasa sin fundido (los discos que van pegados)", skipAlbum, Settings::toggleCrossfadeSkipAlbum)
    Toggle("fundido corto al saltar", "Con ▶▶ o al elegir otra: 1 s en vez de cortar de golpe", onSkip, Settings::toggleCrossfadeOnSkip)
}

/** Dibujo del fundido: la que termina (azul) baja mientras la siguiente (ámbar) sube. */
@Composable
private fun FadeDiagram(seconds: Int) {
    Column(Modifier.fillMaxWidth().padding(8.dp).border(1.dp, Ctos.Border, Ctos.shape).background(Ctos.Surface, Ctos.shape).padding(10.dp)) {
        val blue = Ctos.Blue
        val amber = Ctos.Warning
        val box = Ctos.Blue.copy(alpha = 0.08f)
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(60.dp)) {
            val w = size.width
            val h = size.height
            val overlap = w * (0.12f + seconds / 12f * 0.3f)
            val start = w * 0.62f - overlap / 2
            val end = start + overlap
            val stroke = 2.dp.toPx()
            drawRect(box, topLeft = androidx.compose.ui.geometry.Offset(start, 0f), size = androidx.compose.ui.geometry.Size(overlap, h))
            drawLine(blue, androidx.compose.ui.geometry.Offset(0f, 6f), androidx.compose.ui.geometry.Offset(start, 6f), stroke)
            drawLine(blue, androidx.compose.ui.geometry.Offset(start, 6f), androidx.compose.ui.geometry.Offset(end, h - 2f), stroke)
            drawLine(amber, androidx.compose.ui.geometry.Offset(start, h - 2f), androidx.compose.ui.geometry.Offset(end, 6f), stroke)
            drawLine(amber, androidx.compose.ui.geometry.Offset(end, 6f), androidx.compose.ui.geometry.Offset(w, 6f), stroke)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text("la que termina ↘", color = Ctos.Blue, fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text("$seconds s juntas", color = Ctos.TextDim, fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text("↗ la siguiente", color = Ctos.Warning, fontSize = 10.sp)
        }
    }
}

/** Ajustes › respaldo (lienzo fila 13, opción A): guardar · restaurar (combinar), automático y qué incluye. */
@Composable
private fun BackupSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by Backup.items.collectAsState()
    val auto by Backup.auto.collectAsState()
    val last by Backup.last.collectAsState()
    var status by remember { mutableStateOf<String?>(null) }
    var toRestore by remember { mutableStateOf<Pair<android.net.Uri, Backup.Contents>?>(null) }
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            scope.launch {
                status = "guardando…"
                status =
                    withContext(Dispatchers.IO) { runCatching { Backup.export(context, uri) } }
                        .fold({ "Listo: respaldo guardado (${(it / 1024).coerceAtLeast(1)} KB)" }, { "No se pudo guardar: ${it.message}" })
            }
        }
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            scope.launch {
                withContext(Dispatchers.IO) { runCatching { Backup.inspect(context, uri) } }
                    .onSuccess { toRestore = uri to it }
                    .onFailure { status = "Ese archivo no es un respaldo de Lofi" }
            }
        }
    Hint("Un archivo .zip con tus datos de Lofi. Guárdalo en la SD, Drive o donde quieras.")
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyButton("↑ guardar respaldo", onClick = { save.launch(Backup.suggestedName()) }, modifier = Modifier.weight(1f))
        KeyButton("↓ restaurar", active = false, color = Ctos.Text, onClick = { open.launch(arrayOf("application/zip", "application/octet-stream")) }, modifier = Modifier.weight(1f))
    }
    status?.let { Text(it, color = Ctos.Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
    last?.let { Text("último: $it", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
    Toggle("respaldo automático", "Cada semana en Descargas/Lofi/respaldos (en la SD si está); se quedan los últimos 4", auto, Backup::toggleAuto)
    Text("qué incluye (toca para quitar):", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
    Backup.Item.entries.forEach { item ->
        val on = item in items
        Row(
            Modifier.fillMaxWidth().clickable { Backup.toggle(item) }.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(if (on) "[x]" else "[ ]", color = if (on) Ctos.Blue else Ctos.TextDim, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 10.dp))
            Column {
                Text(item.label, color = Ctos.Text, fontSize = 13.sp)
                Text(item.detail, color = Ctos.TextDim, fontSize = 10.sp)
            }
        }
    }
    Text(
        "La sesión de RED no se guarda (por seguridad): al restaurar en otro teléfono, inicia sesión otra vez.",
        color = Ctos.Warning,
        fontSize = 10.sp,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
    toRestore?.let { (uri, contents) ->
        RestoreDialog(
            contents,
            onCancel = { toRestore = null },
            onRestore = {
                toRestore = null
                scope.launch {
                    status = "restaurando…"
                    withContext(Dispatchers.IO) { runCatching { Backup.restore(context, uri) } }
                        .onSuccess { restartApp(context) }
                        .onFailure { status = "No se pudo restaurar: ${it.message}" }
                }
            },
        )
    }
}

/** Qué trae el respaldo y «combinar»: agrega lo que falta, no borra nada. */
@Composable
private fun RestoreDialog(
    contents: Backup.Contents,
    onCancel: () -> Unit,
    onRestore: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().background(Ctos.Surface, Ctos.shape).border(1.dp, Ctos.Blue, Ctos.shape).padding(14.dp)) {
            Text(Ctos.label("RESTAURAR"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            val date = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.forLanguageTag("es-MX")).format(java.util.Date(contents.date))
            Text("hecho el $date · Lofi ${contents.version}", color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(vertical = 4.dp))
            contents.items.forEach { Text("[x] ${it.label}", color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp)) }
            Text(
                "● combinar · agrega lo que falta, no borra nada de lo que ya tienes",
                color = Ctos.Blue,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp).fillMaxWidth().background(Ctos.Selection, Ctos.shape).border(1.dp, Ctos.Blue, Ctos.shape).padding(10.dp),
            )
            Hint("La app se reinicia al terminar.")
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("cancelar", active = false, onClick = onCancel, modifier = Modifier.weight(1f))
                KeyButton("restaurar", onClick = onRestore, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Tras restaurar: se abre de nuevo para que todo lea los datos combinados. */
private fun restartApp(context: android.content.Context) {
    com.kendo.lofi.playback.PlaybackService.player?.pause()
    val intent =
        context.packageManager.getLaunchIntentForPackage(context.packageName)!!
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
    context.startActivity(intent)
    Runtime.getRuntime().exit(0)
}

/** Ajustes › Last.fm (lienzo fila 14): conectar (en last.fm, sin contraseña en Lofi) y opciones. */
@Composable
private fun LastFmSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by LastFm.user.collectAsState()
    val enabled by LastFm.enabled.collectAsState()
    val love by LastFm.love.collectAsState()
    val wifiOnly by LastFm.wifiOnly.collectAsState()
    val today by LastFm.today.collectAsState()
    val pending by LastFm.pending.collectAsState()
    var waiting by remember { mutableStateOf(LastFm.waitingForApproval) }
    var status by remember { mutableStateOf<String?>(null) }

    fun finish(quiet: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { LastFm.finishConnect() }
                .onSuccess {
                    waiting = false
                    status = "Conectado como $it"
                }.onFailure { if (!quiet) status = "Aún no aceptas en last.fm (o no se pudo): ${it.message}" }
        }
    }
    // Al volver del navegador: si ya aceptó, se conecta solo
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && waiting) finish(quiet = true) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    if (!LastFm.available) {
        Hint("Falta la llave de Last.fm en esta versión.")
        return
    }
    if (user == null) {
        Text("Anota en tu perfil lo que escuchas (RED y teléfono).", color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KeyButton("◉ conectar Last.fm", onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { LastFm.startConnect() }
                        .onSuccess { url ->
                            waiting = true
                            status = "Acepta en last.fm y vuelve aquí"
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                        }.onFailure { status = "No se pudo conectar: ${it.message}" }
                }
            }, modifier = Modifier.weight(1f))
            if (waiting) KeyButton("✓ ya acepté", onClick = { finish(quiet = false) }, modifier = Modifier.weight(1f))
        }
        Hint("Abre last.fm: ahí inicias sesión y aceptas. Lofi nunca ve tu contraseña.")
    } else {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("● ", color = Ctos.Cyan, fontSize = 13.sp)
            Text("conectado como ", color = Ctos.Text, fontSize = 13.sp)
            Text(user.orEmpty(), color = Ctos.Cyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            "hoy: $today anotadas" + if (pending > 0) " · pendientes: $pending" else "",
            color = Ctos.TextDim,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Toggle("anotar lo que escucho", "A partir de la mitad de la canción o de 4 min", enabled, LastFm::toggleEnabled)
        Toggle("♥ también en Last.fm", "Al dar ♡ en Lofi, «me encanta» en Last.fm", love, LastFm::toggleLove)
        Toggle("solo con wifi", "Con datos se guardan y se mandan después", wifiOnly, LastFm::toggleWifiOnly)
        Text(
            "desconectar",
            color = Ctos.Error,
            fontSize = 13.sp,
            modifier = Modifier.clickable { LastFm.disconnect() }.padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }
    status?.let { Text(it, color = Ctos.Cyan, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 8.dp)) }
}
