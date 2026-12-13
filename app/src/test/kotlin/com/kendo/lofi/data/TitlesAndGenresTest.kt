package com.kendo.lofi.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitlesAndGenresTest {
    @Test
    fun limpiaRuidoDeYouTube() {
        assertEquals("EARFQUAKE", Titles.clean("EARFQUAKE (Official Video)"))
        assertEquals("The Night We Met", Titles.clean("The Night We Met [Official Audio]"))
        assertEquals("Vida En El Espejo", Titles.clean("Vida En El Espejo (Letra)"))
        assertEquals("Soldier, Poet, King", Titles.clean("Soldier, Poet, King | Official Video"))
        assertEquals("night is young", Titles.clean("night is young"))
        assertEquals("glass beach", Titles.cleanArtist("glass beach - Topic"))
    }

    @Test
    fun clasificaGeneroYMood() {
        val shoegaze = Genres.classify(listOf("shoegaze" to 100, "dream pop" to 80, "sad" to 40))
        assertEquals("Shoegaze", shoegaze.genre)
        assertTrue(shoegaze.moods.toString(), "Melancolía" in shoegaze.moods)

        val rap = Genres.classify(listOf("seen live" to 100, "hip hop" to 90, "rap" to 60))
        assertEquals("Hip-Hop", rap.genre)
        assertTrue(rap.moods.toString(), "Rap & Beats" in rap.moods)

        assertEquals(Genres.UNKNOWN, Genres.classify(emptyList()).genre)
    }
}
