package com.kendo.lofi.playback

import androidx.media3.common.C
import androidx.media3.exoplayer.source.ShuffleOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class UpcomingShuffleOrderTest {
    private fun ShuffleOrder.order(): List<Int> {
        val out = mutableListOf<Int>()
        var i = firstIndex
        while (i != C.INDEX_UNSET) {
            out += i
            i = getNextIndex(i)
        }
        return out
    }

    private fun ShuffleOrder.after(index: Int): List<Int> = order().let { it.drop(it.indexOf(index) + 1) }

    @Test
    fun empiezaPorLaQueSuenaYTieneTodas() {
        repeat(50) { seed ->
            val order = UpcomingShuffleOrder.startingAt(7, 20, { 7 }, Random(seed))
            assertEquals(7, order.firstIndex)
            assertEquals((0 until 20).toSet(), order.order().toSet())
            assertEquals(20, order.order().size)
        }
    }

    @Test
    fun laRadioNuncaQuedaAntesDeLaActual() {
        repeat(200) { seed ->
            var current = 0
            var order: ShuffleOrder = UpcomingShuffleOrder.startingAt(0, 10, { current }, Random(seed))
            // Suena la última del orden (antes, lo agregado caía antes de ella y la música se detenía)
            current = order.lastIndex
            order = order.cloneAndInsert(10, 5) // la radio agrega 5 al final de la cola
            val upcoming = order.after(current)
            assertEquals("seed $seed", (10 until 15).toSet(), upcoming.toSet())
            assertEquals(15, order.order().size)
        }
    }

    @Test
    fun reproducirSiguienteVaJustoDespues() {
        var current = 4
        val order = UpcomingShuffleOrder.startingAt(4, 10, { current }, Random(1)).cloneAndInsert(5, 2)
        // Las de 5 en adelante se recorrieron 2; las nuevas son 5 y 6
        assertEquals(listOf(5, 6), order.after(4).take(2))
        assertEquals(12, order.order().toSet().size)
    }

    @Test
    fun quitarCancionesRecorreIndices() {
        val order = UpcomingShuffleOrder.startingAt(0, 10, { 0 }, Random(3)).cloneAndRemove(2, 5)
        assertEquals((0 until 7).toSet(), order.order().toSet())
        assertEquals(0, order.firstIndex)
        assertEquals(C.INDEX_UNSET, order.getPreviousIndex(order.firstIndex))
    }

    @Test
    fun colaNuevaVacia() {
        val empty = UpcomingShuffleOrder.startingAt(0, 0, { 0 }).cloneAndClear()
        assertEquals(C.INDEX_UNSET, empty.firstIndex)
        val filled = empty.cloneAndInsert(0, 8)
        assertEquals((0 until 8).toSet(), filled.order().toSet())
        assertTrue(filled.order().size == 8)
    }
}
