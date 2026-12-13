package com.kendo.lofi.log

import android.content.Context
import android.os.Build
import android.util.Log
import com.kendo.lofi.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import timber.log.Timber
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Registro de lo que pasa (Ajustes › registro), también en la versión normal: si la música deja de sonar
 * se ve qué pieza falló (youtubei.js, BotGuard, respaldo, reproductor) sin conectar el teléfono a la compu.
 *
 * Guarda avisos y errores de todo, y además el detalle (d/i) de las piezas del audio. Va a un archivo en
 * la carpeta privada de la app (sobrevive a cerrar la app y a un cierre inesperado) y nunca pasa de
 * [MAX_FILE_BYTES]: al llenarse se queda con la mitad más nueva.
 */
object EventLog {
    data class Entry(
        val time: Long,
        val level: Int,
        val tag: String,
        val message: String,
        val stack: String?,
    ) {
        val isProblem get() = level >= Log.WARN

        fun levelLetter() =
            when (level) {
                Log.VERBOSE -> "V"
                Log.DEBUG -> "D"
                Log.INFO -> "I"
                Log.WARN -> "W"
                Log.ERROR -> "E"
                else -> "A"
            }

        fun toLine(): String {
            val head = "${stamp(time)} ${levelLetter()}/$tag: $message"
            return if (stack.isNullOrBlank()) head else "$head\n${stack.prependIndent("    ")}"
        }
    }

    /** Las piezas del audio: de estas se guarda también el detalle, no solo los errores. */
    private val DETAIL_TAGS = setOf("AudioResolver", "PlaybackService", "BotGuardTokenGen", "Crossfader", "Downloads", "NewPipe")
    private const val MAX_ENTRIES = 500
    private const val MAX_FILE_BYTES = 768 * 1024L
    private const val MAX_STACK_LINES = 40
    private const val MAX_MESSAGE_CHARS = 2_000

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    private val writer = Executors.newSingleThreadExecutor { Thread(it, "EventLog").apply { isDaemon = true } }
    private lateinit var file: File

    fun init(context: Context) {
        file = File(context.filesDir, "registro/registro.txt").apply { parentFile?.mkdirs() }
        _entries.value = runCatching { parse(file.readText()) }.getOrDefault(emptyList()).takeLast(MAX_ENTRIES)
        Timber.plant(Tree)
        catchCrashes()
        Timber.tag("Lofi").i("App abierta · %s (%d) · Android %s · %s %s", BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.RELEASE, Build.MANUFACTURER, Build.MODEL)
    }

    fun clear() {
        _entries.value = emptyList()
        writer.execute { runCatching { file.writeText("") } }
    }

    /** Todo el registro como texto, con datos del teléfono arriba: para copiar o compartir. */
    fun export(onlyProblems: Boolean = false): String =
        buildString {
            appendLine("Lofi ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Exportado ${stamp(System.currentTimeMillis())}")
            appendLine()
            entries.value.filter { !onlyProblems || it.isProblem }.forEach { appendLine(it.toLine()) }
        }

    // DebugTree solo para sacar el nombre de la clase como etiqueta cuando el código no la pone (la app no se
    // minimiza, así que el nombre se lee bien); no escribe a logcat porque log() no llama a super
    private object Tree : Timber.DebugTree() {
        override fun isLoggable(
            tag: String?,
            priority: Int,
        ) = priority >= Log.WARN || (priority >= Log.DEBUG && tag in DETAIL_TAGS) || (priority >= Log.INFO && tag == "Lofi")

        override fun log(
            priority: Int,
            tag: String?,
            message: String,
            t: Throwable?,
        ) {
            // Timber ya pegó el stack al mensaje: se separa para mostrarlo plegado
            val stack = t?.let(::shortStack)
            val text =
                (if (t != null) message.substringBefore("\n" + t.javaClass.name).trimEnd().ifEmpty { t.toString() } else message)
                    .replace("\n", " ⏎ ") // una entrada = un renglón en el archivo (el stack va aparte)
                    .take(MAX_MESSAGE_CHARS)
            add(Entry(System.currentTimeMillis(), priority, tag ?: "?", text, stack))
        }
    }

    private fun add(entry: Entry) {
        _entries.update { (it + entry).takeLast(MAX_ENTRIES) }
        if (!::file.isInitialized) return
        writer.execute { append(entry) }
    }

    private fun append(entry: Entry) {
        runCatching {
            file.appendText(entry.toLine() + "\n")
            if (file.length() > MAX_FILE_BYTES) {
                // Se queda con la mitad más nueva, empezando en una entrada completa
                val text = file.readText()
                val cut = text.indexOf("\n", text.length / 2).takeIf { it >= 0 } ?: 0
                file.writeText(parse(text.substring(cut + 1)).joinToString("") { it.toLine() + "\n" })
            }
        }
    }

    /** Un cierre inesperado se guarda antes de que Android cierre la app (y se ve al abrirla otra vez). */
    private fun catchCrashes() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val entry = Entry(System.currentTimeMillis(), Log.ASSERT, "Cierre", "La app se cerró sola (hilo ${thread.name}): $error", shortStack(error))
                _entries.update { (it + entry).takeLast(MAX_ENTRIES) }
                file.appendText(entry.toLine() + "\n") // aquí mismo: el proceso está por morir
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun shortStack(t: Throwable): String {
        val out = StringWriter()
        t.printStackTrace(PrintWriter(out))
        val lines = out.toString().lines().filter { it.isNotBlank() }
        return if (lines.size <= MAX_STACK_LINES) lines.joinToString("\n") else (lines.take(MAX_STACK_LINES) + "… (${lines.size - MAX_STACK_LINES} líneas más)").joinToString("\n")
    }

    private val format = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US) }

    private fun stamp(time: Long) = format.get()!!.format(Date(time))

    private val HEAD = Regex("""^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) ([VDIWEA])/([^:]*): (.*)$""")

    /** Lee el archivo: cada entrada empieza con su fecha; las líneas con sangría son su stack. */
    private fun parse(text: String): List<Entry> {
        val result = mutableListOf<Entry>()
        var current: Entry? = null
        val stack = StringBuilder()

        fun close() {
            current?.let { result += it.copy(stack = stack.toString().trimEnd().ifEmpty { null }) }
            stack.clear()
        }
        text.lineSequence().forEach { line ->
            val match = HEAD.matchEntire(line)
            if (match != null) {
                close()
                val (date, level, tag, message) = match.destructured
                val time = runCatching { format.get()!!.parse(date)!!.time }.getOrDefault(0L)
                current = Entry(time, "VDIWEA".indexOf(level) + Log.VERBOSE, tag, message, null)
            } else if (current != null && line.startsWith("    ")) {
                stack.appendLine(line.removePrefix("    "))
            }
        }
        close()
        return result
    }
}
