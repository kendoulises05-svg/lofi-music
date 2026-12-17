package com.kendo.lofi

import android.Manifest
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import android.os.Bundle
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import android.media.audiofx.AudioEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.media3.common.C
import com.kendo.lofi.data.Settings
import com.kendo.lofi.playback.PlaybackService
import com.kendo.lofi.ui.BarButton
import com.kendo.lofi.ui.DownloadAskSheet
import com.kendo.lofi.ui.DownloadNoticeBar
import com.kendo.lofi.ui.DownloadUi
import com.kendo.lofi.ui.DrawerItem
import com.kendo.lofi.ui.FolderExplorer
import com.kendo.lofi.ui.LineIcon
import com.kendo.lofi.ui.LineIcons
import com.kendo.lofi.ui.NavDrawer
import com.kendo.lofi.ui.Page
import com.kendo.lofi.ui.PhoneSearch
import com.kendo.lofi.ui.TopBar
import com.kendo.lofi.ui.rememberCornerInsets
import com.kendo.lofi.ui.PhoneTab
import com.kendo.lofi.ui.PlaylistPickerSheet
import com.kendo.lofi.data.MyPlaylists
import com.kendo.lofi.download.Downloads
import com.kendo.lofi.local.LocalMusic
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlin.math.abs
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import com.kendo.lofi.ui.isLandscape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.auth.AuthStore
import com.kendo.lofi.auth.LoginScreen
import com.kendo.lofi.data.Likes
import com.kendo.lofi.playback.AudioResolver
import com.kendo.lofi.ui.ActionMenu
import com.kendo.lofi.ui.MiniWindow
import com.kendo.lofi.widget.ControlReceiver
import com.kendo.lofi.ui.DiscoverScreen
import com.kendo.lofi.ui.DiscoverState
import com.kendo.lofi.ui.StatsScreen
import com.kendo.lofi.ui.Actions
import com.kendo.lofi.ui.Navigator
import com.kendo.lofi.ui.PageHost
import com.kendo.lofi.ui.Frame
import com.kendo.lofi.ui.FullPlayer
import com.kendo.lofi.ui.RedScreen
import com.kendo.lofi.ui.RedState
import com.kendo.lofi.ui.RedTab
import com.kendo.lofi.ui.MenuHost
import com.kendo.lofi.ui.Message
import com.kendo.lofi.ui.MiniPlayer
import com.kendo.lofi.ui.PlayerConnection
import com.kendo.lofi.ui.QueueScreen
import com.kendo.lofi.ui.SearchScreen
import com.kendo.lofi.ui.XmbScreen
import com.kendo.lofi.ui.SearchState
import com.kendo.lofi.ui.theme.Ctos
import com.kendo.lofi.ui.theme.LofiTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Pantallas principales. Abajo (si están las pestañas) van todas menos Descubrir, que está en el cajón. */
private enum class Tab(
    val icon: String,
    val label: String,
    val inBar: Boolean = true,
) {
    HOME(LineIcons.HOME, "red"),
    DISCOVER(LineIcons.DISCOVER, "descubrir", inBar = false),
    SEARCH(LineIcons.SEARCH, "buscar"),
    QUEUE(LineIcons.QUEUE, "cola"),
    STATS(LineIcons.STATS, "stats"),
}

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** MINI: ventana flotante con lo que suena (como el modo mini de lofi de terminal). */
    val inMini = mutableStateOf(false)

    /** Se tocó la notificación de descargas: abrir Descargas (cuenta cada toque). */
    val openDownloads = mutableStateOf(0)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_DOWNLOADS) openDownloads.value++
    }

    override fun onStart() {
        super.onStart()
        // QuickJS y BotGuard tardan en arrancar: se calientan al abrir y al volver a la app (Android pudo
        // soltarlos en segundo plano) mientras se elige qué oír. Si ya están listos, no hace nada.
        (application as LofiApplication).scope.launch { AudioResolver.get(this@MainActivity).warmUp() }
        // Quedó cola de descargas de antes (la app se cerró): sigue, también con la app en segundo plano
        Downloads.resume(this)
        // El visualizador analiza el audio mientras la app está a la vista: al abrir Sonando ya hay
        // barras (si no, tarda lo que dura el búfer de audio, ~1 s). Con la app escondida no gasta nada
        if (stopSpectrum == null) stopSpectrum = com.kendo.lofi.playback.Spectrum.watch()
    }

    private var stopSpectrum: (() -> Unit)? = null

    override fun onStop() {
        stopSpectrum?.invoke()
        stopSpectrum = null
        super.onStop()
    }

    fun enterMini() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        fun action(
            icon: Int,
            label: String,
            control: String,
        ) = RemoteAction(Icon.createWithResource(this, icon), label, label, ControlReceiver.pendingIntent(this, control))
        val params =
            PictureInPictureParams
                .Builder()
                .setAspectRatio(Rational(1, 1))
                .setActions(
                    listOf(
                        action(R.drawable.ic_mini_prev, "Anterior", ControlReceiver.PREVIOUS),
                        action(R.drawable.ic_mini_playpause, "Reproducir o pausar", ControlReceiver.PLAY_PAUSE),
                        action(R.drawable.ic_mini_next, "Siguiente", ControlReceiver.NEXT),
                    ),
                ).build()
        runCatching { enterPictureInPictureMode(params) }
    }

    /** MINI opcional (Ajustes): al salir de la app con música sonando. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Settings.autoMini.value && PlaybackService.player?.isPlaying == true) enterMini()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Ctos.Background.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(Ctos.Background.toArgb()),
        )
        super.onCreate(savedInstanceState)
        addOnPictureInPictureModeChangedListener { inMini.value = it.isInPictureInPictureMode }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (intent?.action == ACTION_DOWNLOADS) openDownloads.value++
        setContent {
            // Las barras del sistema siguen el fondo del tema elegido (íconos oscuros si es claro)
            val background = Ctos.Background
            val light = Ctos.isLight
            androidx.compose.runtime.LaunchedEffect(background, light) {
                val bar = if (light) SystemBarStyle.light(background.toArgb(), background.toArgb()) else SystemBarStyle.dark(background.toArgb())
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
            }
            LofiTheme {
                LofiApp(inMini = inMini.value, openDownloads = openDownloads.value)
            }
        }
    }

    companion object {
        const val ACTION_DOWNLOADS = "com.kendo.lofi.DOWNLOADS"
    }
}

@Composable
private fun LofiApp(
    inMini: Boolean,
    openDownloads: Int,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { PlayerConnection(context, scope) }
    DisposableEffect(Unit) { onDispose { player.release() } }
    com.kendo.lofi.ui.CoverAccentEffect(player)
    val searchState = remember { SearchState() }
    val discoverState = remember { DiscoverState() }
    val redState = remember { RedState() }
    val menu = remember { MenuHost() }
    val nav = remember { Navigator() }
    val phoneSearch = remember { PhoneSearch() }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val account by AuthStore.account.collectAsState()
    val showTabs by Settings.showTabs.collectAsState()
    // Inicio: RED con sesión (como abre Stellio, en tu música); sin sesión, Buscar. «Atrás» siempre regresa aquí
    val homeTab = if (account != null) Tab.HOME else Tab.SEARCH
    val pager = rememberPagerState(initialPage = homeTab.ordinal) { Tab.entries.size }
    var showLogin by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) {
        if (message != null) {
            delay(3_000)
            message = null
        }
    }
    // Avisos del reproductor («no se pudo reproducir… sigue la siguiente»)
    LaunchedEffect(Unit) { com.kendo.lofi.playback.PlaybackService.notices.collect { message = it } }

    fun goTo(tab: Tab) {
        nav.clear()
        scope.launch { pager.animateScrollToPage(tab.ordinal) }
    }

    val actions = remember { Actions(context, scope, player, nav, menu, onMessage = { message = it }) }

    // Qué resaltar en el cajón: la página abierta o, si no hay, la pantalla
    val drawerSelected =
        when (val page = nav.stack.lastOrNull()) {
            null ->
                when (Tab.entries[pager.currentPage]) {
                    Tab.HOME ->
                        if (redState.tab == RedTab.FOR_YOU) DrawerItem.FOR_YOU else DrawerItem.LIKED
                    Tab.DISCOVER -> DrawerItem.DISCOVER
                    Tab.SEARCH -> null
                    Tab.QUEUE -> DrawerItem.QUEUE
                    Tab.STATS -> DrawerItem.STATS
                }
            is Page.Playlist -> DrawerItem.LIKED.takeIf { page.id == "LM" }
            Page.Moods -> DrawerItem.GENRES
            Page.MyPlaylists, is Page.MyPlaylist -> DrawerItem.MY_PLAYLISTS
            is Page.Phone ->
                when (page.tab) {
                    PhoneTab.FOLDERS -> DrawerItem.PHONE_FOLDERS
                    PhoneTab.GENRES -> DrawerItem.PHONE_GENRES
                    else -> DrawerItem.PHONE_SONGS
                }
            is Page.Downloads -> DrawerItem.DOWNLOADS
            is Page.Settings -> DrawerItem.SETTINGS
            else -> null
        }

    // La página abierta desde el cajón lleva ≡; lo que se abre desde ella, ◀
    var drawerRoot by remember { mutableStateOf<Page?>(null) }

    fun openPage(page: Page) {
        nav.clear()
        nav.open(page)
        drawerRoot = page
    }

    fun openRed(tab: RedTab) {
        redState.tab = tab
        goTo(Tab.HOME)
    }

    fun onDrawer(item: DrawerItem) {
        scope.launch { drawer.close() }
        when (item) {
            DrawerItem.NOW_PLAYING -> if (player.current != null) showPlayer = true else goTo(Tab.QUEUE)
            DrawerItem.FOR_YOU -> openRed(RedTab.FOR_YOU)
            DrawerItem.DISCOVER -> goTo(Tab.DISCOVER)
            DrawerItem.QUEUE -> goTo(Tab.QUEUE)
            DrawerItem.MY_PLAYLISTS -> openPage(Page.MyPlaylists)
            DrawerItem.LIKED -> openRed(RedTab.LIKED)
            DrawerItem.GENRES -> openPage(Page.Moods)
            DrawerItem.PHONE_SONGS -> openPage(Page.Phone(PhoneTab.SONGS))
            DrawerItem.PHONE_FOLDERS -> openPage(Page.Phone(PhoneTab.FOLDERS))
            DrawerItem.PHONE_GENRES -> openPage(Page.Phone(PhoneTab.GENRES))
            DrawerItem.DOWNLOADS -> openPage(Page.Downloads(null))
            DrawerItem.STATS -> goTo(Tab.STATS)
            DrawerItem.SETTINGS -> openPage(Page.Settings())
        }
    }
    LaunchedEffect(openDownloads) { if (openDownloads > 0) openPage(Page.Downloads(null)) }

    // Pantalla de inicio (Ajustes › apariencia › pantalla): TELÉFONO o RED. Atrás regresa a ella
    val startOnPhone by Settings.startOnPhone.collectAsState()

    fun goHome() {
        if (Settings.startOnPhone.value) openPage(Page.Phone(PhoneTab.SONGS)) else goTo(homeTab)
    }
    LaunchedEffect(Unit) { if (Settings.startOnPhone.value && nav.stack.isEmpty() && openDownloads == 0) goHome() }

    // ♡: leer "Música que me gusta" al iniciar sesión
    LaunchedEffect(account) { if (account != null) Likes.refresh() else Likes.clear() }

    // XMB: las ondas de la PS3 detrás de todas las pantallas (también bajo la barra de estado)
    XmbScreen(paused = showPlayer) {
        if (inMini) {
            MiniWindow(player)
            return@XmbScreen
        }
        if (showLogin) {
            LoginScreen(
                onDone = {
                    showLogin = false
                    message = "Sesión iniciada"
                },
                onBack = { showLogin = false },
            )
            return@XmbScreen
        }
        ModalNavigationDrawer(
            drawerState = drawer,
            // Abrir con ≡ o deslizando a la derecha cerca del borde izquierdo (ver swipeToOpenDrawer)
            gesturesEnabled = drawer.isOpen,
            scrimColor = Color.Black.copy(alpha = 0.6f),
            drawerContent = {
                NavDrawer(drawerSelected, drawerCounts(), loggedIn = account != null, onLogin = {
                    scope.launch { drawer.close() }
                    showLogin = true
                }, onSelect = ::onDrawer)
            },
        ) {
            Box(Modifier.fillMaxSize().swipeToOpenDrawer { scope.launch { drawer.open() } }) {
              // Acostado: las pestañas pasan a una columna a la izquierda (abajo no queda alto para la lista)
              val landscape = isLandscape()
              val tabsTop = nav.stack.lastOrNull()
              Row(Modifier.fillMaxSize()) {
                if (showTabs && landscape) {
                    if (tabsTop is Page.Phone) {
                        PhoneBottomTabs(selected = phoneSearch.tab, onSelect = phoneSearch::select, vertical = true)
                    } else {
                        BottomTabs(selected = Tab.entries[pager.currentPage].takeIf { nav.stack.isEmpty() }, onSelect = ::goTo, vertical = true)
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    val page = nav.stack.lastOrNull()
                    val tab = Tab.entries[pager.currentPage]
                    val (title, titleColor) = barTitle(page, tab)
                    val search = BarButton(LineIcons.SEARCH, "buscar", Ctos.TextDim) { goTo(Tab.SEARCH) }
                    TopBar(
                        title = title,
                        color = titleColor,
                        back = page != null && !(nav.stack.size == 1 && page == drawerRoot),
                        onNav = { if (page != null && !(nav.stack.size == 1 && page == drawerRoot)) nav.back() else scope.launch { drawer.open() } },
                        buttons =
                            when {
                                page is Page.Phone ->
                                    listOf(
                                        BarButton("↻", "volver a leer la música", Ctos.TextDim) { com.kendo.lofi.local.LocalMusic.refreshNow(context) },
                                        BarButton(LineIcons.SEARCH, "buscar en el teléfono", if (phoneSearch.open) Ctos.Phone else Ctos.TextDim) { phoneSearch.toggle() },
                                    )
                                page == null && tab == Tab.HOME ->
                                    listOf(
                                        BarButton("↻", "actualizar", Ctos.TextDim) {
                                            redState.reload++
                                            if (redState.tab == RedTab.LIKED) actions.refreshLikes()
                                        },
                                        search,
                                    )
                                page == null && tab == Tab.SEARCH -> emptyList()
                                else -> listOf(search)
                            },
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        // Con una página encima (TELÉFONO, Ajustes…) las pestañas siguen vivas (no pierden dónde
                        // ibas) pero no se ven: el fondo ya no es opaco por las ondas del XMB
                        val covered = nav.stack.isNotEmpty()
                        HorizontalPager(
                            state = pager,
                            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (covered) 0f else 1f },
                            // Las pestañas se cambian abajo: deslizar a los lados es para las filas (→ cola · ← radio)
                            userScrollEnabled = false,
                            beyondViewportPageCount = 1,
                        ) { page ->
                            Box(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
                                when (Tab.entries[page]) {
                                    Tab.HOME ->
                                        RedScreen(
                                            state = redState,
                                            accountName = account?.name,
                                            player = player,
                                            actions = actions,
                                            onLogin = { showLogin = true },
                                            onLogout = {
                                                AuthStore.logout()
                                                message = "Sesión cerrada"
                                            },
                                        )
                                    Tab.SEARCH -> SearchScreen(searchState, player, actions)
                                    Tab.QUEUE -> QueueScreen(player, menu)
                                    Tab.DISCOVER -> DiscoverScreen(discoverState, player, actions, loggedIn = account != null)
                                    Tab.STATS -> StatsScreen(player)
                                }
                            }
                        }
                        nav.stack.lastOrNull()?.let { page ->
                            PageHost(page, player, actions, menu, phoneSearch, onBack = {
                                when {
                                    // En la pantalla de inicio, atrás sale de la app (la música sigue)
                                    startOnPhone && nav.stack.size == 1 && page is Page.Phone -> (context as? android.app.Activity)?.moveTaskToBack(true)
                                    // Lo último abierto desde el cajón: atrás lleva al inicio (no a RED)
                                    startOnPhone && nav.stack.size == 1 -> goHome()
                                    else -> nav.back()
                                }
                            })
                        }
                        // Aviso flotante abajo: no empuja la pantalla
                        message?.let {
                            Text(
                                it,
                                color = Ctos.Warning,
                                fontSize = 13.sp,
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(12.dp)
                                        .background(Ctos.Panel, Ctos.shape)
                                        .border(1.dp, Ctos.Warning.copy(alpha = 0.5f), Ctos.shape)
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                    // Lo de hasta abajo se aparta de las esquinas redondeadas de la pantalla
                    Column(Modifier.padding(horizontal = rememberCornerInsets().bottom)) {
                        // Descarga en curso: aviso chico con barra de terminal, «cambiar», «deshacer» y ✕
                        DownloadUi.notice?.let { DownloadNoticeBar(it) }
                        MiniPlayer(player, loggedIn = account != null, onOpen = { showPlayer = true }, onLogin = { showLogin = true })
                        if (showTabs && !landscape) {
                            // Aire entre el mini reproductor y la barra: que un toque de más no cambie de pantalla
                            if (player.current != null) Spacer(Modifier.height(6.dp))
                            val top = nav.stack.lastOrNull()
                            // TELÉFONO tiene su propia barra: desde aquí no se puede saltar a RED por error (RED va en el cajón ≡)
                            if (top is Page.Phone) {
                                PhoneBottomTabs(selected = phoneSearch.tab, onSelect = phoneSearch::select)
                            } else {
                                BottomTabs(selected = Tab.entries[pager.currentPage].takeIf { nav.stack.isEmpty() }, onSelect = ::goTo)
                            }
                        }
                    }
                }
              }
            }
        }
        AnimatedVisibility(
            visible = showPlayer,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
        ) {
            FullPlayer(
                player,
                actions,
                loggedIn = account != null,
                onClose = { showPlayer = false },
                onLogin = { showLogin = true },
                onOpenQueue = {
                    showPlayer = false
                    goTo(Tab.QUEUE)
                },
            )
        }
        // «Atrás» en Cola, Descubrir o Estadísticas regresa al inicio en vez de cerrar la app
        BackHandler(enabled = !showPlayer && !showLogin && nav.stack.isEmpty() && (startOnPhone || pager.currentPage != homeTab.ordinal)) { goHome() }
        // Se registra al abrirse (no al iniciar): así gana a los «atrás» de TELÉFONO y de las páginas,
        // que se registran después y antes cerraban la app con el cajón abierto
        if (drawer.isOpen || drawer.targetValue == androidx.compose.material3.DrawerValue.Open) {
            BackHandler { scope.launch { drawer.close() } }
        }
        menu.request?.let { ActionMenu(it, onDismiss = { menu.request = null }) }
        DownloadUi.ask?.let { DownloadAskSheet(it) }
        DownloadUi.pick?.let { FolderExplorer(it) }
        PlaylistPickerSheet(actions, onMessage = { message = it })
    }
}

/** Título de la barra de arriba según la pantalla o la página abierta. */
private fun barTitle(
    page: Page?,
    tab: Tab,
): Pair<String, Color> =
    when (page) {
        null ->
            when (tab) {
                Tab.HOME -> "RED"
                Tab.DISCOVER -> "DESCUBRIR"
                Tab.SEARCH -> "BUSCAR"
                Tab.QUEUE -> "COLA"
                Tab.STATS -> "ESTADÍSTICAS"
            } to Ctos.Blue
        is Page.Artist -> "ARTISTA" to Ctos.Blue
        is Page.Album -> "ÁLBUM" to Ctos.Blue
        is Page.Playlist -> (if (page.id == "LM") "ME GUSTA" else "PLAYLIST") to Ctos.Blue
        is Page.Mood -> page.title.uppercase() to Ctos.Blue
        is Page.Downloads -> "DESCARGAS · ${(page.folder ?: "todas").uppercase()}" to Ctos.Blue
        is Page.Library -> page.title.uppercase() to Ctos.Blue
        Page.Moods -> "GÉNEROS Y MOODS" to Ctos.Blue
        is Page.Settings -> (page.section?.let { "AJUSTES › ${it.label.uppercase()}" } ?: "AJUSTES") to Ctos.Blue
        is Page.Phone -> "TELÉFONO" to Ctos.Phone
        Page.MyPlaylists, is Page.MyPlaylist -> "MIS PLAYLISTS" to Ctos.Blue
    }

