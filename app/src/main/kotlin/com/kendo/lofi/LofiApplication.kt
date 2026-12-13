package com.kendo.lofi

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.kendo.lofi.local.LocalArt
import android.content.ComponentCallbacks2
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.data.MyPlaylists
import com.kendo.lofi.data.QueueHistory
import com.kendo.lofi.data.Backup
import com.kendo.lofi.lastfm.LastFm
import com.kendo.lofi.data.DataSaver
import com.kendo.lofi.data.Settings
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.data.Recents
import com.kendo.lofi.block.GenreBlock
import com.kendo.lofi.block.GenreTagChecker
import com.kendo.lofi.playback.PlaybackService
import com.kendo.lofi.potoken.BotGuardTokenGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import timber.log.Timber
import java.util.Locale

class LofiApplication :
    Application(),
    SingletonImageLoader.Factory {
    /** Imágenes: lo de siempre + portadas del teléfono en calidad completa (ver LocalArt). */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader
            .Builder(context)
            .components {
                add(LocalArt.Fetcher.Factory(this@LofiApplication))
                // Videos de YouTube: la miniatura en alta y en cuadro (ver VideoArt)
                add(com.kendo.lofi.ui.VideoArt.Upgrade)
            }
            .build()

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        // Primero que todo: así queda registrado cualquier error al arrancar (Ajustes › registro)
        com.kendo.lofi.log.EventLog.init(this)

        // Español de México, como lofi de terminal
        val locale = Locale.getDefault()
        YouTube.locale =
            YouTubeLocale(
                gl = locale.country.takeIf { it.length == 2 } ?: "MX",
                hl = locale.language.takeIf { it.isNotBlank() } ?: "es",
            )
        AuthStore.init(this)
        Settings.init(this)
        DataSaver.init(this)
        Backup.init(this)
        LastFm.init(this)
        GenreBlock.addBlockedArtists(Settings.blockedArtists.value)
        Recents.init(this)
        QueueHistory.init(this)
        MyPlaylists.init(this)
        Downloads.init(this)
        BotGuardTokenGenerator.initialize(this)
        com.kendo.lofi.playback.EngineHealth.init(this)
        // Prueba diaria de los motores del audio (Ajustes › registro)
        com.kendo.lofi.playback.EngineCheckWorker.schedule(this)
        // La música del teléfono se vuelve a leer sola cuando Android avisa que cambió
        com.kendo.lofi.local.LocalMusic.watch(this)
        scope.launch { GenreTagChecker.warmUp(this@LofiApplication) }
        // Respaldo semanal (si toca); después de que todo lo demás cargó
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { Backup.autoIfDue(this@LofiApplication) }
        // Aviso de versión nueva (como mucho una vez al día; se apaga en Ajustes › actualizaciones)
        com.kendo.lofi.update.UpdateChecker.init(this)
        scope.launch { com.kendo.lofi.update.UpdateChecker.checkIfDue(this@LofiApplication) }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // El WebView de BotGuard pesa ~50 MB; se suelta al salir de la app, salvo si está sonando:
        // ahí la siguiente canción lo necesita y volver a crearlo cada vez la hace tardar
        // (ni si hay descargas: cada canción pide sus tokens)
        val playing = PlaybackService.player?.isPlaying == true
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && !playing && !Downloads.busy) {
            scope.launch { BotGuardTokenGenerator.onAppBackgrounded() }
        }
    }
}
