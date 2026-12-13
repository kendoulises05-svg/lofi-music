package com.kendo.lofi.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.R
import kotlinx.coroutines.delay
import java.util.Calendar

/** Una paleta de colores: fondo, superficies, texto, dos acentos y bordes finos. */
data class Palette(
    val id: String,
    val name: String,
    val note: String,
    val background: Color,
    val surface: Color,
    val panel: Color,
    val text: Color,
    val textDim: Color,
    val accent: Color,
    val accent2: Color,
    val warning: Color,
    val error: Color,
    val selection: Color,
    val border: Color,
    val phone: Color,
    /** Fondo claro: texto oscuro y barras del sistema con íconos oscuros. */
    val light: Boolean = false,
)

/** Paleta a partir de 4 colores; lo demás (superficies, bordes, texto tenue) sale de mezclarlos. */
fun derivePalette(
    id: String,
    name: String,
    note: String,
    background: Color,
    text: Color,
    accent: Color,
    accent2: Color,
    phone: Color = accent2,
): Palette {
    val light = background.luminance() > 0.5f
    return Palette(
        id, name, note,
        background = background,
        surface = lerp(background, text, 0.05f),
        panel = lerp(background, text, 0.08f),
        text = text,
        textDim = lerp(text, background, 0.38f),
        accent = accent,
        accent2 = accent2,
        warning = if (light) Color(0xFFA8761F) else Color(0xFFE3C16F),
        error = if (light) Color(0xFFC0392B) else Color(0xFFFF6B6B),
        selection = lerp(background, accent, if (light) 0.14f else 0.2f),
        border = lerp(background, text, 0.16f),
        phone = phone,
        light = light,
    )
}

/** Dibujo de fondo de Sonando cuando se elige «dibujo del estilo». */
enum class Texture(
    val label: String,
) {
    GRID("rejilla"),
    WAVES("olas"),
}

/**
 * Un estilo: letras, esquinas, forma de los botones y sus colores. Los colores son la versión oscura;
 * AMOLED y claro salen de ellos ([Mode]), así que todos funcionan en los tres.
 */
class LofiStyle(
    val id: String,
    val name: String,
    val note: String,
    val title: FontFamily,
    val body: FontFamily,
    val mono: FontFamily,
    val radius: Dp,
    /** Etiquetas 「 EN MAYÚSCULAS 」 y esquinas 「 」 sobre las carátulas. */
    val brackets: Boolean,
    val texture: Texture,
    /** Brillo alrededor de títulos y botones (XMB). */
    val glow: Boolean,
    /** Los efectos que tienen sentido en este estilo. */
    val effects: List<Effect>,
    val variants: List<Palette>,
    /** Un color que cambia solo (XMB: el del mes, como la PS3). */
    val automatic: Palette? = null,
    /** El color que lo representa en la tarjeta del estilo. */
    val sample: String = variants.first().id,
) {
    fun variant(id: String): Palette =
        if (automatic != null && id == automatic.id) {
            variants[Calendar.getInstance().get(Calendar.MONTH).coerceIn(variants.indices)]
        } else {
            variants.firstOrNull { it.id == id } ?: automatic?.let { variant(it.id) } ?: variants.first()
        }

    /** Lo que se muestra para elegir: el automático primero. */
    val choices get() = listOfNotNull(automatic) + variants
}

private fun variable(
    res: Int,
    vararg weights: Int,
) = weights.map { w ->
    Font(res, FontWeight(w), FontStyle.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(w)))
}

val JetBrainsMono =
    FontFamily(
        Font(R.font.jetbrainsmono_regular, FontWeight.Normal),
        Font(R.font.jetbrainsmono_medium, FontWeight.Medium),
        Font(R.font.jetbrainsmono_bold, FontWeight.Bold),
    )
val DmSans = FontFamily(variable(R.font.dmsans, 400, 500, 600, 700))
val Rajdhani =
    FontFamily(
        Font(R.font.rajdhani_regular, FontWeight.Normal),
        Font(R.font.rajdhani_semibold, FontWeight.Medium),
        Font(R.font.rajdhani_semibold, FontWeight.SemiBold),
        Font(R.font.rajdhani_bold, FontWeight.Bold),
    )
val ShareTechMono = FontFamily(Font(R.font.sharetechmono, FontWeight.Normal))

/** Paleta oscura a partir de fondo, acento y segundo acento (el texto es casi blanco teñido del fondo). */
private fun dark(
    id: String,
    name: String,
    note: String,
    background: Long,
    accent: Long,
    accent2: Long,
    phone: Color = Color(0xFFE3C16F),
) = derivePalette(id, name, note, Color(background), lerp(Color(0xFFF2F4F7), Color(accent), 0.08f), Color(accent), Color(accent2), phone)

