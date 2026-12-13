package com.kendo.lofi.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.data.Settings
import com.kendo.lofi.ui.theme.Appearance
import com.kendo.lofi.ui.theme.BarStyle
import com.kendo.lofi.ui.theme.Ctos
import com.kendo.lofi.ui.theme.LofiStyle
import com.kendo.lofi.ui.theme.Mode
import com.kendo.lofi.ui.theme.NowBackground
import com.kendo.lofi.ui.theme.NowLayout
import com.kendo.lofi.ui.theme.Palette
import com.kendo.lofi.ui.theme.Styles
import com.kendo.lofi.ui.theme.hex

/**
 * Ajustes › apariencia (2.0): una vista previa que cambia al momento, combinaciones listas, y debajo lo
 * que se puede ajustar en el orden en que la gente lo busca: estilo, color, claro u oscuro, Sonando.
 */
@Composable
fun AppearanceSettings() {
    val look by Settings.look.collectAsState()
    val presets by Settings.presets.collectAsState()
    val phone by Settings.phoneColor.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    val style = Styles.byId(look.style)

    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LivePreview()

        PresetsBlock(look, presets, onMessage = { message = it })
        message?.let { Text(it, color = Ctos.Cyan, fontSize = 12.sp, modifier = Modifier.padding(vertical = 2.dp)) }

        GroupTitle("estilo")
        StyleCards(look)
        if (style.texture == com.kendo.lofi.ui.theme.Texture.WAVES) {
            SubTitle("fondo animado")
            ChipRow {
                com.kendo.lofi.ui.theme.XmbWave.entries.forEach { w ->
                    Chip(w.label, w == look.waves) { Settings.updateLook { it.copy(waves = w) } }
                }
            }
            Hint("Va detrás de todas las pantallas, con tus dos colores. Se queda quieto con «quitar animaciones» de Android.")
        }

        GroupTitle("color")
        ColorGrid(look, style)
        if (look.accent != null) AccentPicker(look)

        GroupTitle("claro u oscuro")
        ChipRow {
            Mode.entries.forEach { m -> Chip(m.label, m == look.mode) { Settings.updateLook { it.copy(mode = m) } } }
        }
        if (look.mode == Mode.AUTO) Hint("Claro de 7 a 19 h; oscuro de noche.")
        SwitchRow("color de la carátula", "El acento sale de la portada de cada canción.", look.coverAccent) {
            Settings.updateLook { it.copy(coverAccent = !it.coverAccent) }
        }

        GroupTitle("sonando")
        SubTitle("fondo")
        ChipRow {
            NowBackground.entries.forEach { b ->
                val label = if (b == NowBackground.TEXTURE) "${b.label} (${style.texture.label})" else b.label
                Chip(label, b == look.background) { Settings.updateLook { it.copy(background = b) } }
            }
        }
        if (look.layout == NowLayout.FULL) Hint("Con «pantalla completa» el fondo es la carátula misma.")
        SubTitle("carátula")
        ChipRow { NowLayout.entries.forEach { l -> Chip(l.label, l == look.layout) { Settings.updateLook { it.copy(layout = l) } } } }
        SubTitle("barra")
        ChipRow { BarStyle.entries.forEach { b -> Chip(b.label, b == look.bar) { Settings.updateLook { it.copy(bar = b) } } } }
        if (style.effects.isNotEmpty()) {
            SubTitle("efectos")
            ChipRow {
                style.effects.forEach { e ->
                    Chip(e.label, look.has(e)) {
                        Settings.updateLook { l -> l.copy(effects = if (l.has(e)) l.effects - e else l.effects + e) }
                    }
                }
            }
        }

        GroupTitle("color de teléfono")
        Hint("Las canciones del teléfono llevan su propio color, para no confundirlas con las de RED.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Styles.phoneColors.forEach { (id, name) ->
                val color = Styles.phoneColor(id) ?: Ctos.palette.phone
                Box(
                    Modifier
                        .weight(1f)
                        .aspectRatio(1f)
                        .pressable { Settings.savePhoneColor(id) }
                        .background(color, Ctos.smallShape)
                        .border(if (id == phone) 2.dp else 1.dp, if (id == phone) Ctos.Text else Ctos.Border, Ctos.smallShape)
                        .semanticsLabel(name),
                    contentAlignment = Alignment.Center,
                ) {
                    if (id.isEmpty()) Text("auto", color = Color.Black.copy(alpha = 0.7f), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// --- vista previa ----------------------------------------------------------------------------

/** Un Sonando en chico con los colores de ahora: se ve el cambio sin salir de Ajustes. */
@Composable
private fun LivePreview() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .background(Ctos.Surface, Ctos.shape)
            .border(1.dp, Ctos.Border, Ctos.shape)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .background(Brush.linearGradient(listOf(Ctos.Blue, Ctos.Cyan)), Ctos.smallShape),
            contentAlignment = Alignment.Center,
        ) { Text("♪", color = Ctos.Background, fontSize = 30.sp) }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(Ctos.label("sonando"), color = Ctos.TextDim, fontSize = 10.sp, fontFamily = Ctos.MonoFont)
            Text("Legacy Run", color = Ctos.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, style = Ctos.titleStyle, maxLines = 1)
            Text("yuragi", color = Ctos.Cyan, fontSize = 13.sp, maxLines = 1)
            ProgressDraw(0.42f, 9, Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        Box(
            Modifier.padding(start = 10.dp).size(44.dp).background(Ctos.Blue, if (Ctos.brackets) Ctos.shape else CircleShape),
            contentAlignment = Alignment.Center,
        ) { Text("❚❚", color = Ctos.Background, fontSize = 14.sp) }
    }
}

// --- combinaciones listas --------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetsBlock(
    look: Appearance,
    presets: List<Appearance>,
    onMessage: (String) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    val active = Settings.activePreset(look)
    GroupTitle("listos para usar")
    Hint(if (active != null) "Ahora: ${active.name}" else "Ahora: a tu gusto · guárdalo con «+ guardar»")
    ChipRow {
        (Settings.builtInPresets + presets).forEach { p ->
            val st = Styles.byId(p.style)
            val palette = Ctos.paletteOf(p)
            val selected = p.name == active?.name
            Row(
                Modifier
                    .heightIn(min = 44.dp)
                    .background(if (selected) Ctos.Selection else Ctos.Surface, Ctos.shape)
                    .border(1.dp, if (selected) Ctos.Blue else Ctos.Border, Ctos.shape)
                    .combinedClickable(
                        onClick = {
                            deleting = null
                            Settings.saveLook(p)
                        },
                        onLongClick = {
                            if (!p.builtIn) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                deleting = p.name
                            }
                        },
                    ).padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Muestra: el fondo y el acento de ese preset
                Box(Modifier.size(22.dp).background(palette.background, Ctos.smallShape).border(1.dp, Ctos.Border, Ctos.smallShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(10.dp).background(palette.accent, CircleShape))
                }
                Text(p.name, color = Ctos.Text, fontSize = 13.sp, fontFamily = st.title)
            }
        }
        Chip("+ guardar", false) { naming = !naming }
    }
    if (presets.isNotEmpty()) Hint("Mantén uno tuyo para borrarlo.")
    deleting?.let { name ->
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("¿Borrar «$name»?", color = Ctos.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            KeyButton("cancelar", onClick = { deleting = null }, active = false)
            KeyButton(
                "borrar",
                onClick = {
                    Settings.deletePreset(name)
                    deleting = null
                    onMessage("«$name» borrado.")
                },
                color = Ctos.Error,
                borderColor = Ctos.Error,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
    if (naming) {
        PresetNameField(initial = if (active == null || active.builtIn) "" else active.name) { name ->
            val error = Settings.savePreset(name)
            if (error == null) {
                naming = false
                onMessage("«${name.trim()}» guardado.")
            } else {
                onMessage(error)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { sharing = !sharing },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("compartir o importar (.lofitema)", color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(if (sharing) "⌃" else "›", color = Ctos.TextDim, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 8.dp))
    }
    if (sharing) ShareBlock(look, onMessage)
}

@Composable
private fun PresetNameField(
    initial: String,
    onDone: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = name,
            onValueChange = { name = it.take(Appearance.MAX_NAME) },
            singleLine = true,
            textStyle = TextStyle(color = Ctos.Text, fontFamily = Ctos.BodyFont, fontSize = 14.sp),
            cursorBrush = SolidColor(Ctos.Cyan),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone(name) }),
            modifier = Modifier.weight(1f).border(1.dp, Ctos.Cyan.copy(alpha = 0.6f), Ctos.shape).padding(12.dp),
            decorationBox = { inner ->
                Box {
                    if (name.isEmpty()) Text("nombre, p. ej. «noche de lluvia»", color = Ctos.TextDim, fontSize = 14.sp)
                    inner()
                }
            },
        )
        KeyButton("guardar", onClick = { onDone(name) }, modifier = Modifier.padding(start = 8.dp))
    }
}

// --- estilo ----------------------------------------------------------------------------------

@Composable
private fun StyleCards(look: Appearance) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Styles.all.forEach { st ->
            val selected = st.id == look.style
            val v = st.variant(st.sample)
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .pressable { if (!selected) Settings.saveLook(recommended(st.id, look)) }
                    .background(Ctos.Surface, Ctos.shape)
                    .border(if (selected) 2.dp else 1.dp, if (selected) Ctos.Blue else Ctos.Border, Ctos.shape),
            ) {
                // Muestra con los colores y la letra del estilo
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .padding(4.dp)
                        .background(v.background, RoundedCornerShape(st.radius * 0.6f))
                        .padding(horizontal = 10.dp),
                ) {
                    Text(
                        if (st.brackets) "「 Aa 」" else "Aa",
                        color = v.text,
                        fontSize = 22.sp,
                        fontFamily = st.title,
                        modifier = Modifier.align(Alignment.CenterStart),
                    )
                    Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(v.accent, v.accent2).forEach { Box(Modifier.size(14.dp).background(it, RoundedCornerShape(st.radius * 0.3f))) }
                    }
                }
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(st.name, color = if (selected) Ctos.Blue else Ctos.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = st.title)
                    Text(st.note, color = Ctos.TextDim, fontSize = 11.sp, fontFamily = st.body)
                }
            }
        }
    }
}

