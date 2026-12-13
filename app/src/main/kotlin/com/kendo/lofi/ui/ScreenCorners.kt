package com.kendo.lofi.ui

import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Cuánto se meten las esquinas redondeadas de la pantalla (p. ej. la del A22) en la primera fila de
 * arriba ([top]) y la última de abajo ([bottom]) de la app. Lo de en medio no toca las curvas.
 */
data class CornerInsets(
    val top: Dp = 0.dp,
    val bottom: Dp = 0.dp,
)

/**
 * Lee el radio de cada esquina (Android 12+) y calcula, a la altura donde empieza el contenido
 * (debajo de la barra de estado / encima de la de navegación), cuánto margen lateral hace falta
 * para que nada quede cortado por la curva. En pantallas cuadradas (como el emulador) da 0.
 */
@Composable
fun rememberCornerInsets(): CornerInsets {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return CornerInsets()
    val view = LocalView.current
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    val topInset = safe.getTop(density)
    val bottomInset = safe.getBottom(density)
    var result by remember { mutableStateOf(CornerInsets()) }
    DisposableEffect(view, topInset, bottomInset) {
        fun update() {
            val insets = view.rootWindowInsets ?: return
            val height = view.rootView.height.takeIf { it > 0 } ?: return
            val top = max(insets.need(RoundedCorner.POSITION_TOP_LEFT, topInset, true), insets.need(RoundedCorner.POSITION_TOP_RIGHT, topInset, true))
            val bottomEdge = height - bottomInset
            val bottom = max(insets.need(RoundedCorner.POSITION_BOTTOM_LEFT, bottomEdge, false), insets.need(RoundedCorner.POSITION_BOTTOM_RIGHT, bottomEdge, false))
            result = with(density) { CornerInsets(top.toDp(), bottom.toDp()) }
        }
        val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> update() }
        view.addOnLayoutChangeListener(listener)
        update()
        onDispose { view.removeOnLayoutChangeListener(listener) }
    }
    return result
}

/** Margen (px) para que una fila cuyo borde está en [edgeY] no quede dentro de la curva de esa esquina. */
private fun android.view.WindowInsets.need(
    position: Int,
    edgeY: Int,
    top: Boolean,
): Float {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0f
    val corner = getRoundedCorner(position) ?: return 0f
    val radius = corner.radius.toFloat()
    // Distancia vertical del borde de la fila al centro del círculo de la esquina
    val dy = if (top) corner.center.y - edgeY else edgeY - corner.center.y
    if (dy <= 0) return 0f
    return radius - sqrt(max(0f, radius * radius - dy.toFloat() * dy))
}
