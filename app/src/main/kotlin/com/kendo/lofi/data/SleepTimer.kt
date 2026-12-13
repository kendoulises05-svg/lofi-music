package com.kendo.lofi.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** DORMIR: pausa la música en 15/30/60 min o al terminar la canción (como lofi de terminal). */
object SleepTimer {
    sealed interface Mode {
        data object Off : Mode

        data class Minutes(val minutes: Int, val deadlineMs: Long) : Mode

        data object EndOfSong : Mode
    }

    private val mutableMode = MutableStateFlow<Mode>(Mode.Off)
    val mode: StateFlow<Mode> = mutableMode.asStateFlow()

    /** Apagado → 15 → 30 → 60 min → al terminar → apagado. */
    fun cycle(): Mode {
        val next =
            when (val m = mutableMode.value) {
                Mode.Off -> minutes(15)
                is Mode.Minutes ->
                    when (m.minutes) {
                        15 -> minutes(30)
                        30 -> minutes(60)
                        else -> Mode.EndOfSong
                    }
                Mode.EndOfSong -> Mode.Off
            }
        mutableMode.value = next
        return next
    }

    fun off() {
        mutableMode.value = Mode.Off
    }

    private fun minutes(n: Int) = Mode.Minutes(n, System.currentTimeMillis() + n * 60_000L)
}
