package com.kendo.lofi.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.edit
import com.kendo.lofi.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Respaldo (Ajustes › respaldo, lienzo fila 13 opción A): un .zip con los datos de Lofi.
 * Restaurar **combina**: agrega lo que falta y no borra nada de lo que ya hay.
 * La sesión de YouTube (cookies) nunca entra en el respaldo.
 */
object Backup {
    /** Lo que puede ir en el respaldo: archivos de la app y grupos de ajustes (SharedPreferences). */
    enum class Item(
        val label: String,
        val detail: String,
        val files: List<String> = emptyList(),
        val prefs: List<String> = emptyList(),
        val default: Boolean = true,
    ) {
        PLAYLISTS("Mis playlists", "las tuyas, con RED y teléfono", files = listOf("my_playlists.json")),
        HISTORY("Historial de escucha", "Estadísticas y Descubrir", files = listOf("history.jsonl"), prefs = listOf("discover")),
        QUEUES("Historial de Sonando", "las colas que sonaron", prefs = listOf("queue_history")),
        SETTINGS("Ajustes", "apariencia y tus presets, transición, carpetas, artistas bloqueados, moods ocultos", prefs = listOf("settings", "data_saver")),
        RECENTS("Búsquedas recientes", "y canciones recientes", prefs = listOf("recents")),
        GENRES("Géneros de Last.fm", "caché de etiquetas: evita volver a preguntarlas", files = listOf("lofi_artist_genres.json", "lofi_track_tags.json"), default = false),
        DOWNLOADS("Lista de descargas", "cuáles ya bajaste (los audios no van)", files = listOf("downloads.json"), default = false),
    }

    private const val MANIFEST = "lofi-respaldo.json"
    private const val AUTO_DIR = "Lofi/respaldos"
    private const val KEEP_AUTO = 4
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    private lateinit var prefs: SharedPreferences
    private val mutableItems = MutableStateFlow(Item.entries.filter { it.default }.toSet())

    /** Qué se incluye al guardar. */
    val items: StateFlow<Set<Item>> = mutableItems.asStateFlow()

    private val mutableAuto = MutableStateFlow(true)

    /** Respaldo automático cada semana (Descargas/Lofi/respaldos, en la SD si está). */
    val auto: StateFlow<Boolean> = mutableAuto.asStateFlow()

    private val mutableLast = MutableStateFlow<String?>(null)

    /** "14 nov · lofi-respaldo-2026-11-14.zip · 182 KB" del último respaldo. */
    val last: StateFlow<String?> = mutableLast.asStateFlow()

    fun init(context: Context) {
        // Sus propios ajustes van aparte: no entran en el respaldo ni se combinan
        prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
        mutableAuto.value = prefs.getBoolean("auto", true)
        mutableLast.value = prefs.getString("last", null)
        prefs.getStringSet("items", null)?.let { names -> mutableItems.value = Item.entries.filter { it.name in names }.toSet() }
    }

    fun toggle(item: Item) {
        mutableItems.value = if (item in mutableItems.value) mutableItems.value - item else mutableItems.value + item
        prefs.edit { putStringSet("items", mutableItems.value.map { it.name }.toSet()) }
    }

    fun toggleAuto() {
        mutableAuto.value = !mutableAuto.value
        prefs.edit { putBoolean("auto", mutableAuto.value) }
    }

    fun suggestedName() = "lofi-respaldo-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip"

    /** Guarda el respaldo en [uri] (elegido con el selector de Android). Devuelve el tamaño en bytes. */
    fun export(
        context: Context,
        uri: Uri,
    ): Long {
        val bytes = context.contentResolver.openOutputStream(uri)?.use { write(context, it, mutableItems.value) } ?: error("No se pudo escribir el archivo")
        remember(uri.lastPathSegment?.substringAfterLast('/') ?: suggestedName(), bytes)
        return bytes
    }

    private fun write(
        context: Context,
        out: OutputStream,
        items: Set<Item>,
    ): Long {
        val counter = CountingStream(out)
        ZipOutputStream(counter).use { zip ->
            val manifest =
                JSONObject()
                    .put("app", "lofi")
                    .put("version", BuildConfig.VERSION_NAME)
                    .put("date", System.currentTimeMillis())
                    .put("items", JSONArray(items.map { it.name }))
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(manifest.toString(2).toByteArray())
            items.forEach { item ->
                item.files.forEach { name ->
                    val file = File(context.filesDir, name)
                    if (!file.exists()) return@forEach
                    zip.putNextEntry(ZipEntry("files/$name"))
                    file.inputStream().use { it.copyTo(zip) }
                }
                item.prefs.forEach { name ->
                    zip.putNextEntry(ZipEntry("prefs/$name.json"))
                    zip.write(prefsToJson(context.getSharedPreferences(name, Context.MODE_PRIVATE)).toString().toByteArray())
                }
            }
        }
        return counter.count
    }