object Styles {
    // Colores de lofi de terminal (musicapp/src/lofi/app.py, CTOS_THEME); Zorro, Grafito y Synthwave son de la 1.4.0
    val CTOS =
        LofiStyle(
            "ctos", "ctOS", "terminal de Watch Dogs",
            title = JetBrainsMono, body = JetBrainsMono, mono = JetBrainsMono,
            radius = 0.dp, brackets = true, texture = Texture.GRID, glow = false,
            effects = listOf(Effect.CURSOR, Effect.CRT, Effect.GLITCH, Effect.VISUALIZER),
            variants =
                listOf(
                    Palette(
                        "ctos", "ctOS", "azul y cian",
                        background = Color(0xFF0A0E12), surface = Color(0xFF0E141A), panel = Color(0xFF111921),
                        text = Color(0xFFD5DEE5), textDim = Color(0xFF8C9AA6), accent = Color(0xFF00B4FF), accent2 = Color(0xFF22D3EE),
                        warning = Color(0xFFE3C16F), error = Color(0xFFFF6B6B), selection = Color(0xFF123A52), border = Color(0xFF2A3A48),
                        phone = Color(0xFFE3C16F),
                    ),
                    dark("dedsec", "DedSec", "verde y magenta", 0xFF07100C, 0xFF2BF5A0, 0xFFFF3D9A),
                    dark("fosforo", "Fósforo", "terminal verde", 0xFF050C06, 0xFF4CFF6A, 0xFFB6FF8A),
                    dark("ambar", "Ámbar", "terminal ámbar", 0xFF0F0A03, 0xFFFFB020, 0xFFFFD98A, phone = Color(0xFF7FD4FF)),
                    Palette(
                        "zorro", "Zorro", "naranja rojizo",
                        background = Color(0xFF120A07), surface = Color(0xFF1A0F0A), panel = Color(0xFF20130C),
                        text = Color(0xFFF3DED0), textDim = Color(0xFFB09585), accent = Color(0xFFFF6A2B), accent2 = Color(0xFFFF9D66),
                        warning = Color(0xFFFFC27A), error = Color(0xFFFF5A6E), selection = Color(0xFF3D1E10), border = Color(0xFF3A2418),
                        phone = Color(0xFFEADBC8),
                    ),
                    dark("carmin", "Carmín", "rojo alerta", 0xFF120608, 0xFFFF3B55, 0xFFFF8A65),
                    Palette(
                        "synthwave", "Synthwave", "magenta y cian neón",
                        background = Color(0xFF0E0814), surface = Color(0xFF140C1C), panel = Color(0xFF1A1024),
                        text = Color(0xFFEDE1F5), textDim = Color(0xFFA38FB5), accent = Color(0xFFFF4FD8), accent2 = Color(0xFF7AE7FF),
                        warning = Color(0xFFFFD166), error = Color(0xFFFF5C7A), selection = Color(0xFF3A1846), border = Color(0xFF33203F),
                        phone = Color(0xFFFFD166),
                    ),
                    dark("lila", "Lila", "violeta suave", 0xFF0C0914, 0xFFB08CFF, 0xFFFF9EDB),
                    dark("hielo", "Hielo", "celeste frío", 0xFF060B12, 0xFF8FD8FF, 0xFFD2F1FF),
                    dark("menta", "Menta", "verde agua", 0xFF06100F, 0xFF3FE0B5, 0xFFA6F4D2),
                    dark("oro", "Oro", "dorado", 0xFF0E0C06, 0xFFE8C55A, 0xFFFFEAA8, phone = Color(0xFF7FD4FF)),
                    Palette(
                        "grafito", "Grafito", "grises y negros",
                        background = Color(0xFF0E0F11), surface = Color(0xFF151618), panel = Color(0xFF1A1B1E),
                        text = Color(0xFFE4E4E6), textDim = Color(0xFF9A9CA1), accent = Color(0xFFD0D4DA), accent2 = Color(0xFF8FA3B8),
                        warning = Color(0xFFD8B26A), error = Color(0xFFE06C6C), selection = Color(0xFF2A2C30), border = Color(0xFF2E3034),
                        phone = Color(0xFFE3C16F),
                    ),
                ),
        )

