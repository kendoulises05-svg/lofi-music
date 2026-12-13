package com.kendo.lofi.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Una línea de letra; [seconds] es null si la letra no está sincronizada. */
data class LyricLine(
    val seconds: Double?,
    val text: String,
)

/** Letras sincronizadas de LRCLIB (gratis, sin cuenta), con caché en el teléfono, como lyrics.py. */
object Lyrics {
    private const val API = "https://lrclib.net/api"
    private const val USER_AGENT = "lofi-android/0.1 (reproductor personal)"
    private val lrcLine = Regex("""\[(\d+):(\d+(?:\.\d+)?)\](.*)""")

    /** La letra, o vacía si no hay. null si no se pudo consultar (sin red): se reintenta después. */
    suspend fun fetch(
        context: Context,
        artist: String,
        title: String,
        durationSeconds: Int?,
    ): List<LyricLine>? =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "lyrics").apply { mkdirs() }
            val cached = File(dir, key(artist, title) + ".json")
            if (cached.isFile) runCatching { return@withContext decode(JSONArray(cached.readText())) }
            val data =
                try {
                    val params = buildString {
                        append("artist_name=").append(enc(artist)).append("&track_name=").append(enc(title))
                        durationSeconds?.takeIf { it > 0 }?.let { append("&duration=").append(it) }
                    }
                    get("$API/get?$params")?.let(::JSONObject)
                        ?: run {
                            // Búsqueda libre: tolera títulos con extras
                            val results = JSONArray(get("$API/search?q=${enc("$artist $title".trim())}") ?: return@withContext null)
                            val all = List(results.length()) { results.getJSONObject(it) }
                            all.firstOrNull { it.optString("syncedLyrics").isNotBlank() } ?: all.firstOrNull()
                        }
                } catch (_: Exception) {
                    return@withContext null
                }
            val lines = data?.let(::parse).orEmpty()
            runCatching { cached.writeText(encode(lines).toString()) }
            lines
        }

    /** Índice de la línea que suena en [positionSeconds], o null si no hay sincronía. */
    fun currentLine(
        lines: List<LyricLine>,
        positionSeconds: Double,
    ): Int? {
        if (lines.isEmpty() || lines.first().seconds == null) return null
        var index: Int? = null
        for ((i, line) in lines.withIndex()) {
            val t = line.seconds ?: break
            if (t <= positionSeconds + 0.3) index = i else break
        }
        return index
    }

    private fun parse(data: JSONObject): List<LyricLine> {
        val synced =
            data.optString("syncedLyrics").lines().mapNotNull { raw ->
                lrcLine.matchEntire(raw.trim())?.destructured?.let { (m, s, text) -> LyricLine(m.toInt() * 60 + s.toDouble(), text.trim()) }
            }
        if (synced.isNotEmpty()) return synced
        return data.optString("plainLyrics").lines().map { LyricLine(null, it) }.dropLastWhile { it.text.isBlank() }
    }

    /** 200 → cuerpo; 404 → null (no hay); otro error → excepción (no se guarda "sin letra"). */
    private fun get(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        return try {
            when (connection.responseCode) {
                200 -> connection.inputStream.bufferedReader().readText()
                404 -> null
                else -> throw java.io.IOException("LRCLIB ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun enc(text: String) = URLEncoder.encode(text, "UTF-8")

    private fun key(
        artist: String,
        title: String,
    ) = MessageDigest
        .getInstance("SHA-1")
        .digest("$artist\u001f$title".lowercase().toByteArray())
        .joinToString("") { "%02x".format(it) }
        .take(16)

    private fun encode(lines: List<LyricLine>) = JSONArray(lines.map { JSONArray().put(it.seconds ?: JSONObject.NULL).put(it.text) })

    private fun decode(array: JSONArray) =
        List(array.length()) { i ->
            array.getJSONArray(i).let { LyricLine(if (it.isNull(0)) null else it.getDouble(0), it.getString(1)) }
        }
}