    /** Lo que trae un respaldo (para mostrarlo antes de restaurar). */
    data class Contents(
        val date: Long,
        val version: String,
        val items: List<Item>,
    )

    fun inspect(
        context: Context,
        uri: Uri,
    ): Contents {
        val entries = read(context, uri)
        val manifest = JSONObject(String(entries[MANIFEST] ?: error("No es un respaldo de Lofi")))
        val names = manifest.optJSONArray("items") ?: JSONArray()
        return Contents(
            manifest.optLong("date"),
            manifest.optString("version"),
            List(names.length()) { names.getString(it) }.mapNotNull { n -> Item.entries.firstOrNull { it.name == n } },
        )
    }

    /** Restaura combinando: agrega lo que falta, no borra nada. Después hay que reiniciar la app. */
    fun restore(
        context: Context,
        uri: Uri,
    ) {
        val entries = read(context, uri)
        entries.forEach { (path, bytes) ->
            when {
                path.startsWith("files/") -> mergeFile(File(context.filesDir, path.removePrefix("files/").substringAfterLast('/')), String(bytes))
                path.startsWith("prefs/") -> {
                    val name = path.removePrefix("prefs/").removeSuffix(".json")
                    if (name in Item.entries.flatMap { it.prefs }) mergePrefs(context.getSharedPreferences(name, Context.MODE_PRIVATE), JSONObject(String(bytes)))
                }
            }
        }
    }

    private fun read(
        context: Context,
        uri: Uri,
    ): Map<String, ByteArray> =
        context.contentResolver.openInputStream(uri)?.use { input -> unzip(input) } ?: error("No se pudo abrir el archivo")

