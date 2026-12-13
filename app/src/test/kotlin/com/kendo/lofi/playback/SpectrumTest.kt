package com.kendo.lofi.playback

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class SpectrumTest {
    private fun tone(
        hz: Double,
        rate: Int,
        frames: Int,
        channels: Int = 2,
        amp: Double = 0.5,
    ): ByteBuffer {
        val b = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (sin(2 * PI * hz * i / rate) * amp * 32767).toInt().toShort()
            repeat(channels) { b.putShort(v) }
        }
        b.flip()
        return b
    }

    private fun loudest(levels: FloatArray) = levels.indices.maxBy { levels[it] }

    @Test
    fun graves_a_la_izquierda_agudos_a_la_derecha() {
        val bass = SpectrumAnalyzer()
        bass.feed(tone(80.0, 48_000, 1024), 0, C.ENCODING_PCM_16BIT, 2, 48_000)
        val treble = SpectrumAnalyzer()
        treble.feed(tone(8_000.0, 48_000, 1024), 0, C.ENCODING_PCM_16BIT, 2, 48_000)
        val low = loudest(bass.lastLevels)
        val high = loudest(treble.lastLevels)
        assertTrue("80 Hz en barra $low, 8 kHz en barra $high", low < 6 && high > Spectrum.BANDS - 8)
    }

    @Test
    fun silencio_no_levanta_barras() {
        val a = SpectrumAnalyzer()
        val silence = ByteBuffer.allocate(1024 * 4).order(ByteOrder.nativeOrder())
        a.feed(silence, 0, C.ENCODING_PCM_16BIT, 2, 44_100)
        assertTrue(a.lastLevels.all { it == 0f })
    }

    @Test
    fun formatos_raros_no_truenan() {
        val a = SpectrumAnalyzer()
        // 24 bits (no soportado): se ignora sin error
        a.feed(ByteBuffer.allocate(999), 0, C.ENCODING_PCM_24BIT, 2, 48_000)
        // Búfer vacío, a medio cuadro y frecuencia rara
        a.feed(ByteBuffer.allocate(0), 0, C.ENCODING_PCM_16BIT, 2, 48_000)
        a.feed(ByteBuffer.allocate(3), 0, C.ENCODING_PCM_16BIT, 2, 48_000)
        a.feed(tone(440.0, 8_000, 3000, channels = 1), 0, C.ENCODING_PCM_16BIT, 1, 8_000)
        a.feed(tone(440.0, 192_000, 3000, channels = 6), 0, C.ENCODING_PCM_16BIT, 6, 192_000)
        assertTrue(a.lastLevels.all { it in 0f..1f })
    }

    @Test
    fun float_igual_que_16_bits() {
        val rate = 44_100
        val f = ByteBuffer.allocate(1024 * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until 1024) f.putFloat((sin(2 * PI * 1000.0 * i / rate) * 0.5).toFloat())
        f.flip()
        val a = SpectrumAnalyzer()
        a.feed(f, 0, C.ENCODING_PCM_FLOAT, 1, rate)
        val b = SpectrumAnalyzer()
        b.feed(tone(1000.0, rate, 1024, channels = 1), 0, C.ENCODING_PCM_16BIT, 1, rate)
        assertEquals(loudest(a.lastLevels), loudest(b.lastLevels))
    }
}
