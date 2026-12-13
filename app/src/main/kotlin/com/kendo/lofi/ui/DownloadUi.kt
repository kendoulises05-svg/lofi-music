package com.kendo.lofi.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.data.Settings
import com.kendo.lofi.download.DownloadTarget
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.download.MusicFolders
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** «¿A dónde?» antes de bajar un álbum o playlist entero (modo mixto). */
data class DownloadAsk(
    val title: String,
    val count: Int,
    val start: DownloadTarget,
    val onConfirm: (DownloadTarget) -> Unit,
)

/** El explorador propio de Música/ (árbol). */
data class FolderPick(
    val start: DownloadTarget,
    val onPick: (DownloadTarget) -> Unit,
)

/** El aviso chico de abajo mientras baja: ruta, barra de terminal, «cambiar» y «deshacer». */
data class DownloadNotice(
    val ids: List<String>,
    val target: DownloadTarget,
)

/** Estado de las pantallas de descarga, compartido por toda la app (como el menú ⋮). */
object DownloadUi {
    var ask by mutableStateOf<DownloadAsk?>(null)
    var pick by mutableStateOf<FolderPick?>(null)
    var notice by mutableStateOf<DownloadNotice?>(null)

    fun started(
        ids: List<String>,
        target: DownloadTarget,
    ) {
        // Se puede apagar en Ajustes › descargas (lo mismo se ve en Descargas y en la notificación)
        if (com.kendo.lofi.data.Settings.downloadNotice.value) notice = DownloadNotice(ids, target)
    }
}

// --- hoja «guardar en» ------------------------------------------------------------------

