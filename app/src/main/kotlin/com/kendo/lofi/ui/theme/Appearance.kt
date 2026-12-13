package com.kendo.lofi.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject

/** Fondo de la pantalla Sonando. */
enum class NowBackground(
    val id: String,
    val label: String,
) {
    PLAIN("plano", "plano"),
    BLUR("difuminada", "carátula difuminada"),
    TEXTURE("textura", "dibujo del estilo"),
    GRADIENT("degradado", "degradado"),
}

/** Cómo se acomoda Sonando. */
enum class NowLayout(
    val id: String,
    val label: String,
) {
    ART("caratula", "carátula grande"),
    DISC("disco", "disco que gira"),
    FULL("completa", "pantalla completa"),
}

/** Fondo animado del estilo XMB. */
enum class XmbWave(
    val id: String,
    val label: String,
) {
    /** Cinta diagonal de líneas finas con chispitas, como el menú de la PS3. */
    PS3("ps3", "PS3 · cinta y chispas"),

    /** Una ola grande y lisa que parte la pantalla, como la PSP. */
    PSP("psp", "PSP · ola lisa"),
}

/** Barra de progreso. */
enum class BarStyle(
    val id: String,
    val label: String,
) {
    DASHES("rayitas", "rayitas"),
    LINE("linea", "línea"),
    BLOCKS("bloques", "bloques"),
    WAVE("onda", "onda"),
}

/** Claro u oscuro: vale para cualquier color (los colores de cada estilo son la versión oscura). */
enum class Mode(
    val id: String,
    val label: String,
) {
    DARK("oscuro", "oscuro"),
    AMOLED("amoled", "AMOLED"),
    LIGHT("claro", "claro"),

    /** Claro de 7 a 19 h y oscuro de noche. */
    AUTO("auto", "según la hora"),
}

/** Efectos que se pueden sumar (todos apagables). Cada estilo ofrece los suyos ([LofiStyle.effects]). */
enum class Effect(
    val id: String,
    val label: String,
) {
    CRT("crt", "líneas CRT"),
    GLITCH("glitch", "glitch al cambiar"),
    CURSOR("cursor", "cursor ▌ en el título"),
    VISUALIZER("visual", "visualizador"),
}

/**
 * Una apariencia completa. Es lo que se guarda como preset y lo que va en un archivo .lofitema
 * (JSON corto; ver app/src/main/assets/temas/README.md para escribir uno a mano).
 */
data class Appearance(
    val name: String,
    val style: String = "ctos",
    val variant: String = "ctos",
    val mode: Mode = Mode.DARK,
    /** Tu color (el acento); null = el del color elegido. */
    val accent: Color? = null,
    /** Tu segundo acento (ondas de XMB, degradados); null = sale solo del primero. Solo cuenta con [accent]. */
    val accent2: Color? = null,
    val coverAccent: Boolean = false,
    val background: NowBackground = NowBackground.PLAIN,
    val layout: NowLayout = NowLayout.ART,
    val bar: BarStyle = BarStyle.DASHES,
    /** Solo en XMB: qué fondo animado. */
    val waves: XmbWave = XmbWave.PS3,
    val effects: Set<Effect> = emptySet(),
    /** Viene con la app (no se puede borrar). No va en el archivo. */
    val builtIn: Boolean = false,
) {
    fun has(effect: Effect) = effect in effects && effect in Styles.byId(style).effects

    /** ¿Es la misma combinación? (sin contar el nombre) */
    fun sameLook(other: Appearance) = copy(name = "", builtIn = false) == other.copy(name = "", builtIn = false)

    fun toJson(): JSONObject =
        JSONObject().apply {
            put("lofitema", VERSION)
            put("nombre", name)
            put("style", style)
            put("variant", variant)
            put("mode", mode.id)
            accent?.let { put("accent", it.hex()) }
            if (accent != null) accent2?.let { put("accent2", it.hex()) }
            put("coverAccent", coverAccent)
            put("bg", background.id)
            put("layout", layout.id)
            put("bar", bar.id)
            put("ondas", waves.id)
            put("effects", JSONArray(effects.map { it.id }))
        }

    /** El archivo .lofitema, con sangría para que se lea y se edite a mano. */
    fun toFileText(): String = toJson().toString(2)

    companion object {
        const val VERSION = 2
        const val MAX_NAME = 28

        /** Con lo que arranca la app la primera vez. */
        val DEFAULT = Appearance("ctOS clásico", builtIn = true)

        /**
         * Lee un .lofitema. Lo que no se reconoce (un estilo o efecto de una versión más nueva, o los de la
         * versión 1 que ya no están) toma su valor normal en vez de fallar; solo falla si no es JSON o no dice «lofitema».
         */
        fun parse(
            text: String,
            builtIn: Boolean = false,
        ): Result<Appearance> =
            runCatching {
                val o =
                    try {
                        JSONObject(text.trim())
                    } catch (e: Exception) {
                        throw IllegalArgumentException("No es un .lofitema: el texto no está completo o no es JSON.")
                    }
                if (!o.has("lofitema")) throw IllegalArgumentException("Falta \"lofitema\": 2 al inicio del archivo.")
                // Lofi y Escritorio (1.16) ya no están: sus apariencias pasan a ctOS
                val style = Styles.byId(o.optString("style"))
                val rawVariant = o.optString("variant")
                val variant = rawVariant.takeIf { v -> style.choices.any { it.id == v } } ?: style.choices.first().id
                val mode =
                    Mode.entries.firstOrNull { it.id == o.optString("mode") }
                        ?: when {
                            // Versión 1: «auto», o variantes AMOLED y claras sueltas
                            o.optBoolean("auto") -> Mode.AUTO
                            rawVariant == "amoled" -> Mode.AMOLED
                            rawVariant in setOf("claro", "cafe") -> Mode.LIGHT
                            else -> Mode.DARK
                        }
                val accent =
                    color(o.optString("accent"))
                        ?: o.optJSONObject("custom")?.takeIf { it.optBoolean("on") }?.let { color(it.optString("ac")) }
                val effects =
                    o.optJSONArray("effects")?.let { arr ->
                        (0 until arr.length()).mapNotNull { i -> Effect.entries.firstOrNull { it.id == arr.optString(i) } }.toSet()
                    } ?: emptySet()
                Appearance(
                    name = o.optString("nombre").trim().take(MAX_NAME).ifEmpty { "Importado" },
                    style = style.id,
                    variant = variant,
                    mode = mode,
                    accent = accent,
                    accent2 = if (accent != null) color(o.optString("accent2")) else null,
                    coverAccent = o.optBoolean("coverAccent"),
                    background = NowBackground.entries.firstOrNull { it.id == o.optString("bg") } ?: NowBackground.PLAIN,
                    layout = NowLayout.entries.firstOrNull { it.id == o.optString("layout") } ?: NowLayout.ART,
                    bar = BarStyle.entries.firstOrNull { it.id == o.optString("bar") } ?: BarStyle.DASHES,
                    waves = XmbWave.entries.firstOrNull { it.id == o.optString("ondas") } ?: XmbWave.PS3,
                    effects = effects.filterTo(mutableSetOf()) { it in style.effects },
                    builtIn = builtIn,
                )
            }

        private fun color(hex: String): Color? =
            Regex("^#?([0-9a-fA-F]{6})$").find(hex.trim())?.groupValues?.get(1)?.let { Color(0xFF000000 or it.toLong(16)) }
    }
}

fun Color.hex() = "#%06x".format(toArgb() and 0xFFFFFF)
