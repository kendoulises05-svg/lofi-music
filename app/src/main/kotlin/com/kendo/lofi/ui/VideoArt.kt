package com.kendo.lofi.ui

import android.graphics.Bitmap
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import coil3.request.transformations
import coil3.size.Size
import coil3.size.pxOrElse
import coil3.transform.Transformation
import com.kendo.lofi.data.DataSaver

/**
 * Carátulas de videos de YouTube (i.ytimg.com/vi/…). YouTube Music manda la miniatura chica y en 4:3
 * con franjas negras arriba y abajo; recortada a cuadro se veía borrosa. Aquí se pide la mejor que
 * exista (1280×720, si no 640×480, si no la original) y se recorta cuadrada, sin franjas.
 * Para lo chico (listas) basta la de 320×180, que ya viene sin franjas.
 */
object VideoArt {
    /** Calidades que YouTube no tiene para ese video (para no pedirlas cada vez). */
    private val missing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val pattern = Regex("^https?://i\\d?\\.ytimg\\.com/(?:vi|vi_webp)/([\\w-]{11})/")

    fun videoId(url: String?): String? = url?.let { pattern.find(it)?.groupValues?.get(1) }

    /** Las que se intentan, de mejor a peor, para algo de [px] de ancho. */
    fun candidates(
        id: String,
        px: Int,
    ): List<String> =
        if (px in 1..300) {
            listOf("https://i.ytimg.com/vi/$id/mqdefault.jpg")
        } else {
            listOf(
                "https://i.ytimg.com/vi/$id/maxresdefault.jpg",
                "https://i.ytimg.com/vi/$id/sddefault.jpg",
                "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            )
        }

    /** Para Coil: cambia la miniatura de video por la mejor y la recorta. */
    object Upgrade : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val request = chain.request
            val original = request.data.toString()
            val id = videoId(original)
            if (id == null || DataSaver.active) return chain.proceed()
            val px = chain.size.width.pxOrElse { 0 }
            // La de 120×90 que da YouTube cuando no hay otra no cuenta (lo chico de listas sí puede medir menos)
            val minWidth = if (px in 1..300) 1 else 200
            for (url in candidates(id, px)) {
                if (url in missing) continue
                val result = chain.withRequest(request.newBuilder().data(url).transformations(SquareCrop).build()).proceed()
                // YouTube da 404 si no hay de esa calidad; la de 120×90 «no disponible» tampoco sirve
                if (result is SuccessResult && result.image.width >= minWidth) return result
                // No se vuelve a pedir la que no existe (sí se reintenta si fue por falta de internet)
                if (result is SuccessResult || (result as? coil3.request.ErrorResult)?.throwable is coil3.network.HttpException) missing += url
            }
            return chain.withRequest(request.newBuilder().transformations(SquareCrop).build()).proceed()
        }
    }

    /** Quita las franjas negras de las miniaturas 4:3 y deja el centro en cuadro. */
    object SquareCrop : Transformation() {
        override val cacheKey = "lofi.videoSquare"

        override suspend fun transform(
            input: Bitmap,
            size: Size,
        ): Bitmap = square(input)
    }

    fun square(input: Bitmap): Bitmap {
        val w = input.width
        val h = input.height
        if (w <= 0 || h <= 0 || w == h) return input
        // 4:3 con franjas: lo que vale es la banda 16:9 del centro
        val bandH = if (h * 4 >= w * 3 - 4 && h < w) (w * 9 / 16).coerceAtMost(h) else h
        val side = minOf(w, bandH)
        val x = (w - side) / 2
        val y = (h - side) / 2
        return Bitmap.createBitmap(input, x, y, side, side)
    }
}
