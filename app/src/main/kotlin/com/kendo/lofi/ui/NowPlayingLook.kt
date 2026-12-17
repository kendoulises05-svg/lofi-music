package com.kendo.lofi.ui

import android.provider.Settings.Global
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import com.kendo.lofi.data.Settings
import com.kendo.lofi.playback.Spectrum
import com.kendo.lofi.ui.theme.BarStyle
import com.kendo.lofi.ui.theme.Ctos
import com.kendo.lofi.ui.theme.Effect
import com.kendo.lofi.ui.theme.NowBackground
import com.kendo.lofi.ui.theme.NowLayout
import com.kendo.lofi.ui.theme.Texture
import com.kendo.lofi.ui.theme.XmbWave
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** ¿El sistema pidió quitar animaciones? (Accesibilidad › quitar animaciones) */
@Composable
internal fun reduceMotion(): Boolean {
    val context = LocalContext.current
    return remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

// --- acento de la carátula ----------------------------------------------------------------

/** Con «acento de la carátula», saca el color fuerte de la portada que suena y lo pasa al tema. */
@Composable
fun CoverAccentEffect(player: PlayerConnection) {
    val look by Settings.look.collectAsState()
    val url = player.current?.artworkUri?.toString()
    val context = LocalContext.current
    LaunchedEffect(url, look.coverAccent) {
        if (!look.coverAccent || url == null) {
            Ctos.setCoverColor(null)
            return@LaunchedEffect
        }
        val bitmap =
            runCatching {
                val request = ImageRequest.Builder(context).data(url).size(48).allowHardware(false).build()
                SingletonImageLoader.get(context).execute(request).image?.toBitmap()
            }.getOrNull()
        Ctos.setCoverColor(bitmap?.let(::dominantColor))
    }
}

/** El tono que más pesa en la imagen (los grises casi no cuentan). */
private fun dominantColor(bitmap: android.graphics.Bitmap): Color? {
    val buckets = DoubleArray(12)
    val sums = Array(12) { DoubleArray(3) }
    val hsl = FloatArray(3)
    for (x in 0 until bitmap.width step 2) {
        for (y in 0 until bitmap.height step 2) {
            val c = bitmap.getPixel(x, y)
            androidx.core.graphics.ColorUtils.colorToHSL(c, hsl)
            val weight = hsl[1] * (1f - abs(hsl[2] - 0.5f) * 2f)
            if (weight < 0.08f) continue
            val b = ((hsl[0] / 30f).toInt()).coerceIn(0, 11)
            buckets[b] += weight.toDouble()
            sums[b][0] += android.graphics.Color.red(c) * weight
            sums[b][1] += android.graphics.Color.green(c) * weight
            sums[b][2] += android.graphics.Color.blue(c) * weight
        }
    }
    val best = buckets.indices.maxByOrNull { buckets[it] } ?: return null
    if (buckets[best] <= 0.0) return null
    val w = buckets[best]
    return Color((sums[best][0] / w).toFloat() / 255f, (sums[best][1] / w).toFloat() / 255f, (sums[best][2] / w).toFloat() / 255f)
}

// --- fondo de Sonando ---------------------------------------------------------------------

/** Lo que va detrás de todo en Sonando: según el fondo y la distribución elegidos. */
@Composable
internal fun BoxScope.NowBackdrop(artwork: String?) {
    val look = Ctos.look
    val bg = Ctos.Background
    if (look.layout == NowLayout.FULL) {
        artwork?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to bg.copy(alpha = 0.55f),
                    0.22f to Color.Transparent,
                    0.5f to bg.copy(alpha = 0.55f),
                    0.78f to bg,
                ),
            ),
        )
        return
    }
    when (look.background) {
        NowBackground.PLAIN -> Unit
        NowBackground.BLUR ->
            artwork?.let { url ->
                val context = LocalContext.current
                // Pedirla chiquita y estirarla ya la difumina en cualquier Android; blur() suma en 12+
                val request = remember(url) { ImageRequest.Builder(context).data(url).size(32).build() }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().graphicsLayer { scaleX = 1.2f; scaleY = 1.2f; alpha = 0.6f }.blur(36.dp),
                )
                Box(Modifier.matchParentSize().background(bg.copy(alpha = 0.4f)))
            }
        NowBackground.GRADIENT ->
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to lerp(bg, Ctos.Blue, 0.38f), 0.62f to bg)))
        NowBackground.TEXTURE -> TextureLayer(Ctos.style.texture)
    }
}

