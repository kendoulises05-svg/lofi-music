package com.kendo.lofi.playback

import java.util.concurrent.atomic.AtomicInteger

/**
 * Ganchos para las pruebas de la versión de depuración (`src/debug`, DebugReceiver).
 * En la versión de uso nadie los cambia: se quedan en 0 y no hacen nada.
 */
object TestHooks {
    /** Cuántas respuestas del servidor de audio se cambian por un 403 a propósito. */
    val forcedForbidden = AtomicInteger(0)

    /** Toma un 403 a propósito si queda alguno. */
    fun takeForcedForbidden(): Boolean = forcedForbidden.getAndUpdate { if (it > 0) it - 1 else 0 } > 0
}
