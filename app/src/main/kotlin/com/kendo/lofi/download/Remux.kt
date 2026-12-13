package com.kendo.lofi.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** El audio no se puede guardar en este teléfono (no sirve reintentar). */
class UnsupportedAudioException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Cambia el «envase» del audio sin tocar el sonido. YouTube da a veces solo WebM (Opus), y Android no deja
 * guardar `audio/webm` como música; el mismo Opus en un .opus (Ogg) sí se acepta y lo leen todas las apps.
 */
object Remux {
    /** Devuelve [output] con el audio de [input]; si no se puede, lanza [UnsupportedAudioException] con el motivo. */
    fun webmToOpus(
        input: File,
        output: File,
    ): File {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw UnsupportedAudioException("Esta canción solo viene en .webm y este Android no la puede guardar")
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.path)
            val track =
                (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS }
                    ?: throw UnsupportedAudioException("Formato de audio no compatible (no es Opus)")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val size = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
            val buffer = ByteBuffer.allocate(maxOf(size, 256 * 1024))
            val info = MediaCodec.BufferInfo()
            output.delete()
            val muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
            try {
                val out = muxer.addTrack(format)
                muxer.start()
                while (true) {
                    val read = extractor.readSampleData(buffer, 0)
                    if (read < 0) break
                    val key = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, read, extractor.sampleTime, key)
                    muxer.writeSampleData(out, buffer, info)
                    extractor.advance()
                }
                muxer.stop()
            } finally {
                muxer.release()
            }
            if (output.length() == 0L) throw UnsupportedAudioException("No se pudo convertir el .webm")
            return output
        } catch (e: IOException) {
            output.delete()
            throw e
        } catch (e: Exception) {
            output.delete()
            throw UnsupportedAudioException("No se pudo convertir el .webm (${e.javaClass.simpleName})", e)
        } finally {
            extractor.release()
        }
    }
}
