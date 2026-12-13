package com.kendo.lofi.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class Mp4TaggerTest {
    private fun box(
        type: String,
        payload: ByteArray = ByteArray(0),
    ) = ByteBuffer.allocate(8 + payload.size).putInt(8 + payload.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(payload).array()

    @Test
    fun etiquetaUnMp4FragmentadoSinMoverElAudio() {
        val audio = box("moof", ByteArray(40) { it.toByte() }) + box("mdat", ByteArray(100) { (it * 3).toByte() })
        val original = box("ftyp", "M4A ".toByteArray()) + box("moov", box("mvhd", ByteArray(20)) + box("mvex", box("trex", ByteArray(24)))) + audio
        val file = File.createTempFile("lofi", ".m4a").apply { writeBytes(original) }

        assertTrue(Mp4Tagger.tag(file, "Soldier, Poet, King", "The Oh Hellos", "Through the Deep, Dark Valley", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)))

        val tagged = file.readBytes()
        val text = String(tagged, Charsets.ISO_8859_1)
        assertTrue(text.contains("udta") && text.contains("ilst") && text.contains("covr"))
        assertTrue(String(tagged, Charsets.UTF_8).contains("Soldier, Poet, King"))
        // Lo que va después de moov (moof + mdat) queda idéntico
        assertArrayEquals(audio, tagged.copyOfRange(tagged.size - audio.size, tagged.size))
        // moov sigue siendo una caja válida que termina justo donde empieza moof
        val moovStart = 8 + 4
        val moovSize = ByteBuffer.wrap(tagged).getInt(moovStart)
        assertEquals(tagged.size - audio.size, moovStart + moovSize)
        file.delete()
    }

    @Test
    fun noTocaUnMp4NormalConMoovAntesDelAudio() {
        val original = box("ftyp") + box("moov", box("mvhd", ByteArray(20))) + box("mdat", ByteArray(50))
        val file = File.createTempFile("lofi", ".m4a").apply { writeBytes(original) }
        assertFalse(Mp4Tagger.tag(file, "x", "y", null, null))
        assertArrayEquals(original, file.readBytes())
        file.delete()
    }
}
