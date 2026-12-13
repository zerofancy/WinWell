package com.winwell.core

import java.nio.file.Path
import kotlin.random.Random

/**
 * Shuffle-bag playlist with back/forward history.
 * Guarantees every image in the pool is shown once per cycle before reshuffling,
 * and avoids repeating the most recent image across cycle boundaries when pool size > 1.
 */
class ShuffleQueue(
    private val random: Random = Random.Default,
    private val maxHistorySize: Int = 200,
) {
    private var pool: List<Path> = emptyList()
    private val bag: ArrayDeque<Path> = ArrayDeque()
    private val history: MutableList<Path> = mutableListOf()
    private var historyIndex: Int = -1

    @Synchronized
    fun size(): Int = pool.size

    @Synchronized
    fun current(): Path? = history.getOrNull(historyIndex)

    @Synchronized
    fun canGoPrevious(): Boolean = historyIndex > 0

    @Synchronized
    fun updatePool(items: List<Path>) {
        val uniqueItems = items.distinct()
        val newSet = uniqueItems.toHashSet()
        val oldSet = pool.toHashSet()
        pool = uniqueItems

        // Remove deleted items from bag
        bag.retainAll(newSet)

        // Add newly added items into bag at random positions
        val added = uniqueItems.filter { it !in oldSet }.shuffled(random)
        for (item in added) {
            bag.addLast(item)
        }
        if (added.isNotEmpty() && bag.size > 1) {
            val mixed = bag.toMutableList().apply { shuffle(random) }
            bag.clear()
            bag.addAll(mixed)
        }

        // Prune deleted items from history while tracking the active item
        val currentItem = history.getOrNull(historyIndex)
        val filteredHistory = history.filter { it in newSet }
        history.clear()
        history.addAll(filteredHistory)
        historyIndex = when {
            history.isEmpty() -> -1
            currentItem != null -> {
                val idx = history.lastIndexOf(currentItem)
                if (idx >= 0) idx else history.lastIndex
            }
            else -> history.lastIndex
        }
    }

    @Synchronized
    fun next(): Path? {
        if (pool.isEmpty()) return null
        if (historyIndex + 1 < history.size) {
            historyIndex++
            return history[historyIndex]
        }
        ensureBagReady()
        val nextItem = bag.removeFirstOrNull() ?: return null
        history.add(nextItem)
        if (history.size > maxHistorySize) {
            val overflow = history.size - maxHistorySize
            repeat(overflow) { history.removeAt(0) }
        }
        historyIndex = history.lastIndex
        return nextItem
    }

    @Synchronized
    fun previous(): Path? {
        if (historyIndex <= 0) return null
        historyIndex--
        return history[historyIndex]
    }

    /**
     * Peeks the item that [next] will return without modifying playback position.
     */
    @Synchronized
    fun peekNext(): Path? {
        if (pool.isEmpty()) return null
        if (historyIndex + 1 < history.size) {
            return history[historyIndex + 1]
        }
        ensureBagReady()
        return bag.firstOrNull()
    }

    private fun ensureBagReady() {
        if (bag.isNotEmpty() || pool.isEmpty()) return
        val fresh = pool.toMutableList()
        fresh.shuffle(random)
        val lastShown = current()
        if (fresh.size > 1 && lastShown != null && fresh.first() == lastShown) {
            val swapIdx = random.nextInt(1, fresh.size)
            val tmp = fresh[0]
            fresh[0] = fresh[swapIdx]
            fresh[swapIdx] = tmp
        }
        bag.addAll(fresh)
    }
}
