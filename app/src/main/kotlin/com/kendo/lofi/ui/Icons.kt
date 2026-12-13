package com.kendo.lofi.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kendo.lofi.ui.theme.Ctos

/** Íconos de línea fina (trazos de 24×24, esquinas rectas), los mismos de la vista previa aprobada. */
object LineIcons {
    const val PLAY = "M7 5v14l11-7z"
    const val HOME = "M4 11l8-7 8 7v9h-5v-6H9v6H4z"
    const val DISCOVER = "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M15.5 8.5l-2 5-5 2 2-5z" // D1 brújula
    const val SEARCH = "M3 10a7 7 0 1 0 14 0a7 7 0 1 0-14 0M15 15l6 6"
    const val SONGS = "M9 18V5l11-2v13M9 18a3 3 0 1 1-6 0a3 3 0 1 1 6 0M20 16a3 3 0 1 1-6 0a3 3 0 1 1 6 0"
    const val ARTISTS = "M9 3h6v10H9zM5 11a7 7 0 0 0 14 0M12 18v3"
    const val ALBUMS = "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M10 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0"
    const val GENRES = "M3 3h8l10 10-8 8L3 11zM7 7h1v1H7z" // G2 etiqueta
    const val PLAYLISTS = "M4 6h12M4 11h12M4 16h7M17 14v6M14 17h6"
    const val PHONE = "M7 2h8l4 4v16H7zM10 5v3M13 5v3M16 7v1" // T3 tarjeta SD
    const val DOWNLOADS = "M12 3v12M7 10l5 5 5-5M4 20h16"
    const val STATS = "M5 20V12M10 20V6M15 20v-9M20 20V9M3 20h18"
    const val QUEUE = "M4 6h16M4 12h16M4 18h10"
    const val SETTINGS = "M5 12a7 7 0 1 0 14 0a7 7 0 1 0-14 0M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9L7 7M17 17l2.1 2.1M4.9 19.1L7 17M17 7l2.1-2.1"
    const val EQUALIZER = "M6 4v16M12 4v16M18 4v16M4 14h4M10 8h4M16 16h4"
    const val REPEAT = "M4 11V8h14M15 5l3 3-3 3M20 13v3H6M9 19l-3-3 3-3" // R1 bucle
    const val REPEAT_ONE = "M4 11V8h14M15 5l3 3-3 3M20 13v3H6M9 19l-3-3 3-3M12 10.5v4"
    const val SHUFFLE = "M3 6h4l10 12h4M3 18h4l3-3.6M14 9.6 17 6h4M18 3l3 3-3 3M18 15l3 3-3 3"
    const val HEART = "M12 20l-8-8a4.5 4.5 0 0 1 8-5a4.5 4.5 0 0 1 8 5z"
    const val FOLDER = "M3 6h6l2 2h10v11H3z"
    const val MENU = "M4 6h16M4 12h16M4 18h16"
    const val CLOSE_DOWN = "M5 9l7 7 7-7"
    const val MORE = "M12 5h.01M12 12h.01M12 19h.01"
    const val APPEARANCE = "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M12 3v18M12 8h4M12 12h6M12 16h4" // medio círculo con rayitas
    const val BACKUP = "M12 3v11M8 7l4-4 4 4M4 13v7h16v-7"
    const val UPDATE = "M12 3v12M7 10l5 5 5-5M4 20h16" // flecha a la bandeja: versión nueva
    const val LOG = "M3 5h18v14H3zM7 9l3 3-3 3M12 15h5" // terminal: registro
    const val BLOCK = "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M5.6 5.6l12.8 12.8"
}

@Composable
fun LineIcon(
    path: String,
    modifier: Modifier = Modifier,
    tint: Color = Ctos.Blue,
    size: Dp = 22.dp,
    strokeWidth: Float = 1.7f,
) {
    val vector =
        remember(path, strokeWidth) {
            ImageVector
                .Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
                .addPath(
                    pathData = PathParser().parsePathString(path).toNodes(),
                    fill = null,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = strokeWidth,
                    strokeLineCap = StrokeCap.Square,
                    strokeLineJoin = StrokeJoin.Miter,
                ).build()
        }
    Image(rememberVectorPainter(vector), contentDescription = null, colorFilter = ColorFilter.tint(tint), modifier = modifier.size(size))
}