    // Los 12 colores del XMB de la PS3, uno por mes (enero = plata … diciembre = rojo)
    val XMB =
        LofiStyle(
            "xmb", "XMB", "olas y brillo, como la PS3",
            title = Rajdhani, body = DmSans, mono = ShareTechMono,
            radius = 10.dp, brackets = false, texture = Texture.WAVES, glow = true,
            effects = listOf(Effect.VISUALIZER),
            automatic = dark("mes", "Del mes", "cambia cada mes", 0xFF0B0E1A, 0xFF7FA6FF, 0xFFC0D8FF),
            sample = "septiembre",
            variants =
                listOf(
                    dark("enero", "Plata", "enero", 0xFF111318, 0xFFD4DAE4, 0xFF8FB2DE),
                    dark("febrero", "Oro", "febrero", 0xFF15120A, 0xFFE6C45C, 0xFFFFE39A, phone = Color(0xFF8FB2DE)),
                    dark("marzo", "Lima", "marzo", 0xFF0D1409, 0xFFA6D85C, 0xFFDDF2A0),
                    dark("abril", "Rosa", "abril", 0xFF180B13, 0xFFFF8CC6, 0xFFFFC2E0),
                    dark("mayo", "Verde", "mayo", 0xFF07140E, 0xFF45C98E, 0xFF9BE7C2),
                    dark("junio", "Morado", "junio", 0xFF120A1E, 0xFFB57CFF, 0xFFE0C2FF),
                    dark("julio", "Turquesa", "julio", 0xFF061416, 0xFF3CCFD8, 0xFF9FEFF2),
                    dark("agosto", "Azul", "agosto", 0xFF081226, 0xFF5CA2FF, 0xFFB5D4FF),
                    dark("septiembre", "Índigo Fox", "septiembre", 0xFF08061E, 0xFF9977FF, 0xFFE040A0),
                    dark("octubre", "Naranja", "octubre", 0xFF180E05, 0xFFFF9F45, 0xFFFFD09A, phone = Color(0xFF8FB2DE)),
                    dark("noviembre", "Café", "noviembre", 0xFF140D08, 0xFFD39A6C, 0xFFF0CDAE, phone = Color(0xFF8FB2DE)),
                    dark("diciembre", "Rojo", "diciembre", 0xFF18060A, 0xFFFF4D6A, 0xFFFFA3B2),
                ),
        )
    val all = listOf(CTOS, XMB)

    /** Lofi y Escritorio (1.16) ya no están: lo que no se reconoce pasa a ctOS. */
    fun byId(id: String) = all.firstOrNull { it.id == id } ?: CTOS

    /** Colores para lo del teléfono, aparte del tema ("" = el del tema). */
    val phoneColors =
        listOf(
            "" to "del tema",
            "ambar" to "ámbar",
            "crema" to "crema",
            "cian" to "cian",
            "rosa" to "rosa",
            "naranja" to "naranja",
            "lila" to "lila",
        )

    fun phoneColor(id: String): Color? =
        when (id) {
            "ambar" -> Color(0xFFE3C16F)
            "crema" -> Color(0xFFEADBC8)
            "cian" -> Color(0xFF22D3EE)
            "rosa" -> Color(0xFFFF8FB1)
            "naranja" -> Color(0xFFFF8A3D)
            "lila" -> Color(0xFFB49CFF)
            else -> null
        }
}

/** AMOLED: negro puro detrás; superficies apenas visibles para que no se pierdan los bordes. */
fun Palette.amoled(): Palette =
    copy(
        background = Color.Black,
        surface = lerp(Color.Black, text, 0.04f),
        panel = lerp(Color.Black, text, 0.07f),
        selection = lerp(Color.Black, accent, 0.18f),
        border = lerp(Color.Black, text, 0.15f),
    )

/**
 * Versión clara del mismo color: fondo papel apenas teñido del acento, texto casi negro y los acentos
 * oscurecidos para que se lean (contraste ≥ 4.5 sobre el fondo).
 */
fun Palette.light(): Palette {
    val paper = lerp(Color(0xFFF7F7F5), accent, 0.05f)
    val ink = lerp(Color(0xFF14161A), accent, 0.10f)
    fun deep(color: Color) = readableOn(paper, color)
    val a = deep(accent)
    return derivePalette(id, name, note, paper, ink, a, deep(accent2), deep(phone)).copy(selection = lerp(paper, a, 0.13f))
}

