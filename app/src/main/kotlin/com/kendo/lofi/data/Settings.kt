package com.kendo.lofi.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.media3.common.Player
import com.kendo.lofi.ui.theme.Appearance
import com.kendo.lofi.ui.theme.Ctos
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Ajustes que se recuerdan entre sesiones (PAREJO, MINI, pestañas, letra, carpetas, artistas bloqueados…). */
object Settings {
    private lateinit var prefs: SharedPreferences
    private lateinit var appContext: Context
    private val mutableEven = MutableStateFlow(false)
    val even: StateFlow<Boolean> = mutableEven.asStateFlow()

    private val mutableShowLyrics = MutableStateFlow(false)

    /** Letra en lugar de la carátula en la pantalla Sonando (si no, ni se busca). */
    val showLyrics: StateFlow<Boolean> = mutableShowLyrics.asStateFlow()

    private val mutableMusicFolders = MutableStateFlow<List<String>>(emptyList())

    /** Carpetas elegidas con el selector del sistema (URIs de árbol, p. ej. de la tarjeta SD). */
    val musicFolders: StateFlow<List<String>> = mutableMusicFolders.asStateFlow()

    private val mutableShowTabs = MutableStateFlow(true)

    /** Pestañas abajo (inicio · buscar · cola · stats); el cajón ≡ siempre está. */
    val showTabs: StateFlow<Boolean> = mutableShowTabs.asStateFlow()

    private val mutableShowHints = MutableStateFlow(true)

    /** Pistas de gestos al pie de las listas («doble toque ▶ · mantener ⋯»). */
    val showHints: StateFlow<Boolean> = mutableShowHints.asStateFlow()

    private val mutableDownloadNotice = MutableStateFlow(true)

    /** El aviso chico de abajo al descargar (ruta, barra, cambiar, deshacer). */
    val downloadNotice: StateFlow<Boolean> = mutableDownloadNotice.asStateFlow()

    private val mutableTapToPlay = MutableStateFlow(true)

    /** Un toque en una canción la reproduce (como Stellio); apagado = toque elige y doble toque ▶. */
    val tapToPlay: StateFlow<Boolean> = mutableTapToPlay.asStateFlow()

    private val mutableStartOnPhone = MutableStateFlow(true)

    /** Pantalla de inicio: TELÉFONO (la música guardada) o RED (YouTube). Atrás regresa a ella. */
    val startOnPhone: StateFlow<Boolean> = mutableStartOnPhone.asStateFlow()

    private val mutableAutoMini = MutableStateFlow(false)

    /** MINI: ventana flotante al salir de la app mientras suena algo. */
    val autoMini: StateFlow<Boolean> = mutableAutoMini.asStateFlow()

    private val mutableBlockedArtists = MutableStateFlow<List<String>>(emptyList())

    /** Artistas bloqueados a mano ("no recomendar este artista"). */
    val blockedArtists: StateFlow<List<String>> = mutableBlockedArtists.asStateFlow()

    private val mutableSorts = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Orden de cada pestaña de TELÉFONO ("canciones" → "MODIFIED:desc"). */
    val sorts: StateFlow<Map<String, String>> = mutableSorts.asStateFlow()

    fun saveSort(
        tab: String,
        value: String,
    ) {
        mutableSorts.value = mutableSorts.value + (tab to value)
        prefs.edit { putString("sort_$tab", value) }
    }

    // --- descargas -----------------------------------------------------------------------

    /** Volumen de MediaStore donde se guardan las descargas ("external_primary" o el de la SD). */
    val downloadVolume: String
        get() =
            prefs.getString("download_volume", null)
                // Sin elegir: la SD si está puesta, si no la memoria
                ?: sdVolume()
                ?: "external_primary"

