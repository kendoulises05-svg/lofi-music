package com.kendo.lofi.download

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.io.File

/** Un lugar donde guardar: la memoria del teléfono o la tarjeta SD. */
data class MusicVolume(
    val name: String,
    val label: String,
    val freeBytes: Long?,
)

/**
 * Las carpetas de Música/ en la memoria y en la SD, para el explorador propio de descargas
 * (lienzo fila 15: «árbol»). Android solo deja guardar audio dentro de Música/ sin permisos especiales.
 */
object MusicFolders {
    /** Memoria primero, luego la SD (si está puesta). */
    fun volumes(context: Context): List<MusicVolume> {
        val names =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.getExternalVolumeNames(context).sortedBy { it != MediaStore.VOLUME_EXTERNAL_PRIMARY }
            } else {
                listOf("external_primary")
            }
        return names.map { MusicVolume(it, if (it == "external_primary") "memoria" else "SD", root(context, it)?.let(::free)) }
    }

    /** Carpeta raíz del volumen (para el espacio libre y las carpetas vacías). */
    private fun root(
        context: Context,
        volume: String,
    ): File? {
        if (volume == "external_primary") {
            @Suppress("DEPRECATION")
            return Environment.getExternalStorageDirectory()
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return context.getSystemService(StorageManager::class.java)?.storageVolumes?.firstOrNull { it.mediaStoreVolumeName == volume }?.directory
    }

    private fun free(dir: File) = runCatching { StatFs(dir.path).availableBytes }.getOrNull()

    /**
     * Carpetas dentro de Música/ ("Lofi", "Lofi/Canciones"…) con cuántas canciones tiene cada una.
     * Sale de MediaStore y, si se puede leer, también de las carpetas vacías del disco.
     */
    fun tree(
        context: Context,
        volume: String,
    ): Map<String, Int> {
        val counts = sortedMapOf<String, Int>(String.CASE_INSENSITIVE_ORDER)
        fun addWithParents(path: String) {
            val parts = path.split('/').filter(String::isNotBlank)
            for (i in 1..parts.size) counts.putIfAbsent(parts.take(i).joinToString("/"), 0)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.query(
                    MediaStore.Audio.Media.getContentUri(volume),
                    arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf("${Environment.DIRECTORY_MUSIC}/%"),
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val path = cursor.getString(0).removePrefix("${Environment.DIRECTORY_MUSIC}/").trim('/')
                        if (path.isEmpty()) continue
                        addWithParents(path)
                        counts[path] = counts.getValue(path) + 1
                    }
                }
            }
        }
        // Carpetas vacías (p. ej. recién creadas con otra app): solo si Android deja listarlas
        root(context, volume)?.let { File(it, Environment.DIRECTORY_MUSIC) }?.let { music ->
            runCatching {
                music.walkTopDown().maxDepth(4).filter { it.isDirectory && it != music && !it.name.startsWith(".") }.forEach {
                    addWithParents(it.relativeTo(music).path)
                }
            }
        }
        return counts
    }

    fun formatFree(bytes: Long?) =
        when {
            bytes == null -> null
            bytes >= 1L shl 30 -> "${bytes / (1L shl 30)} GB libres"
            else -> "${bytes / (1L shl 20)} MB libres"
        }
}
