package com.kendo.lofi.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test
    fun colorDelMesSeConserva() {
        val look = Appearance.parse("""{"lofitema": 2, "nombre": "XMB del mes", "style": "xmb", "variant": "mes"}""").getOrThrow()
        assertEquals("xmb", look.style)
        assertEquals("mes", look.variant)
    }

    @Test
    fun versionUnoPasaACtos() {
        // Un .lofitema de 1.16 con el estilo Lofi y colores propios
        val v1 = """{"lofitema": 1, "nombre": "Mi noche", "style": "lofi", "variant": "amoled", "effects": ["grano", "cursor"],
            "custom": {"on": true, "bg": "#000000", "tx": "#ffffff", "ac": "#f2b57a", "ac2": "#e8a0b4"}}"""
        val look = Appearance.parse(v1).getOrThrow()
        assertEquals("ctos", look.style)
        assertEquals(Mode.AMOLED, look.mode)
        assertEquals("#f2b57a", look.accent?.hex())
        // «grano» ya no existe; «cursor» sí es de ctOS
        assertEquals(setOf(Effect.CURSOR), look.effects)
    }

    @Test
    fun variantesDesconocidasTomanLaPrimera() {
        val look = Appearance.parse("""{"lofitema": 2, "style": "ctos", "variant": "no-existe"}""").getOrThrow()
        assertEquals("ctos", look.variant)
        assertNull(look.accent)
    }

    @Test
    fun noEsLofitema() {
        assertTrue(Appearance.parse("hola").isFailure)
        assertTrue(Appearance.parse("{}").isFailure)
    }

    @Test
    fun dosColoresYFondoSeGuardan() {
        val look =
            Appearance(
                name = "Mío",
                style = "xmb",
                variant = "mes",
                accent = androidx.compose.ui.graphics.Color(0xFF3D8BFF),
                accent2 = androidx.compose.ui.graphics.Color(0xFFFF4FD8),
                waves = XmbWave.PSP,
            )
        val back = Appearance.parse(look.toFileText()).getOrThrow()
        assertTrue(back.sameLook(look))
        assertEquals(XmbWave.PSP, back.waves)
    }

    @Test
    fun segundoColorSinPrimeroSeIgnoraYFondoDesconocidoEsPs3() {
        val look = Appearance.parse("""{"lofitema": 2, "style": "xmb", "accent2": "#ff4fd8", "ondas": "ps9"}""").getOrThrow()
        assertNull(look.accent2)
        assertEquals(XmbWave.PS3, look.waves)
    }
}
