package com.winwell.core

import java.nio.file.Paths
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShuffleQueueTest {

    @Test
    fun `empty queue returns null`() {
        val queue = ShuffleQueue(Random(42))
        assertNull(queue.next())
        assertNull(queue.previous())
        assertNull(queue.peekNext())
        assertFalse(queue.canGoPrevious())
    }

    @Test
    fun `visits every item once per cycle without repeating across cycle boundary`() {
        val items = (1..10).map { Paths.get("img_$it.jpg") }
        val queue = ShuffleQueue(Random(1234))
        queue.updatePool(items)

        val cycle1 = (1..10).map { assertNotNull(queue.next()) }
        assertEquals(items.toSet(), cycle1.toSet())

        val firstOfCycle2 = assertNotNull(queue.next())
        assertNotEquals(cycle1.last(), firstOfCycle2, "Should not repeat last image at new cycle boundary")
    }

    @Test
    fun `previous and next preserve history order`() {
        val items = (1..6).map { Paths.get("photo_$it.png") }
        val queue = ShuffleQueue(Random(99))
        queue.updatePool(items)

        val first = assertNotNull(queue.next())
        val second = assertNotNull(queue.next())
        val third = assertNotNull(queue.next())

        assertTrue(queue.canGoPrevious())
        assertEquals(second, queue.previous())
        assertEquals(first, queue.previous())
        assertFalse(queue.canGoPrevious())
        assertNull(queue.previous())

        // Stepping forward should replay recorded history
        assertEquals(second, queue.next())
        assertEquals(third, queue.next())
    }

    @Test
    fun `peekNext matches subsequent next call`() {
        val items = (1..5).map { Paths.get("pic_$it.webp") }
        val queue = ShuffleQueue(Random(7))
        queue.updatePool(items)

        repeat(8) {
            val peeked = assertNotNull(queue.peekNext())
            val actual = assertNotNull(queue.next())
            assertEquals(peeked, actual)
        }
    }

    @Test
    fun `updatePool adds new items and removes deleted items safely`() {
        val a = Paths.get("a.jpg")
        val b = Paths.get("b.jpg")
        val c = Paths.get("c.jpg")
        val queue = ShuffleQueue(Random(1))
        queue.updatePool(listOf(a, b))

        val cur = assertNotNull(queue.next())
        queue.updatePool(listOf(cur, c))
        assertEquals(2, queue.size())
        assertEquals(cur, queue.current())

        val next = assertNotNull(queue.next())
        assertEquals(c, next)
    }
}