/** Oscurece [color] (mismo tono) hasta que se lea sobre [background] con contraste de al menos 4.5. */
private fun readableOn(
    background: Color,
    color: Color,
): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(color.toArgb(), hsl)
    hsl[1] = hsl[1].coerceAtLeast(0.45f)
    var l = minOf(hsl[2], 0.5f)
    while (l > 0.12f) {
        val candidate = androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], l))
        if (androidx.core.graphics.ColorUtils.calculateContrast(candidate, background.toArgb()) >= 4.5) return Color(candidate)
        l -= 0.03f
    }
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], 0.12f)))
}

/**
 * Tu color: el acento que elegiste y el segundo (el tuyo, o uno a 35° en el círculo de color).
 * Con [tintBackground] (XMB) el fondo también toma tu color, como el tema del mes de la PS3.
 */
fun Palette.withAccent(
    color: Color,
    second: Color? = null,
    tintBackground: Boolean = false,
): Palette {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(color.toArgb(), hsl)
    val two = second ?: Color(androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf((hsl[0] + 35f) % 360f, hsl[1], minOf(hsl[2] + 0.12f, 0.85f))))
    if (tintBackground) {
        val bg = lerp(Color(0xFF06070B), color, 0.13f)
        return derivePalette(id, name, note, bg, lerp(Color(0xFFF2F4F7), color, 0.08f), color, two, phone)
    }
    return copy(accent = color, accent2 = two, selection = lerp(background, color, 0.2f))
}

/**
 * Colores, letras y esquinas de la app. Salen de la apariencia elegida en Ajustes; como se leen de un
 * estado de Compose, al cambiarla todas las pantallas se vuelven a pintar solas.
 */
object Ctos {
    var look by mutableStateOf(Appearance.DEFAULT)
        private set
    private var phoneOverride by mutableStateOf<Color?>(null)

    /** Color fuerte de la carátula que suena (para «color de la carátula»). */
    private var coverTint by mutableStateOf<Color?>(null)
    private var daytime by mutableStateOf(isDaytime())

    fun apply(
        look: Appearance,
        phoneId: String,
    ) {
        this.look = look
        phoneOverride = Styles.phoneColor(phoneId)
    }

    fun setCoverColor(color: Color?) {
        coverTint = color
    }

    /** Se llama cada minuto: con «según la hora» cambia solo a las 7 y a las 19 h. */
    fun tick() {
        daytime = isDaytime()
    }

    private fun isDaytime() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 7..18

    val style get() = Styles.byId(look.style)

    /** La paleta de [look] sin el color de la carátula (para vistas previas de presets). */
    fun paletteOf(
        look: Appearance,
        day: Boolean = daytime,
    ): Palette {
        val style = Styles.byId(look.style)
        var p = style.variant(look.variant)
        look.accent?.let { p = p.withAccent(it, look.accent2, tintBackground = style.texture == Texture.WAVES) }
        return when (look.mode) {
            Mode.DARK -> p
            Mode.AMOLED -> p.amoled()
            Mode.LIGHT -> p.light()
            Mode.AUTO -> if (day) p.light() else p
        }
    }

    /** La paleta que se ve ahora: el color y el modo elegidos, con el acento de la carátula si va. */
    val palette: Palette by derivedStateOf {
        var p = paletteOf(look, daytime)
        val cover = coverTint
        if (look.coverAccent && cover != null) {
            val accent = accentFrom(cover, p.light)
            p = p.copy(accent = accent, selection = lerp(p.background, accent, if (p.light) 0.14f else 0.2f))
        }
        p
    }

    val Background get() = palette.background
    val Surface get() = palette.surface
    val Panel get() = palette.panel
    val Text get() = palette.text
    val TextDim get() = palette.textDim
    val Blue get() = palette.accent
    val Cyan get() = palette.accent2
    val Warning get() = palette.warning
    val Error get() = palette.error
    val Selection get() = palette.selection
    val isLight get() = palette.light

    /** Lo del teléfono (estilo Stellio) va en su propio color; lo de YouTube, en el acento del tema. */
    val Phone get() = phoneOverride?.let { if (palette.light) readableOn(palette.background, it) else it } ?: palette.phone
    val PhoneSelection get() = lerp(palette.background, Phone, 0.14f)
    val Border get() = palette.border

    val radius: Dp get() = style.radius

    /** Esquinas de paneles, botones y carátulas grandes. */
    val shape get() = RoundedCornerShape(radius)

    /** Esquinas de lo chico (carátulas de las listas, etiquetas), para que no queden redondas del todo. */
    val smallShape get() = RoundedCornerShape(radius * 0.45f)

    val TitleFont get() = style.title
    val BodyFont get() = style.body
    val MonoFont get() = style.mono