/** Al cambiar de estilo: su primer preset, pero sin perder el modo (claro/oscuro) que ya elegiste. */
private fun recommended(
    styleId: String,
    current: Appearance,
): Appearance =
    (
        Settings.builtInPresets.firstOrNull { it.style == styleId }
            ?: Appearance(name = "", style = styleId, variant = Styles.byId(styleId).choices.first().id)
    ).copy(mode = current.mode, coverAccent = current.coverAccent)

// --- color -----------------------------------------------------------------------------------

/** Rejilla de colores (4 por fila) como la de Stellio; el último cuadro es «tuyo». */
@Composable
private fun ColorGrid(
    look: Appearance,
    style: LofiStyle,
) {
    val tiles: List<Palette?> = style.choices + listOf(null)
    tiles.chunked(4).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { v ->
                Box(Modifier.weight(1f)) {
                    if (v == null) {
                        OwnColorTile(look)
                    } else {
                        ColorTile(
                            palette = Ctos.paletteOf(look.copy(variant = v.id, accent = null)),
                            name = v.name,
                            selected = look.accent == null && v.id == look.variant,
                        ) { Settings.updateLook { it.copy(variant = v.id, accent = null, accent2 = null) } }
                    }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ColorTile(
    palette: Palette,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.pressable(onClick = onClick).semanticsLabel(name)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(palette.background, Ctos.smallShape)
                .border(if (selected) 2.dp else 1.dp, if (selected) Ctos.Text else Ctos.Border, Ctos.smallShape),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).background(palette.accent, CircleShape))
                Box(Modifier.size(22.dp).background(palette.accent2, CircleShape).border(2.dp, palette.background, CircleShape))
            }
            if (selected) Text("✓", color = palette.text, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Text(
            name,
            color = if (selected) Ctos.Text else Ctos.TextDim,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 3.dp, bottom = 4.dp),
        )
    }
}