@Composable
private fun BoxScope.TextureLayer(texture: Texture) {
    if (texture == Texture.WAVES) return XmbWaves(Modifier.matchParentSize())
    val border = Ctos.Border
    Canvas(Modifier.matchParentSize()) {
        val step = 22.dp.toPx()
        var y = 0f
        while (y < size.height * 0.75f) {
            val a = 0.55f * (1f - y / (size.height * 0.75f))
            drawLine(border.copy(alpha = a), Offset(0f, y), Offset(size.width, y), 1f)
            y += step
        }
        var x = 0f
        while (x < size.width) {
            drawLine(
                Brush.verticalGradient(0f to border.copy(alpha = 0.55f), 0.75f to Color.Transparent, endY = size.height),
                Offset(x, 0f),
                Offset(x, size.height * 0.75f),
                1f,
            )
            x += step
        }
    }
}

/**
 * Reloj del fondo, a ~20 cuadros por segundo (las olas van lentas; no hace falta más) y quieto con
 * la app escondida o con «quitar animaciones». Entre cuadro y cuadro duerme: no tiene a la pantalla
 * pidiendo cuadros todo el tiempo.
 */
@Composable
private fun slowClock(
    running: Boolean = true,
    /** Espera entre cuadros: 0 = cada cuadro de la pantalla (60 fps). */
    pauseMs: Long = 45,
): androidx.compose.runtime.MutableLongState {
    val clock = remember { mutableLongStateOf(0L) }
    val still = reduceMotion()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    val visible = state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
    LaunchedEffect(visible, still, running, pauseMs) {
        if (!visible || still || !running) return@LaunchedEffect
        val start = withFrameNanos { it } - clock.longValue
        while (true) {
            withFrameNanos { now -> clock.longValue = now - start }
            if (pauseMs > 0) kotlinx.coroutines.delay(pauseMs)
        }
    }
    return clock
}

/**
 * Fondo del XMB, como el de la PS3: degradado del color del tema (más oscuro de noche), una cinta
 * de ondas transparente hecha de muchas líneas finas que se cruzan despacio, con brillo al centro,
 * y chispitas que flotan. Las ondas usan los dos acentos (los del mes o los tuyos).
 *
 * Lo fijo (degradados) y lo que se mueve (olas) van en capas aparte: cada cuadro repinta solo las
 * olas, no el degradado ni la pantalla de encima.
 */
