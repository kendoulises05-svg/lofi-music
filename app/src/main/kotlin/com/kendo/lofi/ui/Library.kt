package com.kendo.lofi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.ui.theme.Ctos

/** Secciones del cajón: arriba lo común, luego RED (YouTube, en el acento del tema) y TELÉFONO, abajo ajustes. */
enum class DrawerSection(
    val title: String?,
) {
    TOP(null),
    RED("RED"),
    PHONE("TELÉFONO"),
    BOTTOM(null),
}

/**
 * Lo que se abre desde el cajón ≡ (navegación principal, estilo Stellio). Cajón corto (Fase 5):
 * las bibliotecas de RED y TELÉFONO abren con sus pestañas; Buscar está en la barra de arriba.
 */
enum class DrawerItem(
    val label: String,
    val icon: String,
    val section: DrawerSection,
) {
    NOW_PLAYING("Sonando", LineIcons.PLAY, DrawerSection.TOP),
    QUEUE("Cola", LineIcons.QUEUE, DrawerSection.TOP),
    FOR_YOU("Para ti", LineIcons.HOME, DrawerSection.RED),
    LIKED("Biblioteca", LineIcons.ALBUMS, DrawerSection.RED),
    DISCOVER("Descubrir", LineIcons.DISCOVER, DrawerSection.RED),
    GENRES("Géneros y moods", LineIcons.GENRES, DrawerSection.RED),
    // Lo guardado en el teléfono: las descargas son archivos de aquí, y Mis playlists también vive aquí
    PHONE_SONGS("Biblioteca", LineIcons.SONGS, DrawerSection.PHONE),
    DOWNLOADS("Descargas", LineIcons.DOWNLOADS, DrawerSection.PHONE),
    MY_PLAYLISTS("Mis playlists", LineIcons.PLAYLISTS, DrawerSection.PHONE),
    PHONE_FOLDERS("Carpetas", LineIcons.FOLDER, DrawerSection.PHONE),
    PHONE_GENRES("Géneros", LineIcons.GENRES, DrawerSection.PHONE),
    STATS("Estadísticas", LineIcons.STATS, DrawerSection.BOTTOM),
    SETTINGS("Ajustes", LineIcons.SETTINGS, DrawerSection.BOTTOM),
}

private fun DrawerSection.color() = if (this == DrawerSection.PHONE) Ctos.Phone else Ctos.Blue

@Composable
fun NavDrawer(
    selected: DrawerItem?,
    counts: Map<DrawerItem, Int>,
    loggedIn: Boolean,
    onLogin: () -> Unit,
    onSelect: (DrawerItem) -> Unit,
) {
    Column(
        Modifier
            .fillMaxHeight()
            .width(280.dp)
            .background(Ctos.Surface, Ctos.shape)
            .border(1.dp, Ctos.Blue.copy(alpha = 0.7f), Ctos.shape)
            .padding(horizontal = 10.dp, vertical = 12.dp),
    ) {
        // A lo ancho cabe poco: todo el cajón se desplaza junto (abajo fijo dejaba ver solo 4 opciones)
        val landscape = isLandscape()
        val rowHeight = if (landscape) 36.dp else 42.dp
        Text(Ctos.label("LOFI"), color = Ctos.Blue, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(start = 10.dp, bottom = 8.dp))
        val bottom: @Composable () -> Unit = {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
            DrawerItem.entries.filter { it.section == DrawerSection.BOTTOM }.forEach { DrawerRow(it, it == selected, null, rowHeight, onSelect) }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Ctos.Border))
            // Estado de la sesión al estilo ctOS (antes «● sesión» en la barra de arriba)
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !loggedIn, onClick = onLogin).padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).background(if (loggedIn) Ctos.Cyan else Ctos.TextDim, Ctos.smallShape))
                Text(
                    // «ctOS ·» solo con ese estilo
                    (if (Ctos.brackets) "ctOS · " else "") + if (loggedIn) "conectado · sesión de RED" else "sin sesión · toca para entrar",
                    color = if (loggedIn) Ctos.TextDim else Ctos.Warning,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            DrawerSection.entries.filter { it != DrawerSection.BOTTOM }.forEach { section ->
                section.title?.let {
                    Text(Ctos.label(it), color = section.color(), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 2.dp))
                }
                DrawerItem.entries.filter { it.section == section }.forEach { DrawerRow(it, it == selected, counts[it], rowHeight, onSelect) }
            }
            if (landscape) bottom()
        }
        if (!landscape) bottom()
    }
}

@Composable
private fun DrawerRow(
    item: DrawerItem,
    active: Boolean,
    count: Int?,
    height: androidx.compose.ui.unit.Dp,
    onSelect: (DrawerItem) -> Unit,
) {
    val color = item.section.color()
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .background(if (active) (if (item.section == DrawerSection.PHONE) Ctos.PhoneSelection else Ctos.Selection) else Ctos.Surface)
            .clickable { onSelect(item) }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineIcon(item.icon, tint = color, size = 19.dp)
        Text(
            item.label,
            color = if (active) color else Ctos.Text,
            fontSize = 14.sp,
            modifier = Modifier.weight(1f).padding(start = 14.dp),
        )
        count?.let { Text("$it", color = Ctos.TextDim, fontSize = 11.sp) }
    }
}