/** «tuyo»: al tocarlo se abre el editor con el acento de ahora para ajustarlo. */
@Composable
private fun OwnColorTile(look: Appearance) {
    val selected = look.accent != null
    val rainbow = Brush.sweepGradient(listOf(Color(0xFFFF4D6A), Color(0xFFFFB020), Color(0xFF4CFF6A), Color(0xFF3CCFD8), Color(0xFF9977FF), Color(0xFFFF4D6A)))
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier =
            Modifier.pressable {
                Settings.updateLook {
                    if (it.accent == null) {
                        val now = Ctos.paletteOf(it)
                        it.copy(accent = now.accent, accent2 = now.accent2)
                    } else {
                        it.copy(accent = null, accent2 = null)
                    }
                }
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(Ctos.Background, Ctos.smallShape)
                .border(if (selected) 2.dp else 1.dp, if (selected) Ctos.Text else Ctos.Border, Ctos.smallShape),
            contentAlignment = Alignment.Center,
        ) {
            val own = look.accent
            if (own == null) {
                Box(Modifier.size(26.dp).background(rainbow, CircleShape))
            } else {
                val p = Ctos.paletteOf(look)
                Row(horizontalArrangement = Arrangement.spacedBy((-6).dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp).background(p.accent, CircleShape))
                    Box(Modifier.size(22.dp).background(p.accent2, CircleShape).border(2.dp, Ctos.Background, CircleShape))
                }
            }
            if (selected) Text("✓", color = Ctos.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Text("tuyo", color = if (selected) Ctos.Text else Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(top = 3.dp, bottom = 4.dp))
    }
}

