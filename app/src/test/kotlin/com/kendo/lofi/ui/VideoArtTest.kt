package com.kendo.lofi.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoArtTest {
    @Test
    fun reconoce_miniaturas_de_video() {
        assertEquals("aqjkwr30bco", VideoArt.videoId("https://i.ytimg.com/vi/aqjkwr30bco/hqdefault.jpg?sqp=-oaymw&rs=AOn4"))
        assertEquals("PLkCVC-E9LI", VideoArt.videoId("https://i9.ytimg.com/vi_webp/PLkCVC-E9LI/sddefault.webp"))
    }

    @Test
    fun no_toca_lo_demas() {
        assertNull(VideoArt.videoId("https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"))
        assertNull(VideoArt.videoId("content://media/external/audio/albumart/12"))
        assertNull(VideoArt.videoId(null))
        assertNull(VideoArt.videoId("https://i.ytimg.com/vi/corto/hqdefault.jpg"))
    }

    @Test
    fun calidad_segun_tamano() {
        assertEquals(listOf("https://i.ytimg.com/vi/aqjkwr30bco/mqdefault.jpg"), VideoArt.candidates("aqjkwr30bco", 120))
        assertEquals("https://i.ytimg.com/vi/aqjkwr30bco/maxresdefault.jpg", VideoArt.candidates("aqjkwr30bco", 720).first())
        // Tamaño desconocido (0): la mejor
        assertEquals(3, VideoArt.candidates("aqjkwr30bco", 0).size)
    }
}
