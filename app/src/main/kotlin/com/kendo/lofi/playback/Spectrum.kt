package com.kendo.lofi.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Lo que suena, partido por frecuencias (graves a la izquierda), para el visualizador.
 *
 * Sale del mismo audio que ya decodificó el reproductor (YouTube, teléfono o descargas): no pide
 * permiso de micrófono. Cada pedazo se guarda con su tiempo y la pantalla muestra el que está
 * sonando en ese instante, no el que acaba de entrar al búfer (si no, iría medio segundo adelantado).
 * Solo se calcula mientras alguien lo está viendo ([watch]).
 */
object Spectrum {
    const val BANDS = 28
    private const val RING = 256

    /** Más de esto sin un pedazo nuevo cerca de lo que suena = silencio (o pausa). */
    private const val STALE_US = 250_000L

    private val watchers = java.util.concurrent.atomic.AtomicInteger(0)
    internal val wanted get() = watchers.get() > 0

    private val lock = Any()
    private val pts = LongArray(RING)
    private val bands = Array(RING) { FloatArray(BANDS) }
    private var head = 0
    private var count = 0

    @Volatile private var clockUs = C.TIME_UNSET

    @Volatile private var clockAt = 0L

    /** La pantalla que muestra el visualizador avisa que lo está viendo; devuelve con qué dejar de verlo. */
    fun watch(): () -> Unit {
        watchers.incrementAndGet()
        var done = false
        return {
            if (!done) {
                done = true
                if (watchers.decrementAndGet() <= 0) clear()
            }
        }
    }

    /**
     * Llena [out] con lo que suena ahora (0–1 por banda). false si no hay nada que mostrar
     * (pausa, silencio, cargando o recién saltó): entonces las barras deben bajar.
     */
    fun current(
        playing: Boolean,
        out: FloatArray,
    ): Boolean {
        // En pausa el reloj se queda quieto y el último pedazo seguiría «sonando»: las barras se congelaban
        if (!playing) return false
        val clock = clockUs
        if (clock == C.TIME_UNSET) return false
        // Entre dos lecturas del reproductor (~10 ms) se avanza con el reloj, sin pasarse
        val ahead = min((SystemClock.elapsedRealtimeNanos() - clockAt) / 1000, 100_000L)
        val now = clock + ahead
        synchronized(lock) {
            for (k in 0 until count) {
                val i = (head - 1 - k + RING) % RING
                if (pts[i] <= now) {
                    if (now - pts[i] > STALE_US) return false
                    // Entre este pedazo y el que sigue se mezcla según el tiempo: sin escalones entre ventanas
                    val j = (i + 1) % RING
                    if (k > 0 && pts[j] > pts[i]) {
                        val t = ((now - pts[i]).toFloat() / (pts[j] - pts[i])).coerceIn(0f, 1f)
                        val a = bands[i]
                        val b = bands[j]
                        for (n in 0 until BANDS) out[n] = a[n] + (b[n] - a[n]) * t
                    } else {
                        bands[i].copyInto(out)
                    }
                    return true
                }
            }
        }
        return false
    }

    internal fun clock(positionUs: Long) {
        if (positionUs == AudioSink.CURRENT_POSITION_NOT_SET) return
        clockUs = positionUs
        clockAt = SystemClock.elapsedRealtimeNanos()
    }

    internal fun push(
        timeUs: Long,
        levels: FloatArray,
    ) = synchronized(lock) {
        // Si el tiempo se fue para atrás (otra canción sin flush), lo anterior ya no sirve
        if (count > 0 && timeUs < pts[(head - 1 + RING) % RING]) count = 0
        levels.copyInto(bands[head])
        pts[head] = timeUs
        head = (head + 1) % RING
        count = min(count + 1, RING)
    }

    internal fun clear() {
        synchronized(lock) { count = 0 }
        clockUs = C.TIME_UNSET
    }
}