    private fun unzip(input: InputStream): Map<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(input).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entry ->
                // Solo lo que Lofi sabe leer (nada de rutas raras)
                if (!entry.isDirectory && (entry.name == MANIFEST || entry.name.matches(Regex("""(files|prefs)/[\w.-]+""")))) {
                    entries[entry.name] = zip.readBytes()
                }
            }
        }
        return entries
    }

    // --- combinar ------------------------------------------------------------------------

    private fun mergeFile(
        file: File,
        incoming: String,
    ) {
        if (file.name !in Item.entries.flatMap { it.files }) return
        if (!file.exists()) return file.writeText(incoming)
        val current = file.readText()
        val merged =
            when {
                // Historial: una escucha por línea; se agregan las que no están
                file.name.endsWith(".jsonl") -> {
                    val have = current.lines().filter(String::isNotBlank).toMutableSet()
                    val extra = incoming.lines().filter { it.isNotBlank() && have.add(it) }
                    if (extra.isEmpty()) return
                    (current.trimEnd('\n') + "\n" + extra.joinToString("\n") + "\n").trimStart('\n')
                }
                current.trimStart().startsWith("[") -> mergeArrays(JSONArray(current), JSONArray(incoming)).toString()
                else -> mergeObjects(JSONObject(current), JSONObject(incoming)).toString()
            }
        file.writeText(merged)
    }

    /** Listas con "id" (playlists, descargas): se agregan las que faltan; una playlist que ya está suma sus canciones nuevas. */
    private fun mergeArrays(
        current: JSONArray,
        incoming: JSONArray,
    ): JSONArray {
        val byId = (0 until current.length()).mapNotNull { current.optJSONObject(it) }.associateBy { it.optString("id") }
        val plain = (0 until current.length()).map { current.get(it).toString() }.toMutableSet()
        for (i in 0 until incoming.length()) {
            val item = incoming.get(i)
            if (item !is JSONObject || item.optString("id").isEmpty()) {
                if (plain.add(item.toString())) current.put(item)
                continue
            }
            val existing = byId[item.optString("id")]
            if (existing == null) {
                current.put(item)
                continue
            }
            val songs = existing.optJSONArray("songs") ?: continue
            val extra = item.optJSONArray("songs") ?: continue
            val ids = (0 until songs.length()).map { songs.optJSONObject(it)?.optString("id") }.toMutableSet()
            for (j in 0 until extra.length()) extra.optJSONObject(j)?.takeIf { ids.add(it.optString("id")) }?.let(songs::put)
        }
        return current
    }

    private fun mergeObjects(
        current: JSONObject,
        incoming: JSONObject,
    ): JSONObject {
        incoming.keys().forEach { key -> if (!current.has(key)) current.put(key, incoming.get(key)) }
        return current
    }

    /** Ajustes: los conjuntos (artistas bloqueados, moods ocultos…) y listas se suman; lo demás solo si no estaba. */
    private fun mergePrefs(
        prefs: SharedPreferences,
        incoming: JSONObject,
    ) {
        val current = prefs.all
        prefs.edit {
            incoming.keys().forEach { key ->
                val entry = incoming.getJSONObject(key)
                val have = current[key]
                when (entry.getString("t")) {
                    "set" -> {
                        val values = entry.getJSONArray("v").let { a -> List(a.length()) { a.getString(it) } }
                        @Suppress("UNCHECKED_CAST")
                        putStringSet(key, ((have as? Set<String>).orEmpty() + values).toSet())
                    }
                    "s" -> {
                        val value = entry.getString("v")
                        when {
                            have == null -> putString(key, value)
                            have is String && have.trimStart().startsWith("[") && value.trimStart().startsWith("[") ->
                                runCatching { putString(key, mergeArrays(JSONArray(have), JSONArray(value)).toString()) }
                        }
                    }
                    "b" -> if (have == null) putBoolean(key, entry.getBoolean("v"))
                    "i" -> if (have == null) putInt(key, entry.getInt("v"))
                    "l" -> if (have == null) putLong(key, entry.getLong("v"))
                    "f" -> if (have == null) putFloat(key, entry.getDouble("v").toFloat())
                }
            }
        }
    }

    private fun prefsToJson(prefs: SharedPreferences): JSONObject {
        val json = JSONObject()
        prefs.all.forEach { (key, value) ->
            val entry =
                when (value) {
                    is String -> JSONObject().put("t", "s").put("v", value)
                    is Boolean -> JSONObject().put("t", "b").put("v", value)
                    is Int -> JSONObject().put("t", "i").put("v", value)
                    is Long -> JSONObject().put("t", "l").put("v", value)
                    is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                    is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(value.map { it.toString() }))
                    else -> null
                }
            entry?.let { json.put(key, it) }
        }
        return json
    }

    // --- automático ----------------------------------------------------------------------

    /**
     * Al abrir la app: si pasó una semana, un respaldo en Descargas/Lofi/respaldos (en la SD si
     * está puesta) y se quedan solo los últimos 4.
     */
    fun autoIfDue(context: Context) {
        if (!mutableAuto.value || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (System.currentTimeMillis() - prefs.getLong("auto_at", 0L) < WEEK_MS) return
        runCatching {
            val resolver = context.contentResolver
            val volume = MediaStore.getExternalVolumeNames(context).firstOrNull { it != MediaStore.VOLUME_EXTERNAL_PRIMARY } ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
            val collection = MediaStore.Downloads.getContentUri(volume)
            val name = suggestedName()
            val values =
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$AUTO_DIR")
                }
            val uri = resolver.insert(collection, values) ?: error("MediaStore no creó el archivo")
            val bytes = resolver.openOutputStream(uri)!!.use { write(context, it, mutableItems.value) }
            prefs.edit { putLong("auto_at", System.currentTimeMillis()) }
            remember("$name · automático", bytes)
            pruneAuto(context, collection)
            Timber.i("Respaldo automático: %s (%d bytes)", name, bytes)
        }.onFailure { Timber.w(it, "No se pudo hacer el respaldo automático") }
    }

    /** Deja solo los últimos [KEEP_AUTO] respaldos automáticos (los que hizo Lofi). */
    private fun pruneAuto(
        context: Context,
        collection: Uri,
    ) {
        val resolver = context.contentResolver
        val ids = mutableListOf<Long>()
        resolver
            .query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE 'lofi-respaldo-%'",
                arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$AUTO_DIR%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC",
            )?.use { cursor -> while (cursor.moveToNext()) ids += cursor.getLong(0) }
        ids.drop(KEEP_AUTO).forEach { id -> runCatching { resolver.delete(ContentUris.withAppendedId(collection, id), null, null) } }
    }

    private fun remember(
        name: String,
        bytes: Long,
    ) {
        val text = "${SimpleDateFormat("d MMM", Locale.forLanguageTag("es-MX")).format(Date())} · $name · ${(bytes / 1024).coerceAtLeast(1)} KB"
        mutableLast.value = text
        prefs.edit { putString("last", text) }
    }

    private class CountingStream(
        private val out: OutputStream,
    ) : OutputStream() {
        var count = 0L

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(
            b: ByteArray,
            off: Int,
            len: Int,
        ) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()

        override fun close() = out.close()
    }
}