@Composable
internal fun XmbWaves(
    modifier: Modifier = Modifier,
    paused: Boolean = false,
) {
    val bg = Ctos.Background
    val accent = Ctos.Blue
    val accent2 = Ctos.Cyan
    val light = Ctos.isLight
    val kind = Ctos.look.waves
    // PS3 en la tarjeta gráfica (Android 13+): 60 cuadros sin cargar al procesador. Si no, el dibujo de líneas
    val gpu = kind == XmbWave.PS3 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    val shader = remember(gpu) { if (gpu) runCatching { XmbShader() }.getOrNull() else null }
    // La PSP son dos curvas (barato): también a 60. Las líneas del PS3 de respaldo, a ~30
    val clock = slowClock(running = !paused, pauseMs = if (shader != null || kind == XmbWave.PSP) 0L else 25L)
    // De noche baja el brillo, como la PS3 (de 7 a 19 h es de día); se revisa cada 5 minutos
    var hour by remember { mutableIntStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(5 * 60_000L)
            hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        }
    }
    val night = if (light || hour in 7..18) 0f else if (hour in 19..21 || hour in 5..6) 0.35f else 0.55f
    val glow = if (light) 0.5f else 1f - night * 0.6f
    if (shader != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        // Arriba el color del tema, claro como la PS3; abajo el fondo (más oscuro de noche)
        val top = lerp(bg, accent, if (light) 0.25f else 0.55f * glow)
        val bottom = lerp(bg, Color.Black, if (light) 0f else night * 0.5f)
        Box(
            modifier.graphicsLayer().drawBehind {
                drawRect(shader.brush(size.width, size.height, clock.longValue / 1e9f, top, bottom, accent, accent2, light, glow))
            },
        )
        return
    }
    Box(modifier) {
        Box(
            Modifier.matchParentSize().drawBehind {
                val w = size.width
                val h = size.height
                when (kind) {
                    XmbWave.PS3 -> {
                        drawRect(Brush.linearGradient(listOf(lerp(bg, accent, 0.20f * glow), bg, lerp(bg, accent2, 0.12f * glow)), Offset(0f, 0f), Offset(w, h)))
                        // El resplandor de donde nace la cinta (abajo a la izquierda)
                        drawRect(Brush.radialGradient(listOf(lerp(accent2, Color.White, 0.5f).copy(alpha = 0.20f * glow), Color.Transparent), Offset(w * 0.02f, h * 0.66f), maxOf(w, h) * 0.45f))
                    }
                    XmbWave.PSP ->
                        // Arriba más oscuro, como metal cepillado con luz de lado
                        drawRect(Brush.linearGradient(listOf(lerp(bg, accent, 0.10f * glow), lerp(bg, accent, 0.30f * glow)), Offset(0f, 0f), Offset(w, h * 0.6f)))
                }
                if (night > 0f) drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = night * 0.5f)))
            },
        )
        Box(
            Modifier.matchParentSize().graphicsLayer().drawBehind {
                val t = clock.longValue / 1e9f
                when (kind) {
                    XmbWave.PS3 -> drawPs3Ribbon(t, accent, accent2, light, glow)
                    XmbWave.PSP -> drawPspWave(t, bg, accent, accent2, light, glow)
                }
            },
        )
    }
}

/** PSP: una sola ola grande y lisa; abajo un tono más claro, con un filo brillante y un reflejo. */
private fun DrawScope.drawPspWave(
    t: Float,
    bg: Color,
    accent: Color,
    accent2: Color,
    light: Boolean,
    glow: Float,
) {
    val w = size.width
    val h = size.height
    val pi = PI.toFloat()
    val step = 16.dp.toPx()
    val count = (w / step).toInt() + 3

    fun edge(
        phase: Float,
        lift: Float,
    ): Path {
        val path = Path()
        var px = 0f
        var py = 0f
        for (i in 0 until count) {
            val x = -step + i * step
            val u = x / w
            val y = h * (0.66f - lift) + sin(u * 1.5f * pi + t * 0.42f + phase) * h * 0.045f + sin(u * 0.6f * pi - t * 0.27f) * h * 0.03f + sin(u * 2.7f * pi + t * 0.19f) * h * 0.012f
            if (i == 0) path.moveTo(x, y) else path.quadraticTo(px, py, (px + x) / 2f, (py + y) / 2f)
            px = x
            py = y
        }
        path.lineTo(px, py)
        return path
    }
    val main = edge(0f, 0f)
    val fill = Path().apply {
        addPath(main)
        lineTo(w + step, h)
        lineTo(-step, h)
        close()
    }
    val low = lerp(bg, accent2, if (light) 0.22f else 0.28f * glow)
    val high = lerp(bg, accent2, if (light) 0.38f else 0.46f * glow)
    drawPath(fill, Brush.linearGradient(listOf(low, high), Offset(0f, h * 0.55f), Offset(w, h)))
    // Reflejo: una segunda curva apenas arriba, con un velo entre las dos
    val sheen = edge(0.35f, 0.018f)
    drawPath(sheen, Color.White.copy(alpha = 0.12f * glow), style = Stroke(1.dp.toPx()))
    val band = Path().apply {
        addPath(sheen)
        lineTo(w + step, h * 0.75f)
        lineTo(-step, h * 0.75f)
        close()
    }
    drawPath(band, Brush.verticalGradient(0f to Color.White.copy(alpha = 0.06f * glow), 1f to Color.Transparent, startY = h * 0.5f, endY = h * 0.75f))
    // El filo brillante de la ola
    drawPath(main, Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.15f * glow), Color.White.copy(alpha = 0.45f * glow), Color.White.copy(alpha = 0.2f * glow))), style = Stroke(1.6.dp.toPx()))
}

