package com.kendo.lofi.local

import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.kendo.lofi.data.MyPlaylists
import com.kendo.lofi.download.Downloads
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Detalles de un archivo para "información". */
data class FileInfo(
    val name: String,
    val sizeBytes: Long,
    val mime: String?,
)

/** Borrar archivos del teléfono y leer sus datos (MediaStore o carpetas elegidas). */
object LocalFiles {
    private const val TAG = "LocalFiles"

    private fun Uri.isMediaStore() = authority == MediaStore.AUTHORITY

    suspend fun info(
        context: Context,
        uri: String,
    ): FileInfo? =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(uri.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (!c.moveToFirst()) return@use null
                    FileInfo(c.getString(0).orEmpty(), c.getLong(1), context.contentResolver.getType(uri.toUri()))
                }
            }.getOrNull()
        }

    suspend fun totalSize(
        context: Context,
        uris: List<String>,
    ): Long = uris.sumOf { info(context, it)?.sizeBytes ?: 0L }

    /**
     * Android 11+: los archivos de MediaStore que no creó la app se borran con el diálogo del sistema.
     * Devuelve ese pedido (o null si no hace falta o el teléfono es más viejo).
     */
    fun deleteRequest(
        context: Context,
        uris: List<String>,
    ): PendingIntent? {
        val media = uris.map { it.toUri() }.filter { it.isMediaStore() }
        if (media.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return MediaStore.createDeleteRequest(context.contentResolver, media)
    }

    /**
     * Borra lo que no necesita el diálogo del sistema: archivos de carpetas elegidas y, en Android
     * viejo, los de MediaStore. Devuelve cuántos no se pudieron borrar.
     */
    suspend fun deleteDirect(
        context: Context,
        uris: List<String>,
        mediaAlreadyDeleted: Boolean,
    ): Int =
        withContext(Dispatchers.IO) {
            uris.count { raw ->
                val uri = raw.toUri()
                val ok =
                    runCatching {
                        when {
                            uri.isMediaStore() && mediaAlreadyDeleted -> true
                            uri.isMediaStore() -> context.contentResolver.delete(uri, null, null) > 0
                            else -> DocumentsContract.deleteDocument(context.contentResolver, uri)
                        }
                    }.onFailure { Timber.tag(TAG).w(it, "No se pudo borrar %s", raw) }.getOrDefault(false)
                !ok
            }
        }

    /** Después de borrar: fuera de Mis playlists y de descargas, y se vuelve a leer el teléfono. */
    suspend fun afterDelete(
        context: Context,
        uris: List<String>,
    ) {
        MyPlaylists.removeSongs(uris.toSet())
        Downloads.forget(uris)
        LocalMusic.refresh(context)
    }
}
