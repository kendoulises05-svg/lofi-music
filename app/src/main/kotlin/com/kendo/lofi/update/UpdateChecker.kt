package com.kendo.lofi.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import com.kendo.lofi.BuildConfig
import com.kendo.lofi.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Aviso de versión nueva: lee el release más nuevo del repo público de APK (el código es privado) como mucho una
 * vez al día y, si es más nuevo que esta versión, avisa con una notificación. El APK se baja con el navegador y el
 * usuario lo instala a mano. Se apaga en Ajustes › actualizaciones.
 */
object UpdateChecker {
    const val REPO = ReleaseUrls.OWNER_REPO
    private const val TAG = "Update"
    private const val DAY_MS = 24 * 60 * 60_000L
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 4108

    data class Release(
        val versionName: String,
        val apkUrl: String?,
        val pageUrl: String,
        val notes: String,
    ) {
        val isNewer get() = compareVersions(versionName, BuildConfig.VERSION_NAME) > 0
    }

    private lateinit var prefs: SharedPreferences
    private val mutableEnabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = mutableEnabled.asStateFlow()
    private val mutableLatest = MutableStateFlow<Release?>(null)
    val latest: StateFlow<Release?> = mutableLatest.asStateFlow()
    private val mutableLastCheck = MutableStateFlow(0L)
    val lastCheck: StateFlow<Long> = mutableLastCheck.asStateFlow()

    private val client by lazy { OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build() }

    fun init(context: Context) {
        prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
        mutableEnabled.value = prefs.getBoolean("enabled", true)
        mutableLastCheck.value = prefs.getLong("lastCheck", 0L)
        mutableLatest.value = prefs.getString("latest", null)?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }
    }

    fun setEnabled(on: Boolean) {
        mutableEnabled.value = on
        prefs.edit().putBoolean("enabled", on).apply()
    }

    /** Al abrir la app: revisa si está encendido y ya pasó un día desde la última vez. */
    suspend fun checkIfDue(context: Context) {
        if (!enabled.value || System.currentTimeMillis() - lastCheck.value < DAY_MS) return
        runCatching { check(context, notify = true) }
    }

    /** Pide el release más nuevo; null si el repo aún no tiene releases. */
    suspend fun check(
        context: Context,
        notify: Boolean,
    ): Release? {
        val release =
            withContext(Dispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url("https://api.github.com/repos/$REPO/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "LofiMusic/${BuildConfig.VERSION_NAME}")
                        .build()
                client.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 -> null
                        !response.isSuccessful -> throw IOException("GitHub respondió ${response.code}")
                        else -> parse(JSONObject(response.body.string()))
                    }
                }
            }
        val now = System.currentTimeMillis()
        mutableLastCheck.value = now
        mutableLatest.value = release
        prefs.edit().putLong("lastCheck", now).putString("latest", release?.let(::toJson)).apply()
        Timber.tag(TAG).i("Última versión publicada: %s (esta: %s)", release?.versionName ?: "ninguna", BuildConfig.VERSION_NAME)
        if (notify && release != null && release.isNewer && prefs.getString("notified", null) != release.versionName) {
            notifyNew(context, release)
            prefs.edit().putString("notified", release.versionName).apply()
        }
        return release
    }

    /** Enlace que se abre: el APK del repo de versiones o, si no hay, la página del release (ya filtrados en [parse]). */
    private fun Release.target(): String? = apkUrl ?: pageUrl.takeIf { it.isNotEmpty() }

    /** Abre el APK (o la página del release) en el navegador; Android pregunta si instalarlo. */
    fun download(
        context: Context,
        release: Release,
    ) {
        val target = release.target() ?: return Unit.also { Timber.tag(TAG).w("El release %s no trae un enlace permitido", release.versionName) }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { Timber.tag(TAG).w("No se pudo abrir la descarga: %s", it.message) }
    }

    private fun notifyNew(
        context: Context,
        release: Release,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Versiones nuevas", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val target = release.target() ?: return
        val open =
            PendingIntent.getActivity(
                context,
                1,
                Intent(Intent.ACTION_VIEW, Uri.parse(target)),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            android.app.Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle("Lofi ${release.versionName} disponible")
                .setContentText("Tienes la ${BuildConfig.VERSION_NAME}. Toca para descargar el APK.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    /** Lee el release (de GitHub o de lo guardado) y descarta cualquier enlace que no sea del repo de versiones. */
    private fun parse(o: JSONObject): Release {
        val apkCandidates =
            o.optJSONArray("assets")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it).optString("browser_download_url") }
            } ?: listOf(o.optString("apkUrl"))
        val apk = apkCandidates.firstNotNullOfOrNull(ReleaseUrls::safeApkUrl)
        apkCandidates.filter { it.isNotEmpty() && it.endsWith(".apk", ignoreCase = true) && ReleaseUrls.safeApkUrl(it) == null }.forEach {
            Timber.tag(TAG).w("Enlace de descarga descartado (no es del repo de versiones): %s", it.take(200))
        }
        val rawPage = o.optString("html_url").ifEmpty { o.optString("pageUrl") }
        val page = ReleaseUrls.safePageUrl(rawPage)
        if (page == null && rawPage.isNotEmpty()) Timber.tag(TAG).w("Página del release descartada: %s", rawPage.take(200))
        return Release(
            versionName = o.optString("tag_name").removePrefix("v").ifEmpty { o.optString("versionName") },
            apkUrl = apk,
            pageUrl = page.orEmpty(),
            notes = o.optString("body").ifEmpty { o.optString("notes") },
        )
    }

    private fun toJson(r: Release) =
        JSONObject()
            .put("versionName", r.versionName)
            .put("apkUrl", r.apkUrl ?: "")
            .put("pageUrl", r.pageUrl)
            .put("notes", r.notes)
            .toString()

    /** Compara «2.10.0» con «2.9.1» por números. */
    fun compareVersions(
        a: String,
        b: String,
    ): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }
}