/** La barra de abajo de TELÉFONO: sus pestañas en el color del teléfono (nada de RED aquí). */
@Composable
private fun PhoneBottomTabs(
    selected: PhoneTab,
    onSelect: (PhoneTab) -> Unit,
    vertical: Boolean = false,
) {
    TabStrip(vertical, Ctos.Phone.copy(alpha = 0.35f)) { cell ->
        PhoneTab.entries.forEach { tab ->
            val active = tab == selected
            Column(
                cell()
                    .background(if (active) Ctos.PhoneSelection else Color.Transparent)
                    .clickable { onSelect(tab) }
                    .semantics { contentDescription = tab.label }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LineIcon(tab.icon, tint = if (active) Ctos.Phone else Ctos.TextDim, size = 20.dp)
                Text(
                    tab.label,
                    color = if (active) Ctos.Phone else Ctos.TextDim,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** Pestañas abajo (opcionales en Ajustes): ícono de línea + nombre; la activa en azul con fondo de selección. */
@Composable
private fun BottomTabs(
    selected: Tab?,
    onSelect: (Tab) -> Unit,
    vertical: Boolean = false,
) {
    TabStrip(vertical, Ctos.Border) { cell ->
        Tab.entries.filter { it.inBar }.forEach { tab ->
            val active = tab == selected
            Column(
                cell()
                    .background(if (active) Ctos.Selection else Ctos.Surface)
                    .clickable { onSelect(tab) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                LineIcon(tab.icon, tint = if (active) Ctos.Blue else Ctos.TextDim, size = 20.dp)
                Text(
                    tab.label,
                    color = if (active) Ctos.Blue else Ctos.TextDim,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/**
 * Las pestañas: una fila abajo o, con el teléfono acostado, una columna angosta a la izquierda
 * (pegada al borde).
 * [content] recibe con qué hacer cada celda del mismo tamaño.
 */
@Composable
private fun TabStrip(
    vertical: Boolean,
    border: Color,
    content: @Composable (cell: @Composable () -> Modifier) -> Unit,
) {
    val box = Modifier.background(Ctos.Surface, Ctos.shape).border(1.dp, border, Ctos.shape)
    if (vertical) {
        Column(
            Modifier
                .fillMaxHeight()
                .width(72.dp)
                .padding(start = 4.dp, top = 6.dp, bottom = 6.dp)
                .then(box),
            verticalArrangement = Arrangement.Center,
        ) {
            val scope = this
            content { with(scope) { Modifier.weight(1f, fill = false).fillMaxWidth() } }
        }
    } else {
        Row(Modifier.fillMaxWidth().then(box)) {
            val scope = this
            content { with(scope) { Modifier.weight(1f) } }
        }
    }
}

/**
 * Deslizar hacia la derecha empezando cerca del borde izquierdo (entre 40 y 140 dp, no en el
 * borde mismo, que es el "atrás" de Android/Samsung) abre el cajón. Mira el gesto antes que las
 * filas (pase Initial) y solo lo toma si va claramente a la derecha: toques y scroll siguen igual.
 */
private fun Modifier.swipeToOpenDrawer(onOpen: () -> Unit): Modifier =
    pointerInput(Unit) {
        val from = 40.dp.toPx()
        val to = 140.dp.toPx()
        val needed = 48.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x !in from..to) return@awaitEachGesture
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y
                if (abs(dy) > viewConfiguration.touchSlop && abs(dy) > dx) break // scroll vertical
                if (dx < -viewConfiguration.touchSlop) break // hacia la izquierda: no es para el cajón
                if (dx > needed && dx > abs(dy) * 2) {
                    change.consume()
                    onOpen()
                    break
                }
            }
        }
    }

/** Números junto a cada entrada del cajón (canciones del teléfono, descargas, me gusta…). */
@Composable
private fun drawerCounts(): Map<DrawerItem, Int> {
    val context = LocalContext.current
    val local by LocalMusic.songs.collectAsState()
    val mine by MyPlaylists.all.collectAsState()
    val likes by Likes.ids.collectAsState()
    val downloads by Downloads.items.collectAsState()
    // Los conteos del teléfono salen de lo guardado (sin volver a leer todo)
    LaunchedEffect(Unit) { LocalMusic.cached(context) }
    return buildMap {
        if (mine.isNotEmpty()) put(DrawerItem.MY_PLAYLISTS, mine.size)
        if (likes.isNotEmpty()) put(DrawerItem.LIKED, likes.size)
        if (downloads.isNotEmpty()) put(DrawerItem.DOWNLOADS, downloads.distinctBy { it.uri }.size)
        local?.let { put(DrawerItem.PHONE_SONGS, it.size) }
    }
}


/** Ecualizador del sistema (en Samsung, SoundAlive) sobre la sesión de audio del reproductor. */
internal fun openEqualizer(context: Context): Boolean {
    val session = PlaybackService.player?.audioSessionId ?: C.AUDIO_SESSION_ID_UNSET
    val intent =
        Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
            .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            .apply { if (session != C.AUDIO_SESSION_ID_UNSET) putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session) }
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
