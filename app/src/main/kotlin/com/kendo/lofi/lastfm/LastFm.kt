package com.kendo.lofi.lastfm

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.kendo.lofi.BuildConfig
import com.kendo.lofi.data.DataSaver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Scrobbling a Last.fm (lienzo fila 14): anota en el perfil del usuario lo que escucha.
 *
 * Conectar: se pide un token, el usuario lo acepta en last.fm (Lofi nunca ve la contraseña) y
 * se cambia por una sesión que no caduca. Cada llamada que escribe va firmada con el secreto
 * de la app (`api_sig`). Lo que no se puede mandar (sin internet, o con datos y "solo wifi")
 * espera en una cola y se manda después, de 50 en 50.
 */
object LastFm {
    private const val API = "https://ws.audioscrobbler.com/2.0/"
    private const val AUTH_PAGE = "https://www.last.fm/api/auth/"
    private const val MAX_PENDING = 2_000
    private const val BATCH = 50

    /** Mínimo para anotar: más de 30 s, y escuchada la mitad o 4 min (regla de Last.fm). */
    const val MIN_TRACK_MS = 30_000L
    const val MAX_NEEDED_MS = 240_000L

    private val apiKey get() = BuildConfig.LASTFM_API_KEY
    private val secret get() = BuildConfig.LASTFM_SECRET
    val available get() = apiKey.isNotBlank() && secret.isNotBlank()

    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendMutex = Mutex()
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    private val mutableUser = MutableStateFlow<String?>(null)

    /** Usuario conectado (null = sin conectar). */
    val user: StateFlow<String?> = mutableUser.asStateFlow()

    private val mutableEnabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = mutableEnabled.asStateFlow()

    private val mutableLove = MutableStateFlow(true)

    /** Al dar ♡ en Lofi, también «me encanta» en Last.fm. */
    val love: StateFlow<Boolean> = mutableLove.asStateFlow()

    private val mutableWifiOnly = MutableStateFlow(true)

    /** Con datos móviles las anotaciones esperan y se mandan con wifi. */
    val wifiOnly: StateFlow<Boolean> = mutableWifiOnly.asStateFlow()

    private val mutableToday = MutableStateFlow(0)

    /** Cuántas se anotaron hoy. */
    val today: StateFlow<Int> = mutableToday.asStateFlow()

    private val mutablePending = MutableStateFlow(0)
    val pending: StateFlow<Int> = mutablePending.asStateFlow()

    private val mutableScrobbled = MutableStateFlow<String?>(null)

    /** mediaId de la canción que ya quedó anotada (para el «✓ last.fm» de Sonando). */
    val scrobbled: StateFlow<String?> = mutableScrobbled.asStateFlow()

    /** Token esperando que el usuario lo acepte en last.fm. */
    private var pendingToken: String? = null

    fun init(context: Context) {
        // Aparte del resto de ajustes: la sesión no entra en el respaldo
        prefs = context.getSharedPreferences("lastfm", Context.MODE_PRIVATE)
        mutableUser.value = prefs.getString("user", null)?.takeIf { prefs.getString("session", null) != null }
        mutableEnabled.value = prefs.getBoolean("enabled", true)
        mutableLove.value = prefs.getBoolean("love", true)
        mutableWifiOnly.value = prefs.getBoolean("wifi_only", true)
        mutablePending.value = pendingList().length()
        mutableToday.value = if (prefs.getString("today_date", null) == LocalDate.now().toString()) prefs.getInt("today", 0) else 0
        // Al volver el wifi (o cualquier red), se manda lo pendiente
        scope.launch { DataSaver.metered.drop(1).collect { flush() } }
        scope.launch { flush() }
    }

    fun toggleEnabled() = save("enabled", mutableEnabled)

    fun toggleLove() = save("love", mutableLove)

    fun toggleWifiOnly() {
        save("wifi_only", mutableWifiOnly)
        scope.launch { flush() }
    }

    private fun save(
        key: String,
        flow: MutableStateFlow<Boolean>,
    ) {
        flow.value = !flow.value
        prefs.edit { putBoolean(key, flow.value) }
    }

    // --- conectar --------------------------------------------------------------------------

    /** Paso 1: pide un token y devuelve la página de last.fm donde el usuario lo acepta. */
    suspend fun startConnect(): Result<String> =
        runCatching {
            val token = call("auth.getToken", emptyMap(), post = false).getString("token")
            pendingToken = token
            "$AUTH_PAGE?api_key=$apiKey&token=$token"
        }

    /** Paso 2 (al volver de last.fm): cambia el token aceptado por una sesión. */
    suspend fun finishConnect(): Result<String> =
        runCatching {
            val token = pendingToken ?: error("Primero toca «conectar»")
            val session = call("auth.getSession", mapOf("token" to token), post = false).getJSONObject("session")
            val name = session.getString("name")
            prefs.edit {
                putString("session", session.getString("key"))
                putString("user", name)
            }
            pendingToken = null
            mutableUser.value = name
            scope.launch { flush() }
            name
        }

    val waitingForApproval get() = pendingToken != null

    fun disconnect() {
        prefs.edit {
            remove("session")
            remove("user")
        }
        mutableUser.value = null
        pendingToken = null
    }

    // --- anotar -----------------------------------------------------------------------------

    data class Track(
        val artist: String,
        val title: String,
        val album: String?,
        val durationSec: Int?,
    )