private const val WAVE_LINES = 11

private fun DrawScope.drawPs3Ribbon(
    t: Float,
    accent: Color,
    accent2: Color,
    light: Boolean,
    glow: Float,
) {
    val w = size.width
    val h = size.height
    // La cinta sube en diagonal: nace abajo a la izquierda y sale a media altura por la derecha
    fun center(u: Float) = h * (0.64f - 0.24f * u)
    val amp = minOf(h * 0.06f, 60.dp.toPx())
    // Pocos puntos unidos con curvas suaves: se ve igual de liso y cuesta una fracción
    val step = 16.dp.toPx()
    val count = (w / step).toInt() + 3
    val pi = PI.toFloat()
    var top: Path? = null
    for (k in 0 until WAVE_LINES) {
        val f = k / (WAVE_LINES - 1f)
        val path = Path()
        var px = 0f
        var py = 0f
        for (i in 0 until count) {
            val x = -step + i * step
            val u = x / w
            // Dos ondas largas que se cruzan; cada línea va un poco desfasada y así forman la cinta
            val y =
                center(u) +
                    sin(u * 2.4f * pi + t * 0.58f + f * 1.6f) * amp * (0.55f + 0.45f * f) +
                    sin(u * 4.1f * pi - t * 0.41f + f * 2.3f) * amp * 0.35f +
                    (f - 0.5f) * amp * 0.9f * sin(t * 0.15f + u * 3f)
            if (i == 0) {
                path.moveTo(x, y)
            } else {
                path.quadraticTo(px, py, (px + x) / 2f, (py + y) / 2f)
            }
            px = x
            py = y
        }
        path.lineTo(px, py)
        if (k == 0) top = path
        // Líneas claras (casi blancas) teñidas de los dos colores, como las de la PS3
        val color = lerp(lerp(accent, accent2, f), Color.White, if (light) 0f else 0.35f)
        val a = (0.20f + 0.28f * (1f - abs(f - 0.5f) * 2f)) * glow
        // La línea del centro lleva un halo ancho y tenue: da el brillo de la cinta
        if (k == WAVE_LINES / 2) drawPath(path, color.copy(alpha = 0.07f * glow), style = Stroke(26.dp.toPx(), cap = StrokeCap.Round))
        // Las líneas se desvanecen en las orillas y brillan al centro
        val edge =
            Brush.horizontalGradient(
                0f to color.copy(alpha = a * 1.3f),
                0.5f to color.copy(alpha = a),
                0.9f to color.copy(alpha = a * 0.5f),
                1f to Color.Transparent,
            )
        drawPath(path, edge, style = Stroke(if (k == 0 || k == WAVE_LINES - 1) 1.6.dp.toPx() else 0.8.dp.toPx()))
    }
    // Velo transparente bajo la primera línea (la «tela» de la ola)
    top?.let { edgePath ->
        val sheet = Path()
        sheet.addPath(edgePath)
        sheet.lineTo(w + step, h)
        sheet.lineTo(-step, h)
        sheet.close()
        drawPath(sheet, Brush.verticalGradient(0f to accent2.copy(alpha = 0.08f * glow), 1f to Color.Transparent, startY = h * 0.4f, endY = h))
    }
    // Chispitas pegadas a la cinta, más juntas donde nace (izquierda); avanzan despacio y titilan
    if (!light) {
        for (i in 0 until 30) {
            val seedX = ((i * 7919) % 1000) / 1000f
            val seedY = ((i * 104729) % 1000) / 1000f - 0.5f
            val speed = 0.004f + ((i * 31) % 7) * 0.0015f
            val u = ((seedX * seedX + t * speed) % 1f)
            val x = u * w
            val y = center(u) + seedY * amp * (3.2f - 1.6f * u)
            val twinkle = 0.45f + 0.55f * sin(t * (1.1f + (i % 5) * 0.35f) + i)
            drawCircle(Color.White.copy(alpha = 0.6f * twinkle * glow * (1.1f - 0.6f * u)), radius = (0.8f + (i % 3) * 0.55f).dp.toPx(), center = Offset(x, y))
        }
    }
}

