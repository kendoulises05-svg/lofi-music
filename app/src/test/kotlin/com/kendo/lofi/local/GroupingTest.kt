package com.kendo.lofi.local

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupingTest {
    @Test
    fun mismoNombreConDiferenciasMinimas() {
        assertEquals(sameNameKey("Yuragi"), sameNameKey("yuragi"))
        assertEquals(sameNameKey(" Angel Eyes"), sameNameKey("Angel  Eyes "))
        assertEquals(sameNameKey("Beyoncé"), sameNameKey("Beyonce"))
    }

    @Test
    fun artistaPrincipal() {
        assertEquals("J. Cole", primaryArtist("J. Cole, Kendrick Lamar"))
        assertEquals("J. Cole", primaryArtist("J. Cole feat. 21 Savage"))
        assertEquals("Tyler, The Creator", primaryArtist("Tyler, The Creator"))
        assertEquals("Tyler, The Creator", primaryArtist("Tyler, The Creator, Kali Uchis"))
        assertEquals("AC/DC", primaryArtist("AC/DC"))
        // «&» solo separa si el primero también está solo
        assertEquals("Mumford & Sons", primaryArtist("Mumford & Sons", setOf(sameNameKey("J. Cole"))))
        assertEquals("J. Cole", primaryArtist("J. Cole & Lil Baby", setOf(sameNameKey("J. Cole"))))
        assertEquals("Desconocido", primaryArtist(""))
    }
}
