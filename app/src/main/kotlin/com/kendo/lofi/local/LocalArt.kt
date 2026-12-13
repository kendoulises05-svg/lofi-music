package com.kendo.lofi.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.Dimension
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import android.net.Uri as AndroidUri

/**
 * Carátulas de las canciones del teléfono (`…/audio/media/<id>/albumart`).
 *
 * Antes las listas pedían esa ruta tal cual y, en algunos teléfonos (Samsung) y con archivos que Lofi
 * escribe, Android no daba la miniatura: salía ♪. Ahora, de más rápido a más lento:
 * 1. la copia en disco (`cache/local_art`), hecha la primera vez;
 * 2. la miniatura de Android con `loadThumbnail` (la forma actual; Android 10+);
 * 3. la portada que viene dentro del archivo (MP3, M4A, FLAC…), reducida.
 * En grande (Sonando) primero va la portada completa del archivo, que no se ve pixeleada.
 * Las que no tienen carátula se recuerdan para no buscarlas en cada desplazamiento.
 */
object LocalArt {
    /** Desde este ancho se pide la portada completa (Sonando); abajo, la miniatura (listas). */
    const val MIN_EMBEDDED_PX = 200
    private const val SMALL_PX = 256
    private const val LARGE_PX = 1024
    private const val CACHE_DIR = "local_art"

    /** Sin carátula (se vuelve a intentar al reiniciar la app). */
    private val missing = ConcurrentHashMap.newKeySet<String>()

    fun isAlbumArt(uri: AndroidUri) = uri.scheme == "content" && uri.lastPathSegment == "albumart"

    private fun songOf(albumArtUri: AndroidUri): AndroidUri = albumArtUri.buildUpon().path(albumArtUri.path!!.removeSuffix("/albumart")).build()

    /** La portada que viene dentro del archivo, o null si no trae. */
    fun embedded(
        context: Context,
        albumArtUri: AndroidUri,
    ): ByteArray? {
        val song = songOf(albumArtUri)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, song)
            retriever.embeddedPicture
        } catch (e: Exception) {
            Timber.d("Sin portada dentro de %s: %s", song, e.message)
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Miniatura de Android (la que muestran Archivos y Samsung Music), en JPEG; null si no hay. */
    private fun thumbnail(
        context: Context,
        albumArtUri: AndroidUri,
        px: Int,
    ): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching { context.contentResolver.loadThumbnail(songOf(albumArtUri), Size(px, px), null) }
            .getOrNull()
            ?.let { bitmap -> bitmap.toJpeg().also { bitmap.recycle() } }
    }

    /** La portada del archivo reducida a unos [px] (para listas no hace falta la de 3000 px). */
    private fun embeddedScaled(
        context: Context,
        albumArtUri: AndroidUri,
        px: Int,
    ): ByteArray? {
        val bytes = embedded(context, albumArtUri) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px && bounds.outHeight / (sample * 2) >= px) sample *= 2
        if (sample == 1) return bytes
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return bytes
        return bitmap.toJpeg().also { bitmap.recycle() }
    }

    private fun Bitmap.toJpeg(): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()

    /** La carátula en disco (la busca y la guarda la primera vez); null si la canción no tiene. */
    fun cachedFile(
        context: Context,
        albumArtUri: AndroidUri,
        large: Boolean,
    ): File? {
        val id = songOf(albumArtUri).lastPathSegment ?: return null
        val key = "${id}_${if (large) "l" else "s"}"
        val file = File(File(context.cacheDir, CACHE_DIR), "$key.jpg")
        if (file.isFile && file.length() > 0) return file
        if (key in missing) return null
        val bytes =
            if (large) {
                embedded(context, albumArtUri) ?: thumbnail(context, albumArtUri, LARGE_PX)
            } else {
                thumbnail(context, albumArtUri, SMALL_PX) ?: embeddedScaled(context, albumArtUri, SMALL_PX)
            }
        if (bytes == null) {
            missing += key
            return null
        }
        return runCatching {
            file.parentFile?.mkdirs()
            // Primero a un temporal: si se corta a la mitad no queda una imagen rota
            val temp = File(file.parentFile, "$key.tmp")
            temp.writeBytes(bytes)
            temp.renameTo(file)
            file
        }.getOrNull()
    }

    /** Para Coil: carátulas de canciones del teléfono, de la caché o buscadas una vez. */
    class Fetcher(
        private val context: Context,
        private val uri: AndroidUri,
        private val large: Boolean,
    ) : coil3.fetch.Fetcher {
        override suspend fun fetch(): FetchResult? {
            // null: Coil sigue con el camino normal (y si tampoco hay, queda el ♪)
            val file = cachedFile(context, uri, large) ?: return null
            return SourceFetchResult(
                source = ImageSource(file.toOkioPath(), FileSystem.SYSTEM),
                mimeType = null,
                dataSource = DataSource.DISK,
            )
        }

        class Factory(
            private val context: Context,
        ) : coil3.fetch.Fetcher.Factory<coil3.Uri> {
            override fun create(
                data: coil3.Uri,
                options: Options,
                imageLoader: ImageLoader,
            ): coil3.fetch.Fetcher? {
                val uri = Uri.parse(data.toString())
                if (!isAlbumArt(uri)) return null
                val width = (options.size.width as? Dimension.Pixels)?.px ?: Int.MAX_VALUE
                return Fetcher(context, uri, large = width >= MIN_EMBEDDED_PX)
            }
        }
    }
}
