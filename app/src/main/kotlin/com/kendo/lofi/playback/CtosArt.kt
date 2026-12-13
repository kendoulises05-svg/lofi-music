package com.kendo.lofi.playback

import android.content.Context
import android.graphics.Bitmap
import coil3.request.allowHardware
import coil3.toBitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.kendo.lofi.R
import com.kendo.lofi.local.LocalArt
import com.kendo.lofi.ui.theme.Ctos
import java.util.concurrent.Executors

/** Carátula propia estilo terminal 「 ♪ 」 para lo que no trae (canciones del teléfono sin portada). */
object CtosArt {
    private var cached: Pair<Int, Bitmap>? = null

    fun bitmap(
        context: Context,
        size: Int = 320,
    ): Bitmap {
        // Se rehace si cambió el tema (el color de fondo o del acento)
        val key = Ctos.Background.toArgb() * 31 + Ctos.Blue.toArgb()
        cached?.takeIf { it.first == key && it.second.width == size }?.let { return it.second }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Ctos.Background.toArgb())
        val font = runCatching { ResourcesCompat.getFont(context, R.font.jetbrainsmono_bold) }.getOrNull() ?: Typeface.MONOSPACE
        val stroke =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Ctos.Border.toArgb()
                style = Paint.Style.STROKE
                strokeWidth = size / 80f
            }
        canvas.drawRect(stroke.strokeWidth, stroke.strokeWidth, size - stroke.strokeWidth, size - stroke.strokeWidth, stroke)
        val text =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Ctos.Blue.toArgb()
                typeface = font
                textAlign = Paint.Align.CENTER
                textSize = size * 0.22f
            }
        val y = size / 2f - (text.descent() + text.ascent()) / 2
        canvas.drawText("「 ♪ 」", size / 2f, y, text)
        cached = key to bitmap
        return bitmap
    }
}

/**
 * Carga las carátulas de la notificación y la pantalla de bloqueo; si una canción no tiene o no
 * se puede leer, pone la carátula ctOS en vez del cuadro gris vacío.
 */
@UnstableApi
class CtosBitmapLoader(
    private val context: Context,
    private val inner: BitmapLoader,
) : BitmapLoader {
    private val io = MoreExecutors.listeningDecorator(Executors.newSingleThreadExecutor())

    override fun supportsMimeType(mimeType: String) = inner.supportsMimeType(mimeType)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = withFallback(inner.decodeBitmap(data))

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        // Video de YouTube: la miniatura buena y en cuadro, con el mismo cargador (y caché) de la app
        if (com.kendo.lofi.ui.VideoArt.videoId(uri.toString()) != null) {
            return withFallback(
                io.submit<Bitmap> {
                    kotlinx.coroutines.runBlocking {
                        val request =
                            coil3.request.ImageRequest
                                .Builder(context)
                                .data(uri.toString())
                                .size(720)
                                .allowHardware(false)
                                .build()
                        val image = coil3.SingletonImageLoader.get(context).execute(request).image ?: error("sin carátula")
                        image.toBitmap()
                    }
                },
            )
        }
        // Canción del teléfono: la portada completa del archivo (o la miniatura de Android), de la caché en disco
        if (!LocalArt.isAlbumArt(uri)) return withFallback(inner.loadBitmap(uri))
        val embedded = io.submit<ByteArray?> { LocalArt.cachedFile(context, uri, large = true)?.readBytes() }
        return withFallback(
            Futures.transformAsync(embedded, { bytes -> bytes?.let(inner::decodeBitmap) ?: inner.loadBitmap(uri) }, MoreExecutors.directExecutor()),
        )
    }

    override fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap> =
        inner.loadBitmapFromMetadata(metadata)?.let(::withFallback) ?: Futures.immediateFuture(CtosArt.bitmap(context))

    private fun withFallback(future: ListenableFuture<Bitmap>): ListenableFuture<Bitmap> =
        Futures.catching(future, Exception::class.java, { CtosArt.bitmap(context) }, MoreExecutors.directExecutor())
}
