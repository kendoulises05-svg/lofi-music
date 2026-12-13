package com.kendo.lofi.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Género y mood de lo que suena; lo calcula el servicio y lo lee la interfaz (mismo proceso). */
object NowPlayingInfo {
    private val mutableMood = MutableStateFlow<Pair<String, TrackMood>?>(null)
    val mood: StateFlow<Pair<String, TrackMood>?> = mutableMood.asStateFlow()

    private val mutableFadingFrom = MutableStateFlow<String?>(null)

    /** Mientras dura la transición suave: la canción que se va apagando (título · artista). */
    val fadingFrom: StateFlow<String?> = mutableFadingFrom.asStateFlow()

    fun setFadingFrom(text: String?) {
        mutableFadingFrom.value = text
    }

    fun set(
        mediaId: String,
        mood: TrackMood,
    ) {
        mutableMood.value = mediaId to mood
    }
}
