package com.kendo.lofi.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.kendo.lofi.MainActivity
import com.kendo.lofi.R
import com.kendo.lofi.ui.theme.Ctos

/**
 * Widget ctOS que cambia según su tamaño (lienzo fila 11):
 * A · barra 4×1 · B · Sonando 4×2 (género, mood y la siguiente) · C · cuadro 2×2 con la carátula de fondo.
 */
class LofiWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) = render(context, manager, appWidgetIds)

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
            val bar = views(context, R.layout.widget_player)
            val views =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android elige el más grande que quepa: 4×1 → A, 4×2 → B, 2×2 → C
                    RemoteViews(
                        mapOf(
                            SizeF(180f, 40f) to bar,
                            SizeF(180f, 120f) to views(context, R.layout.widget_player_large),
                            SizeF(100f, 100f) to views(context, R.layout.widget_player_square),
                        ),
                    )
                } else {
                    bar
                }
            manager.updateAppWidget(ids, views)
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
            setTextViewText(R.id.widget_label, if (layout == R.layout.widget_player_large) "「 SONANDO 」" else "「 LOFI 」")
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
            setOnClickPendingIntent(
                R.id.widget_cover,
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
    }
}