/** Fondo de la app: color del tema, con las olas del XMB si es ese estilo; el contenido respeta las barras del sistema. */
@Composable
fun XmbScreen(
    /** Con algo opaco encima (Sonando) las olas se quedan quietas: no se ven y no gastan. */
    paused: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Ctos.Background)) {
        if (Ctos.style.texture == Texture.WAVES) XmbWaves(Modifier.matchParentSize(), paused)
        Box(Modifier.fillMaxSize().safeDrawingPadding(), content = content)
    }
}

// --- efectos ------------------------------------------------------------------------------

/** Líneas CRT: van encima de todo, sin tapar los toques. */
@Composable
internal fun BoxScope.OverlayEffects() {
    val look = Ctos.look
    if (look.has(Effect.CRT)) {
        Canvas(Modifier.matchParentSize()) {
            var y = 0f
            val step = 3.dp.toPx()
            while (y < size.height) {
                drawLine(Color.Black.copy(alpha = 0.22f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                y += step
            }
        }
    }
}

/** Glitch al cambiar de canción: unos saltos de lado y de color de un tercio de segundo. */
@Composable
internal fun Modifier.glitchOn(key: Any?): Modifier {
    if (!Ctos.look.has(Effect.GLITCH) || reduceMotion()) return this
    val shake = remember { Animatable(0f) }
    LaunchedEffect(key) {
        if (key == null) return@LaunchedEffect
        shake.snapTo(1f)
        shake.animateTo(0f, tween(380, easing = LinearEasing))
    }
    return graphicsLayer {
        val v = shake.value
        if (v > 0f) {
            val step = (v * 8).toInt()
            translationX = (if (step % 2 == 0) -1 else 1) * 5.dp.toPx() * v
            alpha = if (step % 3 == 0) 0.7f else 1f
        }
    }
}

/**
 * Visualizador: barras por frecuencia (graves a la izquierda) de lo que está sonando de verdad,
 * con [Spectrum]. No usa el micrófono. En pausa las barras bajan suave y se queda quieto
 * (no dibuja de más ni gasta batería).
 */
@Composable
internal fun SpectrumVisualizer(
    playing: Boolean,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 34.dp,
) {
    val accent = Ctos.Blue
    val accent2 = Ctos.Cyan
    val round = Ctos.radius > 0.dp
    val still = reduceMotion()
    val levels = remember { FloatArray(Spectrum.BANDS) }
    val peaks = remember { FloatArray(Spectrum.BANDS) }
    val target = remember { FloatArray(Spectrum.BANDS) }
    val raw = remember { FloatArray(Spectrum.BANDS) }
    val fall = remember { FloatArray(Spectrum.BANDS) } // velocidad de caída de cada barra
    val peakFall = remember { FloatArray(Spectrum.BANDS) }
    val peakHold = remember { FloatArray(Spectrum.BANDS) } // segundos que la rayita se queda arriba
    // Piso y techo que se acomodan a la canción: las muy masterizadas ya no llenan todo y las bajitas (lofi) sí se mueven
    val range = remember { floatArrayOf(0.3f, 0.8f) }
    var frame by remember { mutableLongStateOf(0L) }
    DisposableEffect(Unit) {
        val stop = Spectrum.watch()
        onDispose { stop() }
    }
    LaunchedEffect(playing, still) {
        var last = withFrameNanos { it }
        while (true) {
            var moving = false
            withFrameNanos { now ->
                val dt = ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                val n = Spectrum.BANDS
                val sounding = Spectrum.current(playing, raw)
                if (!sounding) raw.fill(0f)
                if (sounding) {
                    var top = 0f
                    var sum = 0f
                    for (v in raw) {
                        if (v > top) top = v
                        sum += v
                    }
                    // Piso: un poco abajo del promedio de los últimos ~2 s. Techo: lo más alto, que baja despacio
                    val floor = sum / n * 0.8f
                    range[0] += (floor - range[0]) * (dt * 0.5f).coerceAtMost(1f)
                    range[1] = if (top > range[1]) range[1] + (top - range[1]) * (dt * 8f).coerceAtMost(1f) else range[1] - dt * 0.05f
                    range[1] = range[1].coerceAtLeast(range[0] + 0.2f)
                }
                val lo = range[0]
                val span = range[1] - lo
                // Cada barra con un poco de sus vecinas: se mueven como una ola, no como teclas sueltas
                for (i in 0 until n) {
                    val l = raw[maxOf(i - 1, 0)]
                    val r = raw[minOf(i + 1, n - 1)]
                    val v = raw[i] * 0.6f + (l + r) * 0.2f
                    target[i] = if (v <= 0f) 0f else (0.12f + 0.88f * (v - lo) / span).coerceIn(0f, 1f)
                }
                for (i in 0 until n) {
                    val old = levels[i]
                    if (still) {
                        levels[i] = target[i]
                    } else if (target[i] > old) {
                        // Sube rápido pero no de golpe: el golpe se ve sin parpadear
                        levels[i] = old + (target[i] - old) * (dt * 22f).coerceAtMost(1f)
                        fall[i] = 0f
                    } else {
                        // Cae con gravedad: empieza lento y acelera, como algo que pesa
                        fall[i] += dt * 5f
                        levels[i] = maxOf(target[i], old - fall[i] * dt)
                    }
                    // La rayita de arriba se queda un momento y luego cae
                    if (levels[i] >= peaks[i]) {
                        peaks[i] = levels[i]
                        peakHold[i] = 0.35f
                        peakFall[i] = 0f
                    } else if (peakHold[i] > 0f) {
                        peakHold[i] -= dt
                    } else {
                        peakFall[i] += dt * 2.5f
                        peaks[i] = maxOf(levels[i], peaks[i] - peakFall[i] * dt)
                    }
                    if (abs(levels[i] - old) > 0.0005f || levels[i] > 0.002f || peaks[i] > 0.02f) moving = true
                }
                frame = now
            }
            // Ya en reposo (pausa): dejar de pedir cuadros
            if (!playing && !moving) break
            if (still) kotlinx.coroutines.delay(120)
        }
    }
    // Capa propia: las barras se repintan solas, sin arrastrar al resto de Sonando
    Canvas(modifier.fillMaxWidth().height(height).graphicsLayer()) {
        frame // se vuelve a dibujar con cada cuadro
        val n = Spectrum.BANDS
        val gap = 3.dp.toPx()
        val w = (size.width - gap * (n - 1)) / n
        val minH = 2.dp.toPx()
        val brush = Brush.verticalGradient(0f to accent2, 1f to accent, startY = 0f, endY = size.height)
        for (i in 0 until n) {
            val h = minH + (size.height - minH) * levels[i]
            val x = i * (w + gap)
            drawRoundRect(
                brush,
                Offset(x, size.height - h),
                Size(w, h),
                if (round) CornerRadius(w / 3) else CornerRadius.Zero,
                alpha = 0.35f + 0.55f * levels[i].coerceAtMost(1f),
            )
            if (peaks[i] > 0.02f && peaks[i] > levels[i] + 0.01f) {
                val py = size.height - minH - (size.height - minH) * peaks[i] - 2.dp.toPx()
                drawRect(accent2.copy(alpha = 0.8f), Offset(x, py.coerceAtLeast(0f)), Size(w, 1.5.dp.toPx()))
            }
        }
    }
}

/** Cursor ▌ que parpadea (encendido medio segundo, apagado medio segundo). */
@Composable
internal fun BlinkCursor(fontSize: Int) {
    val blink by rememberInfiniteTransition(label = "cursor").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec =
            infiniteRepeatable(
                keyframes {
                    durationMillis = 1100
                    1f at 0 using LinearEasing
                    1f at 549
                    0f at 550
                    0f at 1099
                },
                RepeatMode.Restart,
            ),
        label = "cursor",
    )
    Text("▌", color = Ctos.Blue.copy(alpha = blink), fontSize = fontSize.sp)
}

// --- disco --------------------------------------------------------------------------------

/** Disco de vinilo con la carátula al centro; gira mientras suena. */
@Composable
internal fun Disc(
    artwork: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val angle = remember { Animatable(0f) }
    val still = reduceMotion()
    LaunchedEffect(playing, still) {
        if (!playing || still) return@LaunchedEffect
        while (true) {
            angle.animateTo(angle.value + 360f, tween(9000, easing = LinearEasing))
            angle.snapTo(angle.value % 360f)
        }
    }
    val vinyl = if (Ctos.isLight) Color(0xFF2A2522) else Color(0xFF111114)
    Box(
        modifier
            .aspectRatio(1f)
            .graphicsLayer { rotationZ = angle.value }
            .clip(CircleShape)
            .background(vinyl)
            .drawBehind {
                val c = Offset(size.width / 2, size.height / 2)
                var r = size.minDimension * 0.2f
                while (r < size.minDimension / 2) {
                    drawCircle(Color.White.copy(alpha = 0.035f), r, c, style = Stroke(1f))
                    r += 3.dp.toPx()
                }
                // Reflejo de luz
                drawArc(Color.White.copy(alpha = 0.025f), 30f, 40f, true)
                drawArc(Color.White.copy(alpha = 0.018f), 210f, 30f, true)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize(0.38f).clip(CircleShape).background(Ctos.Surface).border(3.dp, Color.Black.copy(alpha = 0.6f), CircleShape)) {
            artwork?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.align(Alignment.Center).size(9.dp).clip(CircleShape).background(Ctos.Background))
        }
    }
}

