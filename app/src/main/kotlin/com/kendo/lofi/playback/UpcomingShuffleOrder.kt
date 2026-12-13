package com.kendo.lofi.playback

import androidx.media3.common.C
import androidx.media3.exoplayer.source.ShuffleOrder
import kotlin.random.Random

/**
 * Orden de ALEATORIO que nunca deja canciones atrás.
 *
 * El de ExoPlayer (`DefaultShuffleOrder`) mete lo que se agrega (la radio, «agregar a la cola») en
 * cualquier lugar del orden, también ANTES de la que suena: esas ya no suenan y, al llegar al final del
 * orden, la música se detenía aunque la cola tuviera más. Aquí:
 * - lo agregado al final va revuelto entre lo que FALTA por sonar;
 * - lo agregado justo después de la actual («reproducir siguiente») va de verdad después de ella;
 * - [startingAt] arma un orden que empieza por la que suena (al activar aleatorio o poner otra cola).
 *
 * [current] es la canción que suena (índice en la cola), leída en el hilo de la app.
 */
class UpcomingShuffleOrder private constructor(
    private val shuffled: IntArray,
    private val current: () -> Int,
    private val random: Random,
) : ShuffleOrder {
    private val positionOf = IntArray(shuffled.size).also { positions -> shuffled.forEachIndexed { pos, index -> positions[index] = pos } }

    override fun getLength(): Int = shuffled.size

    override fun getNextIndex(index: Int): Int {
        val pos = positionOf[index] + 1
        return if (pos < shuffled.size) shuffled[pos] else C.INDEX_UNSET
    }

    override fun getPreviousIndex(index: Int): Int {
        val pos = positionOf[index] - 1
        return if (pos >= 0) shuffled[pos] else C.INDEX_UNSET
    }

    override fun getLastIndex(): Int = if (shuffled.isEmpty()) C.INDEX_UNSET else shuffled.last()

    override fun getFirstIndex(): Int = if (shuffled.isEmpty()) C.INDEX_UNSET else shuffled.first()

    override fun cloneAndInsert(
        insertionIndex: Int,
        insertionCount: Int,
    ): ShuffleOrder {
        // Los índices de la cola desde insertionIndex se recorren
        val shifted = shuffled.map { if (it >= insertionIndex) it + insertionCount else it }.toMutableList()
        val added = (insertionIndex until insertionIndex + insertionCount).toList()
        val currentIndex = current().takeIf { it in shuffled.indices }
        val currentPos = currentIndex?.let { positionOf[it] } ?: -1
        when {
            // Cola nueva (o vacía): todo revuelto
            shifted.isEmpty() -> shifted.addAll(added.shuffled(random))
            // «Reproducir siguiente»: en ese orden, justo después de la que suena
            currentIndex != null && insertionIndex == currentIndex + 1 -> shifted.addAll(currentPos + 1, added)
            // Lo demás, revuelto entre lo que falta por sonar (nunca antes de la actual)
            else ->
                added.shuffled(random).forEach { index ->
                    val pos = random.nextInt(currentPos + 1, shifted.size + 1)
                    shifted.add(pos, index)
                }
        }
        return UpcomingShuffleOrder(shifted.toIntArray(), current, random)
    }

    override fun cloneAndRemove(
        indexFrom: Int,
        indexToExclusive: Int,
    ): ShuffleOrder {
        val removed = indexToExclusive - indexFrom
        val kept =
            shuffled
                .filter { it < indexFrom || it >= indexToExclusive }
                .map { if (it >= indexToExclusive) it - removed else it }
        return UpcomingShuffleOrder(kept.toIntArray(), current, random)
    }

    override fun cloneAndClear(): ShuffleOrder = UpcomingShuffleOrder(IntArray(0), current, random)

    companion object {
        /** Orden revuelto de [length] canciones que empieza por [first] (la que suena). */
        fun startingAt(
            first: Int,
            length: Int,
            current: () -> Int,
            random: Random = Random.Default,
        ): UpcomingShuffleOrder {
            val rest = (0 until length).filter { it != first }.shuffled(random)
            val order = if (first in 0 until length) listOf(first) + rest else rest
            return UpcomingShuffleOrder(order.toIntArray(), current, random)
        }
    }
}
