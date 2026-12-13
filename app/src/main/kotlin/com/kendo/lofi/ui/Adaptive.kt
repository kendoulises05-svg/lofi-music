package com.kendo.lofi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/** Teléfono acostado (o pantalla más ancha que alta): las pantallas se acomodan a lo ancho. */
@Composable
fun isLandscape(): Boolean {
    val config = LocalConfiguration.current
    return config.screenWidthDp > config.screenHeightDp
}

/** Ancho de la pantalla en dp (para decidir cuántas columnas caben). */
@Composable
fun screenWidthDp(): Int = LocalConfiguration.current.screenWidthDp

/**
 * Cuántas columnas para una rejilla de recuadros: [portrait] en vertical y, a lo ancho, las que quepan
 * de unos [minCellDp] (así un recuadro no ocupa media pantalla al acostar el teléfono).
 */
@Composable
fun adaptiveColumns(
    portrait: Int,
    minCellDp: Int = 150,
): Int {
    if (!isLandscape()) return portrait
    return (screenWidthDp() / minCellDp).coerceAtLeast(portrait)
}

/** Columnas para listas de canciones: 1 en vertical, 2 a lo ancho (si no, cada renglón cruza toda la pantalla). */
@Composable
fun listColumns(): Int = if (isLandscape() && screenWidthDp() >= 600) 2 else 1

/**
 * Como `itemsIndexed`, pero en [columns] columnas (renglones de [columns] elementos). Con 1 es una lista normal.
 * [key] debe ser único por elemento; el del renglón se arma con el de su primer elemento.
 */
fun <T> LazyListScope.adaptiveItemsIndexed(
    items: List<T>,
    columns: Int,
    key: (index: Int, item: T) -> String,
    content: @Composable (index: Int, item: T) -> Unit,
) {
    if (columns <= 1) {
        items(items.size, key = { key(it, items[it]) }) { content(it, items[it]) }
        return
    }
    val rows = (items.indices).chunked(columns)
    items(rows.size, key = { "row:" + key(rows[it].first(), items[rows[it].first()]) }) { r ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            rows[r].forEach { i -> Box(Modifier.weight(1f)) { content(i, items[i]) } }
            repeat(columns - rows[r].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