/**
 * «tuyo»: dos colores, cada uno se elige tocando (sin números ni barras). El 1 es el acento (botones,
 * títulos); el 2 acompaña (ondas de XMB, degradados, visualizador). «auto» deja que el 2 salga del 1.
 */
@Composable
private fun AccentPicker(look: Appearance) {
    var editing by remember { mutableStateOf(1) }
    val palette = Ctos.paletteOf(look)
    val current = if (editing == 1) palette.accent else palette.accent2
    Column(
        Modifier.fillMaxWidth().background(Ctos.Surface, Ctos.shape).border(1.dp, Ctos.Border, Ctos.shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1 to palette.accent, 2 to palette.accent2).forEach { (n, c) ->
                val on = editing == n
                Row(
                    Modifier
                        .weight(1f)
                        .pressable { editing = n }
                        .semanticsLabel("color $n")
                        .background(if (on) Ctos.Selection else Ctos.Panel, Ctos.smallShape)
                        .border(if (on) 2.dp else 1.dp, if (on) Ctos.Text else Ctos.Border, Ctos.smallShape)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(20.dp).background(c, CircleShape))
                    Text(
                        if (n == 1) "color 1" else if (look.accent2 == null) "color 2 · auto" else "color 2",
                        color = if (on) Ctos.Text else Ctos.TextDim,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            if (editing == 1) "botones, títulos y barra" else "ondas, degradados y visualizador",
            color = Ctos.TextDim,
            fontSize = 12.sp,
        )
        ACCENTS.chunked(8).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { hex ->
                    val c = Color(hex)
                    val selected = c.hex() == current.hex() && (editing == 1 || look.accent2 != null)
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .pressable {
                                Settings.updateLook { if (editing == 1) it.copy(accent = c) else it.copy(accent2 = c) }
                            }.semanticsLabel(c.hex())
                            .background(c, CircleShape)
                            .border(if (selected) 3.dp else 0.dp, if (selected) Ctos.Text else Color.Transparent, CircleShape),
                    )
                }
            }
        }
        if (editing == 2 && look.accent2 != null) {
            KeyButton("↺ auto (sale del color 1)", onClick = { Settings.updateLook { it.copy(accent2 = null) } })
        }
    }
}

