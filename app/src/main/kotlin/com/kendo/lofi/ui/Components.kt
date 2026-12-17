package com.kendo.lofi.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.delay

@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        Ctos.label(text),
        color = Ctos.Blue,
        fontWeight = FontWeight.Bold,
        fontSize = 14.sp,
        modifier = modifier,
    )
}

/**
 * Panel con borde fino y el título encima del borde, como los paneles de lofi de terminal:
 * ┌「 CANCIONES 」────┐
 */
@Composable
fun Frame(
    title: String?,
    modifier: Modifier = Modifier,
    titleBackground: Color = Ctos.Background,
    content: @Composable ColumnScope.() -> Unit,
) {
    // XMB (esquinas redondas): el título va arriba del recuadro, no montado en la curva del borde
    if (title != null && !Ctos.brackets) {
        Column(modifier) {
            Text(
                Ctos.label(title),
                color = Ctos.Blue,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, Ctos.Border, Ctos.shape)
                    .padding(vertical = 4.dp),
                content = content,
            )
        }
        return
    }
    // ctOS: el título corta la línea de arriba, como en una terminal
    Box(modifier.padding(top = if (title != null) 8.dp else 0.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, Ctos.Border, Ctos.shape)
                .padding(top = if (title != null) 10.dp else 4.dp, bottom = 4.dp),
            content = content,
        )
        if (title != null) {
            // El título se sube para quedar encima del borde
            Text(
                Ctos.label(title),
                color = Ctos.Blue,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 8.dp, y = (-8).dp)
                        .background(titleBackground)
                        .padding(horizontal = 2.dp),
            )
        }
    }
}

/**
 * Toque con respuesta: se hunde un poco (96 %) mientras el dedo está encima y vuelve rápido al soltar,
 * para que se sienta que la app escuchó. Sin la onda de Material (no va con el estilo de terminal).
 * Con «quitar animaciones» del sistema no se mueve.
 */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val still = reduceMotion()
    val scale by animateFloatAsState(
        if (pressed && !still) 0.96f else 1f,
        // Al presionar, rápido; al soltar, un poco más suave (ease-out)
        animationSpec = tween(if (pressed) 90 else 160, easing = FastOutSlowInEasing),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
}

/** Botón de texto con borde fino, como una tecla: `[ ▶ radio ]`. Al menos 44 dp para el dedo. */
@Composable
fun KeyButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    color: Color = if (active) Ctos.Blue else Ctos.TextDim,
    borderColor: Color = if (active) Ctos.Blue.copy(alpha = 0.6f) else Ctos.Border,
) {
    Box(
        modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .pressable(onClick = onClick)
            .border(1.dp, borderColor, Ctos.shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = 12.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, maxLines = 1)
    }
}

/** Botón de texto sin borde (filtros, controles chicos). */
@Composable
fun CtosButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    color: Color = if (active) Ctos.Blue else Ctos.TextDim,
) {
    // Sin borde, pero con 44 dp para el dedo
    Box(
        modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .pressable(onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp, maxLines = 1)
    }
}

/** Ecualizador de texto que se mueve mientras suena: ▁▃▅ → ▃▅▂ → … */
@Composable
fun Equalizer(
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        while (playing) {
            delay(180)
            frame = (frame + 1) % EQ_FRAMES.size
        }
    }
    Text(if (playing) EQ_FRAMES[frame] else "▁▁▁", color = Ctos.Cyan, fontSize = 11.sp, modifier = modifier, maxLines = 1)
}

private val EQ_FRAMES = listOf("▁▃▅", "▃▅▂", "▅▂▇", "▂▇▃", "▇▃▅", "▃▁▆", "▅▆▂", "▆▂▄")

/**
 * Fila densa tipo tabla: ícono de tipo, título y detalle a la derecha en gris.
 * Toque = seleccionar (cursor ▸), doble toque = reproducir, mantener = menú.
 * En canciones ([song]) con «un toque reproduce» (de fábrica, como Stellio) el toque ya reproduce y no
 * espera a ver si viene un doble toque. La que suena muestra el ecualizador.
 */