// --- botón ▶ -------------------------------------------------------------------------------

/** El botón grande de ▶/❚❚, con la forma de cada estilo. */
@Composable
internal fun PlayButton(
    glyph: String,
    onClick: () -> Unit,
) {
    val accent = Ctos.Blue
    when (Ctos.style.id) {
        "ctos" ->
            Box(Modifier.border(1.dp, accent, Ctos.shape).clickable(onClick = onClick).padding(horizontal = 24.dp, vertical = 12.dp)) {
                Text(glyph, color = accent, fontSize = 24.sp)
            }
        "xmb" ->
            Box(
                Modifier
                    .size(64.dp)
                    .drawBehind { drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.55f), Color.Transparent)), size.minDimension * 0.75f) }
                    .clip(CircleShape)
                    .border(1.5.dp, accent, CircleShape)
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) { Text(glyph, color = Ctos.Text, fontSize = 24.sp) }
        else -> {
            val shape = if (Ctos.style.id == "lofi") RoundedCornerShape(24.dp) else CircleShape
            Box(
                Modifier.size(width = if (Ctos.style.id == "lofi") 72.dp else 64.dp, height = 64.dp).clip(shape).background(accent).clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) { Text(glyph, color = Ctos.Background, fontSize = 24.sp) }
        }
    }
}