    /** «「 TELÉFONO 」» en ctOS; «Teléfono» en XMB. */
    fun label(text: String): String =
        if (style.brackets) {
            "「 ${text.uppercase()} 」"
        } else if (text.length <= 3) {
            // Siglas como SD o RED se quedan así
            text
        } else {
            text.lowercase().replaceFirstChar { it.uppercase() }
        }

    val brackets get() = style.brackets

    /** Brillo de los títulos en XMB (null en ctOS y en modo claro, donde se vería sucio). */
    val glow: Shadow? get() = if (style.glow && !palette.light) Shadow(Blue.copy(alpha = 0.7f), Offset.Zero, 22f) else null

    /** Estilo de los títulos grandes (Sonando, encabezados). */
    val titleStyle: TextStyle
        get() = TextStyle(fontFamily = TitleFont, shadow = glow)
}

/** El acento a partir del color de la carátula: con fuerza y claro sobre fondo oscuro (o al revés). */
private fun accentFrom(
    color: Color,
    lightBackground: Boolean,
): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(android.graphics.Color.argb(255, (color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt()), hsl)
    hsl[1] = hsl[1].coerceAtLeast(0.55f)
    hsl[2] = if (lightBackground) 0.40f else 0.66f
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

private fun scheme(p: Palette): ColorScheme {
    val base = if (p.light) lightColorScheme() else darkColorScheme()
    return base.copy(
        primary = p.accent,
        onPrimary = p.background,
        primaryContainer = p.selection,
        onPrimaryContainer = p.text,
        inversePrimary = p.accent2,
        secondary = p.accent2,
        onSecondary = p.background,
        secondaryContainer = p.selection,
        onSecondaryContainer = p.text,
        tertiary = p.accent2,
        onTertiary = p.background,
        tertiaryContainer = p.selection,
        onTertiaryContainer = p.text,
        background = p.background,
        onBackground = p.text,
        surface = p.background,
        onSurface = p.text,
        surfaceVariant = p.panel,
        onSurfaceVariant = p.textDim,
        surfaceTint = p.accent,
        inverseSurface = p.text,
        inverseOnSurface = p.background,
        error = p.error,
        onError = p.background,
        errorContainer = lerp(p.background, p.error, 0.2f),
        onErrorContainer = p.text,
        outline = p.border,
        outlineVariant = lerp(p.background, p.border, 0.6f),
        scrim = Color.Black,
        surfaceBright = lerp(p.panel, p.border, 0.5f),
        surfaceDim = p.background,
        surfaceContainerLowest = lerp(p.background, if (p.light) Color.White else Color.Black, 0.3f),
        surfaceContainerLow = lerp(p.background, p.surface, 0.5f),
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.panel,
        surfaceContainerHighest = lerp(p.panel, p.border, 0.3f),
    )
}

private fun typography(
    title: FontFamily,
    body: FontFamily,
) = Typography().run {
    fun TextStyle.with(family: FontFamily) = copy(fontFamily = family, letterSpacing = 0.sp)
    Typography(
        displayLarge = displayLarge.with(title),
        displayMedium = displayMedium.with(title),
        displaySmall = displaySmall.with(title),
        headlineLarge = headlineLarge.with(title),
        headlineMedium = headlineMedium.with(title),
        headlineSmall = headlineSmall.with(title),
        titleLarge = titleLarge.with(title),
        titleMedium = titleMedium.with(body),
        titleSmall = titleSmall.with(body),
        bodyLarge = bodyLarge.with(body),
        bodyMedium = bodyMedium.with(body),
        bodySmall = bodySmall.with(body),
        labelLarge = labelLarge.with(body),
        labelMedium = labelMedium.with(body),
        labelSmall = labelSmall.with(body),
    )
}

@Composable
fun LofiTheme(content: @Composable () -> Unit) {
    LaunchedEffect(Unit) {
        while (true) {
            Ctos.tick()
            delay(60_000)
        }
    }
    val title = Ctos.TitleFont
    val body = Ctos.BodyFont
    val radius = Ctos.radius
    val type = remember(title, body) { typography(title, body) }
    val shapes =
        remember(radius) {
            Shapes(
                extraSmall = RoundedCornerShape(radius * 0.45f),
                small = RoundedCornerShape(radius * 0.6f),
                medium = RoundedCornerShape(radius),
                large = RoundedCornerShape(radius),
                extraLarge = RoundedCornerShape(radius),
            )
        }
    MaterialTheme(
        colorScheme = scheme(Ctos.palette),
        typography = type,
        shapes = shapes,
        content = content,
    )
}