    /** «Sonando ahora» en el perfil (no cuenta como escucha). */
    fun nowPlaying(track: Track) {
        if (!canSend()) return
        scope.launch {
            runCatching { call("track.updateNowPlaying", track.params(), post = true, signedWithSession = true) }
                .onFailure { Timber.d("Last.fm sonando ahora: %s", it.message) }
        }
    }

    /** Anota una escucha (empezó en [startedAt], segundos Unix); si no se puede mandar ya, espera en la cola. */
    fun scrobble(
        mediaId: String,
        track: Track,
        startedAt: Long,
    ) {
        if (mutableUser.value == null || !mutableEnabled.value || track.artist.isBlank() || track.title.isBlank()) return
        mutableScrobbled.value = mediaId
        synchronized(this) {
            val list = pendingList()
            list.put(
                JSONObject()
                    .put("artist", track.artist)
                    .put("track", track.title)
                    .put("album", track.album.orEmpty())
                    .put("duration", track.durationSec ?: 0)
                    .put("ts", startedAt),
            )
            // Si se junta muchísimo sin red, se quedan las más recientes
            while (list.length() > MAX_PENDING) list.remove(0)
            savePending(list)
        }
        scope.launch { flush() }
    }

    /** Manda lo pendiente (de 50 en 50) si hay sesión y red permitida. */
    suspend fun flush() {
        if (!canSend()) return
        sendMutex.withLock {
            while (true) {
                val batch = synchronized(this) { pendingList() }
                if (batch.length() == 0) return
                val count = minOf(BATCH, batch.length())
                val params = mutableMapOf<String, String>()
                for (i in 0 until count) {
                    val o = batch.getJSONObject(i)
                    params["artist[$i]"] = o.getString("artist")
                    params["track[$i]"] = o.getString("track")
                    params["timestamp[$i]"] = o.getLong("ts").toString()
                    o.optString("album").takeIf(String::isNotBlank)?.let { params["album[$i]"] = it }
                    o.optInt("duration").takeIf { it > 0 }?.let { params["duration[$i]"] = it.toString() }
                }
                val result = runCatching { call("track.scrobble", params, post = true, signedWithSession = true) }
                result.onFailure {
                    Timber.w("Last.fm no recibió %d anotaciones: %s", count, it.message)
                    // Sesión revocada desde last.fm: hay que conectar otra vez
                    if (it is LastFmError && it.code == 9) disconnect()
                    return
                }
                synchronized(this) {
                    val list = pendingList()
                    val rest = JSONArray()
                    for (i in count until list.length()) rest.put(list.get(i))
                    savePending(rest)
                }
                addToday(count)
            }
        }
    }

    /** ♥ / quitar ♥ en Last.fm (si está conectado y la opción está activa). */
    fun setLoved(
        artist: String,
        title: String,
        loved: Boolean,
    ) {
        if (!mutableLove.value || !canSend() || artist.isBlank() || title.isBlank()) return
        scope.launch {
            runCatching { call(if (loved) "track.love" else "track.unlove", mapOf("artist" to artist, "track" to title), post = true, signedWithSession = true) }
                .onFailure { Timber.d("Last.fm ♥: %s", it.message) }
        }
    }

    private fun canSend(): Boolean {
        if (!available || mutableUser.value == null || !mutableEnabled.value) return false
        return !(mutableWifiOnly.value && DataSaver.metered.value)
    }

    private fun addToday(count: Int) {
        val now = LocalDate.now().toString()
        val base = if (prefs.getString("today_date", null) == now) prefs.getInt("today", 0) else 0
        prefs.edit {
            putString("today_date", now)
            putInt("today", base + count)
        }
        mutableToday.value = base + count
    }

    private fun pendingList() = runCatching { JSONArray(prefs.getString("pending", "[]")) }.getOrDefault(JSONArray())

    private fun savePending(list: JSONArray) {
        prefs.edit { putString("pending", list.toString()) }
        mutablePending.value = list.length()
    }

    private fun Track.params() =
        buildMap {
            put("artist", artist)
            put("track", title)
            album?.takeIf(String::isNotBlank)?.let { put("album", it) }
            durationSec?.takeIf { it > 0 }?.let { put("duration", it.toString()) }
        }

    // --- API --------------------------------------------------------------------------------

    class LastFmError(
        val code: Int,
        message: String,
    ) : Exception(message)

    /**
     * Llama a la API firmando con el secreto: `api_sig` = md5 de los parámetros ordenados
     * (nombre+valor, sin `format`) + secreto.
     */
    private fun call(
        method: String,
        extra: Map<String, String>,
        post: Boolean,
        signedWithSession: Boolean = false,
    ): JSONObject {
        val params = sortedMapOf("method" to method, "api_key" to apiKey)
        params.putAll(extra)
        if (signedWithSession) params["sk"] = prefs.getString("session", null) ?: throw LastFmError(9, "Sin sesión")
        val signature = md5(params.entries.joinToString("") { it.key + it.value } + secret)
        val all = params + mapOf("api_sig" to signature, "format" to "json")
        val request =
            if (post) {
                Request.Builder().url(API).post(FormBody.Builder().apply { all.forEach { (k, v) -> add(k, v) } }.build()).build()
            } else {
                val url = okhttp3.HttpUrl.Builder().scheme("https").host("ws.audioscrobbler.com").addPathSegment("2.0").addPathSegment("").apply {
                    all.forEach { (k, v) -> addQueryParameter(k, v) }
                }.build()
                Request.Builder().url(url).build()
            }
        val body = http.newCall(request).execute().use { it.body.string() }
        val json = JSONObject(body)
        if (json.has("error")) throw LastFmError(json.getInt("error"), json.optString("message"))
        return json
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