// --- barra de progreso ---------------------------------------------------------------------

/**
 * La barra de progreso en el estilo elegido (rayitas, línea, bloques u onda). Se dibuja para que lo
 * lleno coincida exacto con el tiempo; lo que se funde con la siguiente va en ámbar.
 */
@Composable
internal fun ProgressDraw(
    fraction: Float,
    fontSize: Int,
    modifier: Modifier = Modifier,
    thumb: Boolean = false,
    fadeFrom: Float? = null,
    bar: BarStyle = Ctos.look.bar,
) {
    val lineHeight = with(androidx.compose.ui.platform.LocalDensity.current) { (fontSize * 1.2f).sp.toDp() }
    val accent = Ctos.Blue
    val accent2 = Ctos.Cyan
    val border = Ctos.Border
    val warning = Ctos.Warning
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier.height(if (bar == BarStyle.WAVE) lineHeight * 1.6f else lineHeight)) {
        val unit = fontSize.sp.toPx()
        when (bar) {
            BarStyle.DASHES -> dashes(f, unit, thumb, fadeFrom, accent, accent2, border, warning)
            BarStyle.LINE -> {
                val th = unit * 0.3f
                val cy = size.height / 2
                drawLine(border, Offset(th / 2, cy), Offset(size.width - th / 2, cy), th, StrokeCap.Round)
                fadeFrom?.let { drawLine(warning.copy(alpha = 0.6f), Offset(size.width * it, cy), Offset(size.width - th / 2, cy), th, StrokeCap.Round) }
                if (f > 0f) drawLine(accent, Offset(th / 2, cy), Offset((size.width * f).coerceAtLeast(th / 2), cy), th, StrokeCap.Round)
                if (thumb) drawCircle(accent, unit * 0.5f, Offset((size.width * f).coerceIn(unit * 0.5f, size.width - unit * 0.5f), cy))
            }
            BarStyle.BLOCKS -> {
                val cells = (size.width / (unit * 0.9f)).toInt().coerceAtLeast(6)
                val cell = size.width / cells
                val h = size.height * 0.62f
                val top = (size.height - h) / 2
                val filled = (f * cells).toInt()
                for (i in 0 until cells) {
                    val o = Offset(i * cell + cell * 0.1f, top)
                    val s = Size(cell * 0.8f, h)
                    when {
                        i < filled -> drawRect(accent, o, s)
                        fadeFrom != null && i >= (fadeFrom * cells).toInt() -> drawRect(warning.copy(alpha = 0.6f), o, s, style = Stroke(1.dp.toPx()))
                        else -> drawRect(border, o, s, style = Stroke(1.dp.toPx()))
                    }
                }
            }
            BarStyle.WAVE -> {
                val cy = size.height / 2
                val path = Path()
                var x = 0f
                val amp = size.height * 0.38f
                while (x <= size.width) {
                    val env = 0.35f + 0.65f * abs(sin(x / size.width * PI.toFloat() * 3f))
                    val y = cy - amp * env * sin(x / unit * 2.1f)
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += 2f
                }
                val stroke = Stroke(unit * 0.16f, cap = StrokeCap.Round)
                drawPath(path, border, style = stroke)
                fadeFrom?.let { clipRect(left = size.width * it) { drawPath(path, warning.copy(alpha = 0.6f), style = stroke) } }
                clipRect(right = size.width * f) { drawPath(path, accent, style = Stroke(unit * 0.2f, cap = StrokeCap.Round)) }
                if (thumb) drawCircle(accent2, unit * 0.42f, Offset((size.width * f).coerceIn(unit * 0.42f, size.width - unit * 0.42f), cy))
            }
        }
    }
}

