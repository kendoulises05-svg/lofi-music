package com.kendo.lofi.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.kendo.lofi.data.Titles
import moe.rukamori.archivetune.innertube.models.SongItem

/** Esquema de las canciones de YouTube; el servicio lo cambia por la URL real del audio al reproducir. */
const val YOUTUBE_SCHEME = "lofi-yt"
const val EXTRA_DURATION = "lofi.duration"
const val EXTRA_ALBUM = "lofi.album"

fun youtubeUri(videoId: String) = "$YOUTUBE_SCHEME://$videoId".toUri()

fun SongItem.toMediaItem(): MediaItem =
    MediaItem
        .Builder()
        .setMediaId(id)
        .setUri(youtubeUri(id))
        .setCustomCacheKey(id)
        .setMediaMetadata(
            MediaMetadata
                .Builder()
                .setTitle(Titles.clean(title))
                .setArtist(artists.joinToString(", ") { Titles.cleanArtist(it.name) })
                .setAlbumTitle(album?.name)
                .setArtworkUri(thumbnail.toUri())
                .setDurationMs(duration?.let { it * 1000L })
                .setExtras(
                    Bundle().apply {
                        duration?.let { putInt(EXTRA_DURATION, it) }
                        album?.name?.let { putString(EXTRA_ALBUM, it) }
                    },
                ).build(),
        ).build()

/** Los MediaItem llegan sin URI cuando pasan por el MediaController; se reconstruye desde el mediaId. */
fun MediaItem.withPlayableUri(): MediaItem =
    when {
        localConfiguration != null -> this
        mediaId.startsWith("content://") -> buildUpon().setUri(mediaId.toUri()).build()
        else -> buildUpon().setUri(youtubeUri(mediaId)).setCustomCacheKey(mediaId).build()
    }

/** Canción que agregó la RADIO (para que Sonando muestre ◎ en radio). */
fun MediaItem.markedAsRadio(): MediaItem =
    buildUpon()
        .setMediaMetadata(
            mediaMetadata
                .buildUpon()
                .setExtras((mediaMetadata.extras ?: android.os.Bundle()).apply { putBoolean(RADIO_EXTRA, true) })
                .build(),
        ).build()

val MediaItem.isFromRadio: Boolean get() = mediaMetadata.extras?.getBoolean(RADIO_EXTRA) == true

const val RADIO_EXTRA = "lofi_radio"