/** Envuelve la salida de audio del reproductor para pasarle una copia del PCM a [Spectrum]. */
class SpectrumSink(
    sink: AudioSink,
) : ForwardingAudioSink(sink) {
    private var encoding = C.ENCODING_INVALID
    private var channels = 0
    private var rate = 0
    private var lastPts = C.TIME_UNSET
    private val analyzer = SpectrumAnalyzer()

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val f = config.format
        if (f.sampleMimeType == MimeTypes.AUDIO_RAW && f.channelCount > 0 && f.sampleRate > 0) {
            encoding = f.pcmEncoding
            channels = f.channelCount
            rate = f.sampleRate
        } else {
            encoding = C.ENCODING_INVALID
        }
        analyzer.restart()
        super.configure(config)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        // El mismo búfer vuelve si la salida no lo tomó completo: solo se analiza la primera vez
        if (presentationTimeUs != lastPts) {
            lastPts = presentationTimeUs
            if (Spectrum.wanted && encoding != C.ENCODING_INVALID) {
                // Un error aquí nunca debe tumbar la música
                runCatching { analyzer.feed(buffer.duplicate().order(ByteOrder.nativeOrder()), presentationTimeUs, encoding, channels, rate) }
            }
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long = super.getCurrentPositionUs(sourceEnded).also(Spectrum::clock)

    override fun flush() {
        lastPts = C.TIME_UNSET
        analyzer.restart()
        Spectrum.clear()
        super.flush()
    }

    override fun reset() {
        lastPts = C.TIME_UNSET
        analyzer.restart()
        Spectrum.clear()
        super.reset()
    }
}

/** Junta muestras en ventanas de 1024, saca la FFT y la resume en [Spectrum.BANDS] barras. */
internal class SpectrumAnalyzer {
    private val window = FloatArray(N)
    private var filled = 0
    private var windowStartUs = C.TIME_UNSET
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val levels = FloatArray(Spectrum.BANDS)

    /** Las barras de la última ventana (para las pruebas). */
    internal val lastLevels: FloatArray get() = levels
    private var edgesRate = 0
    private val edges = IntArray(Spectrum.BANDS + 1)

    fun restart() {
        filled = 0
        windowStartUs = C.TIME_UNSET
    }

    fun feed(
        data: ByteBuffer,
        ptsUs: Long,
        encoding: Int,
        channels: Int,
        rate: Int,
    ) {
        val bytesPerSample =
            when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_FLOAT -> 4
                else -> return
            }
        val frameBytes = bytesPerSample * channels
        val frames = data.remaining() / frameBytes
        if (frames <= 0) return
        if (rate != edgesRate) buildEdges(rate)
        var frame = 0
        val start = data.position()
        while (frame < frames) {
            if (filled == 0) windowStartUs = ptsUs + frame * 1_000_000L / rate
            var sum = 0f
            val base = start + frame * frameBytes
            for (c in 0 until channels) {
                val at = base + c * bytesPerSample
                sum += if (bytesPerSample == 2) data.getShort(at) / 32768f else data.getFloat(at)
            }
            window[filled++] = sum / channels
            frame++
            if (filled == N) {
                analyze()
                // Se marca a la mitad de la ventana: es lo que más se oye de ella
                Spectrum.push(windowStartUs + N / 2 * 1_000_000L / rate, levels)
                // Ventanas encimadas a la mitad: el doble de lecturas por segundo, barras más fluidas
                window.copyInto(window, 0, HOP, N)
                filled = N - HOP
                windowStartUs += HOP * 1_000_000L / rate
            }
        }
    }

    private fun buildEdges(rate: Int) {
        edgesRate = rate
        val lo = 40.0
        val hi = min(16_000.0, rate / 2.0 * 0.95)
        var prev = 1
        for (b in 0..Spectrum.BANDS) {
            val f = lo * (hi / lo).pow(b.toDouble() / Spectrum.BANDS)
            // Cada barra con al menos un punto de la FFT, y siempre hacia adelante
            val bin = max(prev + if (b == 0) 0 else 1, (f * N / rate).toInt()).coerceAtMost(N / 2)
            edges[b] = bin
            prev = bin
        }
    }

    private fun analyze() {
        for (i in 0 until N) {
            re[i] = window[i] * HANN[i]
            im[i] = 0f
        }
        fft(re, im)
        for (b in 0 until Spectrum.BANDS) {
            val from = edges[b]
            val to = max(edges[b + 1], from + 1).coerceAtMost(N / 2)
            var peak = 0f
            for (k in from until to) {
                val p = re[k] * re[k] + im[k] * im[k]
                if (p > peak) peak = p
            }
            // Escala: un tono a todo volumen ≈ 0 dB. Los agudos pesan menos en la música: se les ayuda un poco
            val mag = kotlin.math.sqrt(peak) / (N / 4f)
            val db = 20f * log10(mag + 1e-9f) + b * 0.5f
            levels[b] = ((db + FLOOR_DB) / (FLOOR_DB - 6f)).coerceIn(0f, 1f)
        }
    }

    companion object {
        const val N = 1024
        private const val HOP = N / 2
        private const val FLOOR_DB = 54f
        private val HANN = FloatArray(N) { (0.5 - 0.5 * cos(2.0 * PI * it / (N - 1))).toFloat() }
        private val COS = FloatArray(N / 2) { cos(-2.0 * PI * it / N).toFloat() }
        private val SIN = FloatArray(N / 2) { sin(-2.0 * PI * it / N).toFloat() }

        /** FFT radix-2 en su lugar (N potencia de 2). */
        internal fun fft(
            re: FloatArray,
            im: FloatArray,
        ) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j xor bit
                if (i < j) {
                    val tr = re[i]
                    re[i] = re[j]
                    re[j] = tr
                    val ti = im[i]
                    im[i] = im[j]
                    im[j] = ti
                }
            }
            var len = 2
            while (len <= n) {
                val half = len / 2
                val step = n / len
                var i = 0
                while (i < n) {
                    for (k in 0 until half) {
                        val wr = COS[k * step]
                        val wi = SIN[k * step]
                        val a = i + k
                        val b = a + half
                        val xr = re[b] * wr - im[b] * wi
                        val xi = re[b] * wi + im[b] * wr
                        re[b] = re[a] - xr
                        im[b] = im[a] - xi
                        re[a] += xr
                        im[a] += xi
                    }
                    i += len
                }
                len = len shl 1
            }
        }
    }
}

/** Los de siempre, pero la salida de audio pasa por [SpectrumSink]. */
class SpectrumRenderers(
    context: android.content.Context,
) : androidx.media3.exoplayer.DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: android.content.Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink? = super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)?.let(::SpectrumSink)
}