/** Rayitas ▬▬▬ (el estilo de siempre) con ◆ opcional. */
private fun DrawScope.dashes(
    f: Float,
    unit: Float,
    thumb: Boolean,
    fadeFrom: Float?,
    accent: Color,
    accent2: Color,
    border: Color,
    warning: Color,
) {
    val cells = (size.width / (unit * 0.6f)).toInt().coerceAtLeast(4)
    val cell = size.width / cells
    val dash = cell * 0.82f
    val thickness = unit * 0.28f
    val top = (size.height - thickness) / 2
    val filled = (f * cells).toInt()
    for (i in 0 until cells) {
        drawRect(
            color =
                when {
                    i < filled -> accent
                    fadeFrom != null && i >= (fadeFrom * cells).toInt() -> warning.copy(alpha = 0.7f)
                    else -> border
                },
            topLeft = Offset(i * cell + (cell - dash) / 2, top),
            size = Size(dash, thickness),
        )
    }
    if (thumb) {
        val cx = (f * size.width).coerceIn(cell / 2, size.width - cell / 2)
        val r = unit * 0.4f
        val cy = size.height / 2
        drawPath(
            Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r, cy)
                lineTo(cx, cy + r)
                lineTo(cx - r, cy)
                close()
            },
            color = accent2,
        )
    }
}
