package com.kendo.lofi.download

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Escribe título, artista, álbum y carátula en un .m4a (etiquetas estilo iTunes: moov/udta/meta/ilst),
 * que leen los reproductores de Android. Solo toca el archivo cuando es seguro: si es MP4 fragmentado
 * (el de YouTube) o si `moov` va después de los datos; así no cambia ninguna posición del audio.
 */
object Mp4Tagger {
    private data class Box(
        val type: String,
        val start: Int,
        val headerSize: Int,
        val size: Int,
    ) {
        val end get() = start + size
    }

    /** true si escribió las etiquetas; false si el archivo no se pudo etiquetar sin riesgo. */
    fun tag(
        file: File,
        title: String,
        artist: String,
        album: String?,
        coverJpeg: ByteArray?,
        /** Género (Last.fm): así otras apps de música también lo agrupan. */
        genre: String? = null,
    ): Boolean {
        val bytes = file.readBytes()
        val top = boxes(bytes, 0, bytes.size) ?: return false
        val moov = top.firstOrNull { it.type == "moov" } ?: return false
        val children = boxes(bytes, moov.start + moov.headerSize, moov.end) ?: return false
        val fragmented = children.any { it.type == "mvex" }
        val moovAfterData = top.filter { it.type == "mdat" }.all { it.end <= moov.start }
        if (!fragmented && !moovAfterData) return false

        val ilst =
            box(
                "ilst",
                buildList {
                    add(textItem("©nam", title))
                    if (artist.isNotBlank()) add(textItem("©ART", artist))
                    if (!album.isNullOrBlank()) add(textItem("©alb", album))
                    if (!genre.isNullOrBlank()) add(textItem("©gen", genre))
                    coverJpeg?.let { add(dataItem("covr", 13, it)) } // 13 = JPEG
                }.fold(ByteArray(0), ByteArray::plus),
            )
        val hdlr =
            box(
                "hdlr",
                ByteArray(8) + "mdirappl".toByteArray(Charsets.US_ASCII) + ByteArray(8) + ByteArray(1),
            )
        val meta = box("meta", ByteArray(4) + hdlr + ilst) // full box: versión y flags en 0
        val udta = box("udta", meta)

        // moov nuevo: sus hijos sin el udta viejo + el nuevo
        val body = ByteArrayOutputStream()
        children.filter { it.type != "udta" }.forEach { body.write(bytes, it.start, it.size) }
        body.write(udta)
        val newMoov = box("moov", body.toByteArray())

        val out = ByteArrayOutputStream(bytes.size + newMoov.size)
        out.write(bytes, 0, moov.start)
        out.write(newMoov)
        out.write(bytes, moov.end, bytes.size - moov.end)
        file.writeBytes(out.toByteArray())
        return true
    }

    private fun textItem(
        type: String,
        text: String,
    ) = dataItem(type, 1, text.toByteArray(Charsets.UTF_8)) // 1 = UTF-8

    private fun dataItem(
        type: String,
        dataType: Int,
        payload: ByteArray,
    ) = box(type, box("data", ByteBuffer.allocate(8).putInt(dataType).putInt(0).array() + payload))

    private fun box(
        type: String,
        payload: ByteArray,
    ): ByteArray =
        ByteBuffer
            .allocate(8 + payload.size)
            .putInt(8 + payload.size)
            .put(type.toByteArray(Charsets.ISO_8859_1))
            .put(payload)
            .array()

    /** Cajas entre [from] y [to]; null si la estructura no cuadra (archivo raro: no se toca). */
    private fun boxes(
        bytes: ByteArray,
        from: Int,
        to: Int,
    ): List<Box>? {
        val result = mutableListOf<Box>()
        var pos = from
        val buffer = ByteBuffer.wrap(bytes)
        while (pos + 8 <= to) {
            var size = buffer.getInt(pos).toLong() and 0xFFFFFFFFL
            val type = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
            var header = 8
            when (size) {
                0L -> size = (to - pos).toLong()
                1L -> {
                    if (pos + 16 > to) return null
                    size = buffer.getLong(pos + 8)
                    header = 16
                }
            }
            if (size < header || pos + size > to) return null
            result += Box(type, pos, header, size.toInt())
            pos += size.toInt()
        }
        return if (pos == to) result else null
    }
}