@Composable
fun ItemRow(
    icon: String,
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
    onDoubleClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    subtitle: String? = null,
    nowPlaying: Boolean = false,
    isPlaying: Boolean = false,
    iconColor: Color = Ctos.Blue,
    art: String? = null,
    song: Boolean = false,
    /** «Música que me gusta»: el arte propio ♥ en vez de la imagen de YouTube. */
    likedArt: Boolean = false,
) {
    val tapToPlay by com.kendo.lofi.data.Settings.tapToPlay.collectAsState()
    val direct = song && tapToPlay
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Ctos.Selection else Color.Transparent)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = if (direct) onDoubleClick else onClick,
                onDoubleClick = if (direct) null else onDoubleClick,
                onLongClick = onLongClick,
            ).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (art != null) {
            // Con carátula (estilo Stellio): la que suena lleva el ecualizador encima
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                if (likedArt) LikedArt(Modifier.size(44.dp)) else Artwork(art.ifEmpty { null }, Modifier.size(44.dp))
                if (nowPlaying) Box(Modifier.size(44.dp).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) { Equalizer(isPlaying) }
            }
            Spacer(Modifier.width(10.dp))
        } else {
            Box(Modifier.width(30.dp)) {
                when {
                    nowPlaying -> Equalizer(isPlaying)
                    selected -> Text("▸", color = Ctos.Blue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    else -> Text(icon, color = iconColor, fontSize = 13.sp)
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = if (nowPlaying) Ctos.Cyan else Ctos.Text,
                fontSize = 13.sp,
                fontWeight = if (nowPlaying) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = Ctos.TextDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(detail, color = Ctos.TextDim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Spinner de terminal mientras carga: ⠋ buscando… */
@Composable
fun Spinner(
    text: String,
    modifier: Modifier = Modifier,
) {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(90)
            frame = (frame + 1) % SPINNER_FRAMES.length
        }
    }
    Text(
        "${SPINNER_FRAMES[frame]} $text",
        color = Ctos.Cyan,
        fontSize = 13.sp,
        modifier = modifier.padding(horizontal = 8.dp, vertical = 12.dp),
    )
}

private const val SPINNER_FRAMES = "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏"

/** Pista de gestos al pie de una lista; se puede apagar en Ajustes › pantalla. */
@Composable
fun GestureHint(
    text: String,
    songs: Boolean = false,
) {
    val show by com.kendo.lofi.data.Settings.showHints.collectAsState()
    val tapToPlay by com.kendo.lofi.data.Settings.tapToPlay.collectAsState()
    // Acostado el alto se va en la lista: la pista se queda para el teléfono parado
    if (!show || isLandscape()) return
    // En listas de canciones con «un toque reproduce», la pista lo dice así
    Hint(if (songs && tapToPlay) text.replace("toque elige, doble toque ▶", "toque ▶").replace("doble toque ▶", "toque ▶") else text)
}

/** Línea de ayuda gris al pie de una lista (como el pie de teclas de lofi de terminal). */
@Composable
fun Hint(text: String) {
    Text(text, color = Ctos.TextDim, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
}

@Composable
fun Message(
    text: String,
    color: Color = Ctos.TextDim,
    modifier: Modifier = Modifier,
) {
    Text(text, color = color, fontSize = 13.sp, modifier = modifier.padding(horizontal = 8.dp, vertical = 12.dp))
}

data class MenuAction(
    val label: String,
    val run: () -> Unit,
)

data class MenuRequest(
    val title: String,
    val subtitle: String?,
    val actions: List<MenuAction>,
)

/** Menú de mantener presionado, estilo ventana de terminal, sobre un fondo oscurecido. */
@Composable
fun BoxScope.ActionMenu(
    request: MenuRequest,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Frame(
            "opciones",
            titleBackground = Ctos.Panel,
            modifier =
                Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .background(Ctos.Panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Text(
                request.title,
                color = Ctos.Text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            request.subtitle?.let {
                Text(it, color = Ctos.TextDim, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp))
            }
            request.actions.forEach { action ->
                Text(
                    action.label,
                    color = Ctos.Blue,
                    fontSize = 14.sp,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                action.run()
                            }.padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
            Text(
                "✕ cerrar",
                color = Ctos.TextDim,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onDismiss).padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}

/** Estado del menú compartido por todas las pantallas. */
class MenuHost {
    var request by mutableStateOf<MenuRequest?>(null)

    fun show(
        title: String,
        subtitle: String?,
        vararg actions: MenuAction,
    ) {
        request = MenuRequest(title, subtitle, actions.toList())
    }
}

/** «1 canción», «12 canciones». */
fun songCount(n: Int) = if (n == 1) "1 canción" else "$n canciones"

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(total / 60, total % 60)
}

fun formatSeconds(seconds: Int?): String = seconds?.let { formatTime(it * 1000L) }.orEmpty()

/**
 * Las carátulas de YouTube vienen chiquitas (w60-h60); para lo grande se piden de [px] (544 en
 * rejillas, 1080 en Sonando). Las de videos (i.ytimg.com) las mejora [VideoArt] al cargarlas.
 */
fun hiResArtwork(
    url: String?,
    px: Int = 544,
): String? =
    // Con ahorro de datos se queda la carátula chica que ya trae YouTube
    if (DataSaver.active) url else url?.replace(Regex("=w\\d+-h\\d+"), "=w$px-h$px")
