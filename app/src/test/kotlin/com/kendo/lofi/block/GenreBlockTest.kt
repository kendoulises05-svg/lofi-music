package com.kendo.lofi.block

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El bloqueo se prueba solo con nombres (nunca reproduciendo esos géneros). */
class GenreBlockTest {
    @Test
    fun bloqueaArtistasDeGenerosProhibidos() {
        listOf("Peso Pluma", "Natanael Cano", "Fuerza Regida", "Bad Bunny", "Karol G", "Banda MS", "Grupo Firme")
            .forEach { assertTrue(it, GenreBlock.isBlockedArtist(it)) }
        assertTrue(GenreBlock.isBlockedArtist("Peso Pluma, Natanael Cano"))
    }

    @Test
    fun bloqueaPalabrasEnTitulos() {
        assertTrue(GenreBlock.hasBlockedKeyword("Corridos Tumbados 2026"))
        assertTrue(GenreBlock.hasBlockedKeyword("Mix de Reggaetón"))
        assertTrue(GenreBlock.isBlockedCategory("Música mexicana"))
    }

    @Test
    fun noBloqueaTusArtistas() {
        listOf(
            "yuragi", "glass beach", "samlrc", "Porter Robinson", "Tyler, The Creator", "JVKE",
            "Lord Huron", "Sleep Casino", "The Oh Hellos", "Haven't Thought",
        ).forEach {
            assertFalse(it, GenreBlock.isBlockedArtist(it))
            assertFalse(it, GenreBlock.hasBlockedKeyword(it))
        }
        assertFalse(GenreBlock.matches("night is young", listOf("yuragi"), listOf("nightlife")))
    }

    @Test
    fun cumbiaYBachataSePermiten() {
        listOf("Los Ángeles Azules", "Aventura", "Romeo Santos", "Grupo 5").forEach {
            assertFalse(it, GenreBlock.isBlockedArtist(it))
        }
        assertFalse(GenreBlock.hasBlockedKeyword("Cumbia sonidera"))
        assertFalse(GenreBlock.hasBlockedKeyword("Bachata"))
        assertFalse(GenreBlock.isBlockedTag("cumbia"))
        assertFalse(GenreBlock.isBlockedTag("bachata"))
    }

    @Test
    fun invitadosEnElTitulo() {
        // El artista principal no está bloqueado, pero el invitado sí
        assertTrue(GenreBlock.matches("Tormenta (con Bad Bunny)", listOf("Gorillaz")))
        assertTrue(GenreBlock.matches("Algo (feat. Peso Pluma)", listOf("Alguien")))
        assertTrue(GenreBlock.matches("Algo [ft. Karol G & Feid]", listOf("Alguien")))
        assertTrue(GenreBlock.matches("Algo feat. Feid", listOf("Alguien")))
        // Invitados que no están bloqueados no cambian nada
        assertFalse(GenreBlock.matches("4:44 (Feat. Tyler, The Creator)", listOf("B33FY BRUH")))
        assertFalse(GenreBlock.matches("After The Storm (con Tyler, The Creator y Bootsy Collins)", listOf("Kali Uchis")))
        assertEquals(listOf("Bad Bunny"), GenreBlock.featuredArtists("Tormenta (con Bad Bunny)"))
    }
}
