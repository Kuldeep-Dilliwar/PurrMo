package com.example

import com.example.service.RenderQueueOperations
import org.junit.Assert.assertEquals
import org.junit.Test

class RenderQueueOperationsTest {

    @Test
    fun `moveUp swaps item with predecessor and ignores index zero`() {
        val initial = listOf("A", "B", "C")
        assertEquals(listOf("B", "A", "C"), RenderQueueOperations.moveUp(initial) { it == "B" })
        assertEquals(listOf("A", "C", "B"), RenderQueueOperations.moveUp(initial) { it == "C" })
        assertEquals(initial, RenderQueueOperations.moveUp(initial) { it == "A" })
        assertEquals(initial, RenderQueueOperations.moveUp(initial) { it == "MISSING" })
    }

    @Test
    fun `moveDown swaps item with successor and ignores last item`() {
        val initial = listOf("A", "B", "C")
        assertEquals(listOf("B", "A", "C"), RenderQueueOperations.moveDown(initial) { it == "A" })
        assertEquals(listOf("A", "C", "B"), RenderQueueOperations.moveDown(initial) { it == "B" })
        assertEquals(initial, RenderQueueOperations.moveDown(initial) { it == "C" })
        assertEquals(initial, RenderQueueOperations.moveDown(initial) { it == "MISSING" })
    }

    @Test
    fun `moveToTop promotes item to front preserving relative order of others`() {
        val initial = listOf("A", "B", "C", "D")
        assertEquals(listOf("D", "A", "B", "C"), RenderQueueOperations.moveToTop(initial) { it == "D" })
        assertEquals(listOf("B", "A", "C", "D"), RenderQueueOperations.moveToTop(initial) { it == "B" })
        assertEquals(initial, RenderQueueOperations.moveToTop(initial) { it == "A" })
    }

    @Test
    fun `removeMatching removes only the matching job`() {
        val initial = listOf(10L, 20L, 30L)
        assertEquals(listOf(10L, 30L), RenderQueueOperations.removeMatching(initial) { it == 20L })
        assertEquals(initial, RenderQueueOperations.removeMatching(initial) { it == 99L })
        assertEquals(emptyList<Long>(), RenderQueueOperations.removeMatching(listOf(5L)) { it == 5L })
    }
}
