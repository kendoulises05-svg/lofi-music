package com.kendo.lofi.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kendo.lofi.ui.theme.Ctos

/** Un botón de ícono a la derecha de la barra de arriba. */
data class BarButton(
    val icon: String,
    val description: String,
    val tint: Color,
    val onClick: () -> Unit,
)

/**
 * La única barra de arriba (Fase 5, «una barra»): ≡ o ◀ · 「 SECCIÓN 」_ · botones.
 * ≡ en lo que se abre desde el cajón; ◀ en lo que se abrió desde otra pantalla.
 */
@Composable
fun TopBar(
    title: String,
    color: Color,
    back: Boolean,
    onNav: () -> Unit,
    buttons: List<BarButton>,
) {
    // Lejos de la curva de las esquinas de arriba (0 en pantallas cuadradas)
    val corners = rememberCornerInsets()
    Row(
        Modifier.fillMaxWidth().height(if (isLandscape()) 44.dp else 52.dp).padding(start = corners.top, end = 4.dp + corners.top),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clickable(onClick = onNav)
                .semantics { contentDescription = if (back) "volver" else "abrir el cajón" },
            contentAlignment = Alignment.Center,
        ) {
            if (back) {
                Text("◀", color = Ctos.Blue, fontSize = 16.sp)
            } else {
                LineIcon(LineIcons.MENU, tint = Ctos.Blue, size = 22.dp)
            }
        }
        Row(Modifier.weight(1f).padding(start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Ctos.label(title),
                // Fuera de ctOS el título va en el color del texto (TELÉFONO sigue en su color)
                color = if (Ctos.brackets || color == Ctos.Phone) color else Ctos.Text,
                fontWeight = if (Ctos.brackets) FontWeight.Bold else FontWeight.SemiBold,
                fontSize = if (Ctos.brackets) 15.sp else 18.sp,
                style = Ctos.titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (Ctos.brackets || Ctos.look.has(com.kendo.lofi.ui.theme.Effect.CURSOR)) Cursor()
        }
        buttons.forEach { button ->
            Box(
                Modifier.size(44.dp).clickable(onClick = button.onClick).semantics { contentDescription = button.description },
                contentAlignment = Alignment.Center,
            ) {
                if (button.icon.startsWith("M")) LineIcon(button.icon, tint = button.tint, size = 20.dp) else Text(button.icon, color = button.tint, fontSize = 18.sp)
            }
        }
    }
}

/** El _ de terminal que parpadea después del título (toque Watch Dogs, lienzo fila 15: «sutil»). */
@Composable
private fun Cursor() {
    val blink by rememberInfiniteTransition(label = "cursor").animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec =
            infiniteRepeatable(
                // Encendido 550 ms, apagado 550 ms, sin fundido (como un cursor de verdad)
                keyframes {
                    durationMillis = 1100
                    1f at 0 using LinearEasing
                    1f at 549
                    0f at 550
                    0f at 1099
                },
                repeatMode = RepeatMode.Restart,
            ),
        label = "blink",
    )
    Text("_", color = Ctos.Cyan, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 2.dp).alpha(blink))
}
