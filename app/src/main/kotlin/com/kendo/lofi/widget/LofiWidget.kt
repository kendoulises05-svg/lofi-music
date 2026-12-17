package com.kendo.lofi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.kendo.lofi.MainActivity
import com.kendo.lofi.R
import com.kendo.lofi.ui.theme.Ctos

/**
 * Widget ctOS que cambia según su tamaño (lienzo fila 11):
 * A · barra de un renglón · B · Sonando 4×2 (género, mood, la siguiente y el tiempo) ·
 * C · cuadro 2×2 o 3×2 con la carátula de fondo.
 * El tamaño se lee de lo que dice el launcher para cada widget (el de Samsung no elegía bien con la
 * lista de tamaños de Android 12 y ponía la B en un cuadro angosto, con el texto cortado).
 */
class LofiWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) = render(context, manager, appWidgetIds)

    /** Al estirar o encoger el widget se vuelve a elegir cuál de los tres va. */
    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) = render(context, manager, intArrayOf(appWidgetId))

    /** Lo que muestra el widget. [liked] es null si no se puede dar ♡ (canción del teléfono o sin sesión). */
    data class State(
        val title: String? = null,
        val artist: String? = null,
        val playing: Boolean = false,
        val genre: String? = null,
        val mood: String? = null,
        val next: String? = null,
        val liked: Boolean? = null,
        val shuffle: Boolean = false,
        /** Dónde va la canción y cuánto dura (ms), para el tiempo que corre solo. 0 = no se sabe. */
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        /** Cuándo se leyó [positionMs] (elapsedRealtime): al redibujar más tarde (al estirarlo) el tiempo sigue cuadrando. */
        val readAt: Long = android.os.SystemClock.elapsedRealtime(),
    )

    companion object {
        private var state = State()
        private var cover: Bitmap? = null

        /** Lo llama el servicio cuando cambia lo que suena, se pausa o cambia el ♡. */
        fun update(
            context: Context,
            newState: State,
            newCover: Bitmap?,
        ) {
            state = newState
            cover = newCover
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, LofiWidget::class.java))
            if (ids.isNotEmpty()) render(context, manager, ids)
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray,
        ) {
            ids.forEach { id -> manager.updateAppWidget(id, views(context, layoutFor(manager, id))) }
        }

        /**
         * Cuál de los tres según el tamaño del widget con el teléfono parado (ancho mínimo, alto máximo, en dp):
         * bajito → A; ancho de 4 columnas → B; lo demás (2×2, 3×2) → C.
         */
        private fun layoutFor(
            manager: AppWidgetManager,
            id: Int,
        ): Int {
            val options = manager.getAppWidgetOptions(id)
            val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            return when {
                height < 110 -> R.layout.widget_player // también si el launcher no dice nada (0)
                width >= 280 -> R.layout.widget_player_large
                else -> R.layout.widget_player_square
            }
        }

        private fun views(
            context: Context,
            layout: Int,
        ) = RemoteViews(context.packageName, layout).apply {
            val accent = Ctos.Blue.toArgb()
            val title = state.title?.takeIf { it.isNotBlank() } ?: "Nada sonando"
            val artist = state.artist?.takeIf { it.isNotBlank() } ?: "—"
            setTextViewText(R.id.widget_title, title)
            setTextViewText(R.id.widget_artist, artist)
            setImageViewResource(R.id.widget_play, if (state.playing) R.drawable.ic_w_pause else R.drawable.ic_w_play)
            cover?.let { setImageViewBitmap(R.id.widget_cover, it) } ?: setImageViewResource(R.id.widget_cover, R.drawable.lofi_icon_foreground)

            // Colores del tema elegido
            setInt(R.id.widget_root, "setBackgroundColor", Ctos.Border.toArgb()) // borde fino de 1 dp
            val panel = if (layout == R.layout.widget_player_square) Ctos.Background.copy(alpha = 0.9f) else Ctos.Background
            setInt(R.id.widget_panel, "setBackgroundColor", panel.toArgb())
            setTextColor(R.id.widget_title, Ctos.Text.toArgb())
            setTextColor(R.id.widget_artist, Ctos.Cyan.toArgb())
            listOf(R.id.widget_prev, R.id.widget_play, R.id.widget_next).forEach { setInt(it, "setColorFilter", accent) }

            // Etiqueta: 「 LOFI 」 + mood (A), 「 SONANDO 」 (B); género y mood (B)
            val mood = state.mood?.lowercase()
            setTextViewText(
                R.id.widget_label,
                when {
                    layout == R.layout.widget_player_large -> if (state.playing) "「 SONANDO 」" else "「 EN PAUSA 」"
                    else -> "「 LOFI 」"
                },
            )
            setTextColor(R.id.widget_label, accent)
            setTextViewText(R.id.widget_mood, mood.orEmpty())
            setTextColor(R.id.widget_mood, Ctos.Warning.toArgb())
            setTextViewText(R.id.widget_genre, state.genre?.let { "「 ${it.uppercase()} 」" }.orEmpty())
            setTextColor(R.id.widget_genre, Ctos.Cyan.toArgb())
            setTextViewText(R.id.widget_upnext, state.next?.let { "siguiente: $it" }.orEmpty())
            setTextColor(R.id.widget_upnext, Ctos.TextDim.toArgb())

            // ♡ solo si se puede (YouTube con sesión); ⤮ en color si está activo
            val liked = state.liked
            setViewVisibility(R.id.widget_like, if (liked == null) View.GONE else View.VISIBLE)
            setImageViewResource(R.id.widget_like, if (liked == true) R.drawable.ic_w_heart_filled else R.drawable.ic_w_heart)
            setInt(R.id.widget_like, "setColorFilter", if (liked == true) Ctos.Error.toArgb() else Ctos.TextDim.toArgb())
            setInt(R.id.widget_shuffle, "setColorFilter", if (state.shuffle) accent else Ctos.TextDim.toArgb())

            setOnClickPendingIntent(R.id.widget_prev, ControlReceiver.pendingIntent(context, ControlReceiver.PREVIOUS))
            setOnClickPendingIntent(R.id.widget_play, ControlReceiver.pendingIntent(context, ControlReceiver.PLAY_PAUSE))
            setOnClickPendingIntent(R.id.widget_next, ControlReceiver.pendingIntent(context, ControlReceiver.NEXT))
            setOnClickPendingIntent(R.id.widget_like, ControlReceiver.pendingIntent(context, ControlReceiver.LIKE))
            setOnClickPendingIntent(R.id.widget_shuffle, ControlReceiver.pendingIntent(context, ControlReceiver.SHUFFLE))
            // Tiempo que corre solo (Chronometer): «1:23 / 3:45», sin despertar a la app cada segundo
            val known = state.title != null && state.durationMs > 0
            setViewVisibility(R.id.widget_time, if (known) View.VISIBLE else View.GONE)
            if (known) {
                val now = android.os.SystemClock.elapsedRealtime()
                val position = state.positionMs + if (state.playing) now - state.readAt else 0
                val base = now - position.coerceAtMost(state.durationMs)
                setChronometer(R.id.widget_time, base, "%s / ${clock(state.durationMs)}", state.playing)
                setTextColor(R.id.widget_time, Ctos.TextDim.toArgb())
            }

            // Tocar el widget (fuera de los botones) abre la app
            val open =
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            setOnClickPendingIntent(R.id.widget_cover, open)
            setOnClickPendingIntent(R.id.widget_panel, open)
        }

        private fun clock(ms: Long): String {
            val total = ms / 1000
            return if (total >= 3600) "%d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60) else "%02d:%02d".format(total / 60, total % 60) // como el Chronometer: 00:05 / 05:06
        }
    }
}