    /** El volumen de la tarjeta SD (o null si no hay). */
    private fun sdVolume(): String? =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.provider.MediaStore.getExternalVolumeNames(appContext).firstOrNull { it != android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY }
        } else {
            null
        }

    /** Carpeta dentro de Música (Music/<esto>/<carpeta de la descarga>). */
    val downloadDir get() = prefs.getString("download_dir", "Lofi")!!

    fun saveDownloadPlace(
        volume: String,
        dir: String,
    ) {
        prefs.edit {
            putString("download_volume", volume)
            putString("download_dir", dir.trim('/', ' ').ifEmpty { "Lofi" })
        }
        mutableDownloadPlace.value = volume to downloadDir
    }

    private val mutableDownloadPlace = MutableStateFlow("external_primary" to "Lofi")
    val downloadPlace: StateFlow<Pair<String, String>> = mutableDownloadPlace.asStateFlow()

    private val mutableRecentTargets = MutableStateFlow<List<com.kendo.lofi.download.DownloadTarget>>(emptyList())

    /** Últimas carpetas usadas para descargar (las más nuevas primero). */
    val recentTargets: StateFlow<List<com.kendo.lofi.download.DownloadTarget>> = mutableRecentTargets.asStateFlow()

    fun rememberDownloadTarget(target: com.kendo.lofi.download.DownloadTarget) {
        mutableRecentTargets.value = (listOf(target) + mutableRecentTargets.value.filter { it != target }).take(4)
        prefs.edit { putString("recent_targets", mutableRecentTargets.value.joinToString("\n") { it.encode() }) }
    }

    private val mutableAskForAlbums = MutableStateFlow(true)

    /** Mixto (lienzo fila 15): una canción baja directo con aviso; un álbum o playlist pregunta a dónde. */
    val askForAlbums: StateFlow<Boolean> = mutableAskForAlbums.asStateFlow()

    fun toggleAskForAlbums() {
        mutableAskForAlbums.value = !mutableAskForAlbums.value
        prefs.edit { putBoolean("ask_albums", mutableAskForAlbums.value) }
    }

    /** Canción suelta: <carpeta de descargas>/Canciones; álbum o playlist: <carpeta de descargas>/<su nombre>. */
    fun defaultTarget(collection: String? = null) =
        com.kendo.lofi.download.DownloadTarget(
            mutableDownloadPlace.value.first,
            "${mutableDownloadPlace.value.second}/${collection ?: "Canciones"}",
        )

    private val mutableWifiOnly = MutableStateFlow(false)

    /** Descargar solo con wifi (con datos móviles se esperan en la cola). */
    val wifiOnly: StateFlow<Boolean> = mutableWifiOnly.asStateFlow()

    fun toggleWifiOnly() {
        mutableWifiOnly.value = !mutableWifiOnly.value
        prefs.edit { putBoolean("wifi_only", mutableWifiOnly.value) }
    }

    private val mutableHighQuality = MutableStateFlow(false)

    /** Descargas en calidad alta (AAC 256k) cuando YouTube la ofrece; si no, la normal (128k). */
    val highQuality: StateFlow<Boolean> = mutableHighQuality.asStateFlow()

    fun toggleHighQuality() {
        mutableHighQuality.value = !mutableHighQuality.value
        prefs.edit { putBoolean("high_quality", mutableHighQuality.value) }
    }

    // --- música del teléfono ---------------------------------------------------------------

    private val mutableHiddenFolders = MutableStateFlow<List<String>>(emptyList())

    /** Carpetas que no salen en TELÉFONO (p. ej. audios de WhatsApp). */
    val hiddenFolders: StateFlow<List<String>> = mutableHiddenFolders.asStateFlow()

    fun hideFolder(folder: String) = saveHidden((mutableHiddenFolders.value + folder).distinct().sorted())

    fun unhideFolder(folder: String) = saveHidden(mutableHiddenFolders.value - folder)

    private fun saveHidden(folders: List<String>) {
        mutableHiddenFolders.value = folders
        prefs.edit { putStringSet("hidden_folders", folders.toSet()) }
    }

    private val mutableIgnoreShort = MutableStateFlow(true)

    /** No mostrar audios de menos de 30 s (tonos, notas de voz). */
    val ignoreShort: StateFlow<Boolean> = mutableIgnoreShort.asStateFlow()

    fun toggleIgnoreShort() {
        mutableIgnoreShort.value = !mutableIgnoreShort.value
        prefs.edit { putBoolean("ignore_short", mutableIgnoreShort.value) }
    }

    // --- apariencia ----------------------------------------------------------------------

    private val mutableLook = MutableStateFlow(Appearance.DEFAULT)

    /** La apariencia de ahora (estilo, color, Sonando, efectos…). */
    val look: StateFlow<Appearance> = mutableLook.asStateFlow()

    private val mutablePresets = MutableStateFlow<List<Appearance>>(emptyList())

    /** Presets guardados por la persona (los de la app están en [builtInPresets]). */
    val presets: StateFlow<List<Appearance>> = mutablePresets.asStateFlow()

    /** Los que vienen con la app: los .lofitema de assets/temas. */
    var builtInPresets: List<Appearance> = listOf(Appearance.DEFAULT)
        private set

    val allPresets get() = builtInPresets + mutablePresets.value

    /** El preset que coincide con lo de ahora (o null si se cambió algo sin guardar). */
    fun activePreset(look: Appearance = mutableLook.value) = allPresets.firstOrNull { it.name == look.name && it.sameLook(look) }

    private val mutablePhoneColor = MutableStateFlow("")

    /** Color de lo del teléfono, aparte del tema ("" = el del tema). */
    val phoneColor: StateFlow<String> = mutablePhoneColor.asStateFlow()

    fun saveLook(look: Appearance) {
        mutableLook.value = look.copy(builtIn = false)
        prefs.edit { putString("appearance", mutableLook.value.toJson().toString()) }
        Ctos.apply(mutableLook.value, mutablePhoneColor.value)
    }

    fun updateLook(change: (Appearance) -> Appearance) = saveLook(change(mutableLook.value))

    /** Guarda lo de ahora como preset; si ya hay uno tuyo con ese nombre, lo reemplaza. Devuelve el error, si hay. */
    fun savePreset(name: String): String? {
        val clean = name.trim().take(Appearance.MAX_NAME)
        if (clean.isEmpty()) return "Ponle un nombre."
        if (builtInPresets.any { it.name.equals(clean, ignoreCase = true) }) return "Ese nombre ya lo usa un preset de la app."
        val preset = mutableLook.value.copy(name = clean, builtIn = false)
        savePresets(mutablePresets.value.filterNot { it.name.equals(clean, ignoreCase = true) } + preset)
        saveLook(preset)
        return null
    }

    /** Agrega un preset importado (con otro nombre si ya existe) y lo aplica. */
    fun addPreset(preset: Appearance): Appearance {
        var name = preset.name
        var n = 2
        while (allPresets.any { it.name.equals(name, ignoreCase = true) }) name = "${preset.name.take(Appearance.MAX_NAME - 3)} ${n++}"
        val added = preset.copy(name = name, builtIn = false)
        savePresets(mutablePresets.value + added)
        saveLook(added)
        return added
    }

    fun deletePreset(name: String) = savePresets(mutablePresets.value.filterNot { it.name == name })

    private fun savePresets(list: List<Appearance>) {
        mutablePresets.value = list
        prefs.edit { putString("appearance_presets", org.json.JSONArray(list.map { it.toJson() }).toString()) }
    }

    fun savePhoneColor(id: String) {
        mutablePhoneColor.value = id
        prefs.edit { putString("phone_color", id) }
        Ctos.apply(mutableLook.value, id)
    }

    private val mutableHiddenMoods = MutableStateFlow<List<String>>(emptyList())

    /** Géneros y moods de YouTube que no se muestran (los que no escucha). */
    val hiddenMoods: StateFlow<List<String>> = mutableHiddenMoods.asStateFlow()

    fun hideMood(title: String) = saveHiddenMoods((mutableHiddenMoods.value + title).distinct())

    fun showMood(title: String) = saveHiddenMoods(mutableHiddenMoods.value - title)

    private fun saveHiddenMoods(titles: List<String>) {
        mutableHiddenMoods.value = titles
        prefs.edit { putStringSet("hidden_moods", titles.toSet()) }
    }

    private val mutableDataSaver = MutableStateFlow(DataSaver.Level.MOBILE)

    /** Ahorro de datos: nunca · con datos móviles (de fábrica) · siempre. */
    val dataSaver: StateFlow<DataSaver.Level> = mutableDataSaver.asStateFlow()

    fun saveDataSaver(level: DataSaver.Level) {
        mutableDataSaver.value = level
        prefs.edit { putString("data_saver", level.name) }
    }

    // --- transición suave (crossfade) --------------------------------------------------

    private val mutableCrossfade = MutableStateFlow(true)

    /** Transición suave entre canciones: la que termina baja mientras la siguiente sube. */
    val crossfade: StateFlow<Boolean> = mutableCrossfade.asStateFlow()

    private val mutableCrossfadeSeconds = MutableStateFlow(6)

    /** Cuántos segundos suenan juntas (1–12). */
    val crossfadeSeconds: StateFlow<Int> = mutableCrossfadeSeconds.asStateFlow()

    private val mutableCrossfadeSkipAlbum = MutableStateFlow(true)

    /** Sin fundido entre canciones seguidas del mismo álbum (los discos que van pegados). */
    val crossfadeSkipAlbum: StateFlow<Boolean> = mutableCrossfadeSkipAlbum.asStateFlow()

    private val mutableCrossfadeOnSkip = MutableStateFlow(true)

    /** Fundido corto (1 s) al saltar con ▶▶ o al elegir otra, en vez de cortar de golpe. */
    val crossfadeOnSkip: StateFlow<Boolean> = mutableCrossfadeOnSkip.asStateFlow()

    fun toggleCrossfade() {
        mutableCrossfade.value = !mutableCrossfade.value
        prefs.edit { putBoolean("crossfade", mutableCrossfade.value) }
    }

    fun saveCrossfadeSeconds(seconds: Int) {
        mutableCrossfadeSeconds.value = seconds.coerceIn(1, 12)
        prefs.edit { putInt("crossfade_seconds", mutableCrossfadeSeconds.value) }
    }

    fun toggleCrossfadeSkipAlbum() {
        mutableCrossfadeSkipAlbum.value = !mutableCrossfadeSkipAlbum.value
        prefs.edit { putBoolean("crossfade_skip_album", mutableCrossfadeSkipAlbum.value) }
    }

    fun toggleCrossfadeOnSkip() {
        mutableCrossfadeOnSkip.value = !mutableCrossfadeOnSkip.value
        prefs.edit { putBoolean("crossfade_on_skip", mutableCrossfadeOnSkip.value) }
    }

    val shuffle get() = prefs.getBoolean("shuffle", false)
    val repeatMode get() = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)

    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        mutableEven.value = prefs.getBoolean("even", false)
        mutableShowLyrics.value = prefs.getBoolean("lyrics_in_art", false)
        mutableShowTabs.value = prefs.getBoolean("tabs", true)
        mutableShowHints.value = prefs.getBoolean("hints", true)
        mutableTapToPlay.value = prefs.getBoolean("tap_to_play", true)
        mutableStartOnPhone.value = prefs.getBoolean("start_on_phone", true)
        mutableDownloadNotice.value = prefs.getBoolean("download_notice", true)
        mutableAutoMini.value = prefs.getBoolean("auto_mini", false)
        mutableBlockedArtists.value = prefs.getStringSet("blocked_artists", emptySet()).orEmpty().sorted()
        mutableMusicFolders.value = prefs.getStringSet("music_folders", emptySet()).orEmpty().sorted()
        mutableDownloadPlace.value = downloadVolume to downloadDir
        mutableWifiOnly.value = prefs.getBoolean("wifi_only", false)
        mutableAskForAlbums.value = prefs.getBoolean("ask_albums", true)
        mutableRecentTargets.value = prefs.getString("recent_targets", "")!!.lines().mapNotNull { com.kendo.lofi.download.DownloadTarget.decode(it) }
        mutableHighQuality.value = prefs.getBoolean("high_quality", false)
        mutableHiddenFolders.value = prefs.getStringSet("hidden_folders", emptySet()).orEmpty().sorted()
        mutableIgnoreShort.value = prefs.getBoolean("ignore_short", true)
        builtInPresets = loadBuiltInPresets(context)
        mutablePresets.value =
            runCatching {
                val arr = org.json.JSONArray(prefs.getString("appearance_presets", "[]"))
                (0 until arr.length()).mapNotNull { Appearance.parse(arr.getJSONObject(it).toString()).getOrNull() }
            }.getOrDefault(emptyList())
        // Sin apariencia guardada (instalación nueva o venía de la 1.15 con «theme»): el primer preset (ctOS clásico)
        mutableLook.value = prefs.getString("appearance", null)?.let { Appearance.parse(it).getOrNull() } ?: builtInPresets.first()
        mutablePhoneColor.value = prefs.getString("phone_color", "")!!
        Ctos.apply(mutableLook.value, mutablePhoneColor.value)
        mutableDataSaver.value = DataSaver.Level.entries.firstOrNull { it.name == prefs.getString("data_saver", null) } ?: DataSaver.Level.MOBILE
        mutableCrossfade.value = prefs.getBoolean("crossfade", true)
        mutableCrossfadeSeconds.value = prefs.getInt("crossfade_seconds", 6)
        mutableCrossfadeSkipAlbum.value = prefs.getBoolean("crossfade_skip_album", true)
        mutableCrossfadeOnSkip.value = prefs.getBoolean("crossfade_on_skip", true)
        mutableHiddenMoods.value = prefs.getStringSet("hidden_moods", emptySet()).orEmpty().toList()
        mutableSorts.value =
            prefs.all
                .filterKeys { it.startsWith("sort_") }
                .mapNotNull { (key, value) -> (value as? String)?.let { key.removePrefix("sort_") to it } }
                .toMap()
    }

    private fun loadBuiltInPresets(context: Context): List<Appearance> =
        runCatching {
            context.assets.list("temas").orEmpty().filter { it.endsWith(".lofitema") }.sorted().mapNotNull { file ->
                context.assets.open("temas/$file").bufferedReader().use { it.readText() }.let { Appearance.parse(it, builtIn = true).getOrNull() }
            }
        }.getOrDefault(emptyList()).ifEmpty { listOf(Appearance.DEFAULT) }

    fun toggleEven() {
        mutableEven.value = !mutableEven.value
        prefs.edit { putBoolean("even", mutableEven.value) }
    }

    fun toggleLyrics() {
        mutableShowLyrics.value = !mutableShowLyrics.value
        prefs.edit { putBoolean("lyrics_in_art", mutableShowLyrics.value) }
    }

    fun toggleTabs() {
        mutableShowTabs.value = !mutableShowTabs.value
        prefs.edit { putBoolean("tabs", mutableShowTabs.value) }
    }

    fun toggleHints() {
        mutableShowHints.value = !mutableShowHints.value
        prefs.edit { putBoolean("hints", mutableShowHints.value) }
    }

    fun toggleDownloadNotice() {
        mutableDownloadNotice.value = !mutableDownloadNotice.value
        prefs.edit { putBoolean("download_notice", mutableDownloadNotice.value) }
    }

    fun toggleStartOnPhone() {
        mutableStartOnPhone.value = !mutableStartOnPhone.value
        prefs.edit { putBoolean("start_on_phone", mutableStartOnPhone.value) }
    }

    fun toggleTapToPlay() {
        mutableTapToPlay.value = !mutableTapToPlay.value
        prefs.edit { putBoolean("tap_to_play", mutableTapToPlay.value) }
    }

    fun toggleAutoMini() {
        mutableAutoMini.value = !mutableAutoMini.value
        prefs.edit { putBoolean("auto_mini", mutableAutoMini.value) }
    }

    fun blockArtist(name: String) = saveBlockedArtists((mutableBlockedArtists.value + name.trim()).distinct().sorted())

    fun unblockArtist(name: String) = saveBlockedArtists(mutableBlockedArtists.value - name)

    private fun saveBlockedArtists(names: List<String>) {
        mutableBlockedArtists.value = names
        prefs.edit { putStringSet("blocked_artists", names.toSet()) }
    }

    fun addMusicFolder(uri: String) = saveMusicFolders((mutableMusicFolders.value + uri).distinct().sorted())

    fun removeMusicFolder(uri: String) = saveMusicFolders(mutableMusicFolders.value - uri)

    private fun saveMusicFolders(folders: List<String>) {
        mutableMusicFolders.value = folders
        prefs.edit { putStringSet("music_folders", folders.toSet()) }
    }

    fun saveShuffle(enabled: Boolean) = prefs.edit { putBoolean("shuffle", enabled) }

    fun saveRepeat(mode: Int) = prefs.edit { putInt("repeat", mode) }
}
