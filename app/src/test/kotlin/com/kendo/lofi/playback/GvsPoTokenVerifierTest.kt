package com.kendo.lofi.playback

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.morideobfuscator.youtubei.YoutubeiException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GvsPoTokenVerifierTest {
    private val url = "https://rr1---sn-x.googlevideo.com/videoplayback?pot=old&n=abc".toHttpUrl()
    private var generation = 1L
    private val replaced = mutableListOf<Long>()

    private fun verifier(status: (String?) -> Int?) =
        GvsPoTokenVerifier(
            maxMinterAttempts = 2,
            replaceMinter = { replaced += it; generation++ },
            probeStatus = { probed, _, _ -> status(probed.queryParameter("pot")) },
        )

    private val mint: suspend () -> MintedGvsPoTokens = { MintedGvsPoTokens("video$generation", "session$generation", generation) }

    @Test
    fun usaElDeLaCancionSiSirve() =
        runBlocking {
            val result = verifier { 206 }.verify(url, 5_000_000, mint)
            assertEquals(GvsPoTokenBinding.VIDEO, result.binding)
            assertEquals("video1", result.url.queryParameter("pot"))
        }

    @Test
    fun pasaAlDeSesionSiElDeLaCancionDa403() =
        runBlocking {
            val result = verifier { if (it!!.startsWith("video")) 403 else 206 }.verify(url, 5_000_000, mint)
            assertEquals(GvsPoTokenBinding.SESSION, result.binding)
            assertTrue(replaced.isEmpty())
        }

    @Test
    fun cambiaDeGeneradorSiAmbosDan403() =
        runBlocking {
            val result = verifier { if (it!!.endsWith("1")) 403 else 206 }.verify(url, 5_000_000, mint)
            assertEquals(listOf(1L), replaced)
            assertEquals("video2", result.url.queryParameter("pot"))
        }

    @Test
    fun siNingunoSirveFallaCon403() =
        runBlocking {
            try {
                verifier { 403 }.verify(url, 5_000_000, mint)
                fail("debía fallar")
            } catch (e: YoutubeiException) {
                assertEquals(403, e.httpStatus)
            }
        }

    @Test
    fun sinRespuestaNoBloquea() =
        runBlocking {
            val result = verifier { null }.verify(url, 5_000_000, mint)
            assertEquals(GvsPoTokenBinding.VIDEO, result.binding)
        }

    @Test
    fun recuerdaElQueSirvio() =
        runBlocking {
            var probes = 0
            val v = verifier { probes++; if (it!!.startsWith("video")) 403 else 206 }
            v.verify(url, 5_000_000, mint)
            val before = probes
            assertEquals(GvsPoTokenBinding.SESSION, v.verify(url, 5_000_000, mint).binding)
            assertEquals(before, probes)
        }
}