@Composable
fun BoxScope.DownloadAskSheet(request: DownloadAsk) {
    var target by remember(request) { mutableStateOf(request.start) }
    val recents by Settings.recentTargets.collectAsState()
    val dismiss = { DownloadUi.ask = null }
    BackHandler(onBack = dismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = dismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Ctos.Surface, Ctos.shape)
                .border(1.dp, Ctos.Blue.copy(alpha = 0.7f), Ctos.shape)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(Ctos.label("DESCARGAR"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(
                "${request.title} · ${request.count} ${if (request.count == 1) "canción" else "canciones"}",
                color = Ctos.TextDim,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Label("guardar en")
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .background(Ctos.Selection, Ctos.shape)
                    .border(1.dp, Ctos.Blue, Ctos.shape)
                    .clickable { DownloadUi.pick = FolderPick(target) { target = it } }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LineIcon(LineIcons.FOLDER, tint = Ctos.Blue, size = 18.dp)
                Text(target.label, color = Ctos.Cyan, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(horizontal = 10.dp))
                Text("cambiar ›", color = Ctos.Blue, fontSize = 12.sp)
            }
            if (recents.isNotEmpty()) {
                Label("recientes")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    recents.forEach { recent ->
                        val on = recent == target
                        Text(
                            "${recent.volumeLabel} · ${recent.folder}",
                            color = if (on) Ctos.Blue else Ctos.Text,
                            fontSize = 11.sp,
                            maxLines = 1,
                            modifier =
                                Modifier
                                    .border(1.dp, if (on) Ctos.Blue else Ctos.Border, Ctos.shape)
                                    .clickable { target = recent }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("cancelar", active = false, onClick = dismiss, modifier = Modifier.weight(1f))
                KeyButton("↓ descargar", onClick = {
                    dismiss()
                    request.onConfirm(target)
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), color = Ctos.TextDim, fontSize = 10.sp, letterSpacing = 1.sp)
}

// --- explorador en árbol ------------------------------------------------------------------

/** Una fila del árbol: la ruta, el dibujo «├── » y cuántas canciones tiene. */
private data class TreeRow(
    val path: String,
    val prefix: String,
    val songs: Int,
)

private fun treeRows(counts: Map<String, Int>): List<TreeRow> {
    val children = counts.keys.groupBy { it.substringBeforeLast('/', "") }
    val rows = mutableListOf<TreeRow>()
    fun walk(
        parent: String,
        indent: String,
    ) {
        val kids = children[parent].orEmpty()
        kids.forEachIndexed { i, path ->
            val last = i == kids.lastIndex
            rows += TreeRow(path, indent + if (last) "└── " else "├── ", counts.getValue(path))
            walk(path, indent + if (last) "    " else "│   ")
        }
    }
    walk("", "")
    return rows
}

@Composable
fun BoxScope.FolderExplorer(request: FolderPick) {
    val context = LocalContext.current
    val volumes = remember { MusicFolders.volumes(context) }
    var volume by remember { mutableStateOf(request.start.volume.takeIf { v -> volumes.any { it.name == v } } ?: volumes.first().name) }
    var selected by remember { mutableStateOf(if (volume == request.start.volume) request.start.path else "") }
    // Carpetas creadas aquí: aún no existen en el disco hasta que se guarde algo en ellas
    // (la de un álbum nuevo también: se ve marcada como «nueva»)
    var created by remember { mutableStateOf(setOf(request.start)) }
    var naming by remember { mutableStateOf(false) }
    val counts by produceState<Map<String, Int>?>(null, volume) { value = withContext(Dispatchers.IO) { MusicFolders.tree(context, volume) } }
    val dismiss = { DownloadUi.pick = null }
    BackHandler(onBack = { if (naming) naming = false else dismiss() })

    Column(Modifier.fillMaxSize().background(Ctos.Background).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = rememberCornerInsets().top), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClick = dismiss), contentAlignment = Alignment.Center) { Text("◀", color = Ctos.Blue, fontSize = 16.sp) }
            Text(Ctos.label("GUARDAR EN"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        // memoria · SD, con el espacio libre
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            volumes.forEach { v ->
                val on = v.name == volume
                Column(
                    Modifier.weight(1f).clickable {
                        volume = v.name
                        selected = ""
                        naming = false
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        v.label + (MusicFolders.formatFree(v.freeBytes)?.let { " · $it" } ?: ""),
                        color = if (on) Ctos.Blue else Ctos.TextDim,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (on) Ctos.Blue else Color.Transparent))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
        val all =
            counts?.let { map ->
                map.toMutableMap().apply {
                    created.filter { it.volume == volume }.forEach { t ->
                        val parts = t.path.split('/')
                        for (i in 1..parts.size) putIfAbsent(parts.take(i).joinToString("/"), 0)
                    }
                }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
            }
        if (all == null) {
            Spinner("leyendo carpetas…")
        } else {
            LazyColumn(Modifier.weight(1f).padding(top = 4.dp)) {
                item { TreeLine("Música/", "", 0, selected == "") { selected = "" } }
                items(treeRows(all), key = { it.path }) { row ->
                    val isNew = counts?.containsKey(row.path) == false
                    TreeLine(row.path.substringAfterLast('/'), row.prefix, row.songs, selected == row.path, isNew) { selected = row.path }
                }
                item {
                    if (naming) {
                        NewFolderField(onCancel = { naming = false }) { name ->
                            val path = listOf(selected, name).filter(String::isNotBlank).joinToString("/")
                            created = created + DownloadTarget(volume, path)
                            selected = path
                            naming = false
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clickable { naming = true }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("+ nueva carpeta dentro de la elegida", color = Ctos.Blue, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        // Abajo siempre: a dónde va y el botón para elegirla
        Column(Modifier.fillMaxWidth().background(Ctos.Surface, Ctos.shape).border(1.dp, Ctos.Border, Ctos.shape).padding(horizontal = maxOf(16.dp, rememberCornerInsets().bottom), vertical = 10.dp)) {
            val chosen = DownloadTarget(volume, selected)
            Text(
                if (selected.isEmpty()) "Elige una carpeta dentro de Música/" else "se guardará en ${chosen.label}",
                color = if (selected.isEmpty()) Ctos.Warning else Ctos.Cyan,
                fontSize = 12.sp,
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyButton("cancelar", active = false, onClick = dismiss, modifier = Modifier.weight(1f))
                KeyButton("✓ guardar aquí", active = selected.isNotEmpty(), onClick = {
                    if (selected.isNotEmpty()) {
                        dismiss()
                        request.onPick(chosen)
                    }
                }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TreeLine(
    name: String,
    prefix: String,
    songs: Int,
    selected: Boolean,
    isNew: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(if (selected) Ctos.Selection else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(prefix, color = Ctos.Border, fontSize = 13.sp, softWrap = false)
        Text(name, color = if (selected) Ctos.Blue else Ctos.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (isNew) Text("nueva", color = Ctos.Warning, fontSize = 11.sp)
        if (songs > 0) Text("$songs ♪", color = Ctos.TextDim, fontSize = 11.sp)
    }
}

@Composable
private fun NewFolderField(
    onCancel: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val create = { name.replace(Regex("""[/\\:*?"<>|]"""), "").trim(' ', '.').take(60).takeIf(String::isNotEmpty)?.let(onCreate) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            textStyle = TextStyle(color = Ctos.Text, fontFamily = Ctos.BodyFont, fontSize = 14.sp),
            cursorBrush = SolidColor(Ctos.Blue),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { create() }),
            modifier = Modifier.weight(1f).focusRequester(focus).border(1.dp, Ctos.Blue, Ctos.shape).padding(12.dp),
            decorationBox = { inner ->
                Box {
                    if (name.isEmpty()) Text("nombre de la carpeta", color = Ctos.TextDim, fontSize = 14.sp)
                    inner()
                }
            },
        )
        KeyButton("crear", onClick = { create() }, modifier = Modifier.padding(start = 8.dp))
        Text("✕", color = Ctos.TextDim, fontSize = 14.sp, modifier = Modifier.clickable(onClick = onCancel).padding(12.dp))
    }
}

// --- aviso chico con barra de terminal ---------------------------------------------------

/** Barra de texto como la de wget o pip: [■■■■■■□□□□□□□□]. */
private fun terminalBar(
    fraction: Float,
    cells: Int = 14,
): String {
    val full = (fraction.coerceIn(0f, 1f) * cells).toInt()
    return "[" + "■".repeat(full) + "□".repeat(cells - full) + "]"
}

@Composable
fun DownloadNoticeBar(notice: DownloadNotice) {
    val items by Downloads.items.collectAsState()
    val queued by Downloads.queued.collectAsState()
    val progress by Downloads.progress.collectAsState()
    var target by remember(notice) { mutableStateOf(notice.target) }
    val total = notice.ids.size
    val done = notice.ids.count { it !in queued }
    val finished = done == total
    val current = if (!finished) (progress?.percent ?: 0) / 100f else 0f
    val fraction = if (finished) 1f else (done + current) / total
    // Se queda 5 s al terminar (para «cambiar» o «deshacer») y luego se va solo
    LaunchedEffect(notice, finished) {
        if (finished) {
            delay(5_000)
            if (DownloadUi.notice == notice) DownloadUi.notice = null
        }
    }
    val savedAll = finished && notice.ids.all { id -> items.any { it.id == id } }
    // Va en su propio renglón arriba del mini reproductor (antes flotaba y tapaba la lista)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .background(Ctos.Panel, Ctos.shape)
            .border(1.dp, Ctos.Border, Ctos.shape)
            .padding(start = 10.dp, end = 4.dp, top = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (finished) (if (savedAll) "✓ " else "! ") else "↓ ") + target.label,
                color = if (finished && !savedAll) Ctos.Warning else Ctos.Cyan,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Ocultar: sigue bajando (se ve en Descargas y en la notificación); así no tapa la lista
            Text(
                "✕",
                color = Ctos.TextDim,
                fontSize = 12.sp,
                modifier =
                    Modifier
                        .semantics { contentDescription = "ocultar aviso" }
                        .clickable { DownloadUi.notice = null }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(terminalBar(fraction), color = Ctos.Blue, fontSize = 11.sp, softWrap = false)
            Text(
                (if (total > 1) " ${minOf(done + 1, total)}/$total" else "") + " ${(fraction * 100).toInt()}%",
                color = Ctos.TextDim,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            Text("cambiar", color = Ctos.Blue, fontSize = 11.sp, modifier = Modifier.clickable {
                DownloadUi.pick =
                    FolderPick(target) { picked ->
                        target = picked
                        Downloads.move(notice.ids, picked)
                        DownloadUi.notice = notice.copy(target = picked)
                    }
            }.padding(horizontal = 8.dp, vertical = 12.dp))
            Text("deshacer", color = Ctos.Blue, fontSize = 11.sp, modifier = Modifier.clickable {
                Downloads.undo(notice.ids)
                DownloadUi.notice = null
            }.padding(horizontal = 8.dp, vertical = 12.dp))
        }
    }
}