/** Los colores de «tuyo»: vivos, pastel y profundos (8 tonos cada fila). */
private val ACCENTS =
    listOf(
        // vivos
        0xFFFF3B55, 0xFFFF8A3D, 0xFFFFC53D, 0xFF4CDB6A, 0xFF22D3EE, 0xFF3D8BFF, 0xFF9B6BFF, 0xFFFF4FD8,
        // pastel
        0xFFFF9AA8, 0xFFFFC29A, 0xFFFFE39A, 0xFFA8F0B5, 0xFF9FEFF2, 0xFFA9CBFF, 0xFFD2BEFF, 0xFFFFB3EC,
        // profundos
        0xFFC0392B, 0xFFD9661F, 0xFFC9A227, 0xFF2E9E57, 0xFF1A9BAA, 0xFF2F5FD0, 0xFF6A3FD0, 0xFFC02F8E,
    )

// --- compartir -------------------------------------------------------------------------------

@Composable
private fun ShareBlock(
    look: Appearance,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val fileName = (Settings.activePreset(look)?.name ?: "mi apariencia").replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "apariencia" }
    val named = look.copy(name = Settings.activePreset(look)?.name ?: "Mi apariencia")
    val save =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(named.toFileText().toByteArray()) } }
                .onSuccess { onMessage("Archivo guardado.") }
                .onFailure { onMessage("No se pudo guardar: ${it.message}") }
        }
    val open =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            val text = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }.getOrNull()
            onMessage(importText(text))
        }
    Hint("Cada apariencia es un archivo corto: se manda por WhatsApp, va en el respaldo y se puede subir al repositorio.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyButton("⇪ compartir", onClick = {
            val send =
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "${named.name}.lofitema")
                    putExtra(Intent.EXTRA_TEXT, named.toFileText())
                }
            context.startActivity(Intent.createChooser(send, "Compartir apariencia"))
        })
        KeyButton("↓ guardar archivo", onClick = { save.launch("$fileName.lofitema") })
        KeyButton("abrir archivo", onClick = { open.launch(arrayOf("*/*")) })
        KeyButton("pegar", onClick = { onMessage(importText(clipboard.getText()?.text)) })
    }
}

/** Agrega un .lofitema pegado o abierto; devuelve el aviso para mostrar. */
private fun importText(text: String?): String {
    if (text.isNullOrBlank()) return "No hay nada que agregar: copia o abre un .lofitema."
    return Appearance.parse(text).fold(
        onSuccess = { "«${Settings.addPreset(it).name}» agregado a tus presets." },
        onFailure = { it.message ?: "No es un .lofitema válido." },
    )
}

// --- piezas ----------------------------------------------------------------------------------

@Composable
private fun GroupTitle(title: String) {
    Text(
        Ctos.label(title),
        color = Ctos.Blue,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
    )
}

@Composable
private fun SubTitle(title: String) {
    Text(title, color = Ctos.TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .pressable(onClick = onClick)
            .background(if (selected) Ctos.Selection else Ctos.Background, Ctos.shape)
            .border(1.dp, if (selected) Ctos.Blue else Ctos.Border, Ctos.shape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = if (selected) Ctos.Blue else Ctos.Text, fontSize = 13.sp)
    }
}

@Composable
private fun SwitchRow(
    label: String,
    detail: String,
    on: Boolean,
    onToggle: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(onClick = onToggle).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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

private fun Modifier.semanticsLabel(name: String) = semantics { contentDescription = name }
