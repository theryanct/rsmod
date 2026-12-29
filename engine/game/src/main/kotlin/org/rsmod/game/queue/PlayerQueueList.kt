package org.rsmod.game.queue

import org.rsmod.game.type.queue.QueueType

public class PlayerQueueList {
    public var size: Int = 0
        private set

    public var strongQueues: Int = 0
        private set

    private var iterator: QueueIterator? = null
    private var first: Node? = null
    private var last: Node? = null

    public val isEmpty: Boolean
        get() = size == 0

    public val isNotEmpty: Boolean
        get() = size > 0

    /**
     * While a queue entry's handler runs: its queue id ([holdId]), the map cycle ([holdCycle]) and
     * whether that entry was itself added this cycle ([holdAll]). An entry added meanwhile is held
     * for the rest of the cycle (see PlayerQueueProcessor) if it is of that same queue (a
     * self-requeue) or [holdAll] (a chain: an entry added this cycle adding another). [holdId] is -1
     * when no handler runs ([holdCycle] is then stale and unread).
     */
    public var holdId: Int = -1
    public var holdCycle: Int = -1
    public var holdAll: Boolean = false

    public fun add(
        type: QueueType,
        category: QueueCategory,
        remainingCycles: Int,
        args: Any? = null,
    ) {
        val queue = Queue(type.id, category.id, remainingCycles, args)
        if (holdId != -1 && (holdAll || type.id == holdId)) queue.heldCycle = holdCycle
        val node = Node(queue, prev = last)
        add(node)

        if (category == QueueCategory.Strong) {
            strongQueues++
        }
    }

    private fun add(node: Node) {
        if (isEmpty) {
            check(first == null)
            check(last == null)
            first = node
        }
        last?.next = node
        last = node
        size++
    }

    /**
     * Unlinks [node] once: a node already taken out (a handler's [removeAll] took the iterator's
     * current entry) is left alone, so [size] counts each entry once. The iterator's next node, if it
     * is this one, moves on to the node after it (rsmod-backlog#1225, #1613).
     */
    private fun remove(node: Node) {
        if (node.removed) return
        node.removed = true
        val prev = node.prev
        val next = node.next
        iterator?.unlinked(node)

        // If `prev` is null that means `node` was the first node.
        if (prev == null) {
            first = next
        } else {
            prev.next = next
        }

        // If `next` is null that means `node` was the last node.
        if (next == null) {
            last = prev
        } else {
            next.prev = prev
        }

        check(size > 0)
        size--

        if (node.queue.category == QueueCategory.Strong.id) {
            check(strongQueues > 0)
            strongQueues--
        }
    }

    public fun removeAll(type: QueueType): Int {
        if (isEmpty) {
            return 0
        }

        val startSize = size
        var count = 0
        var current = first
        while (current != null) {
            if (current.queue.id == type.id) {
                remove(current)
                count++
            }
            current = current.next ?: break
        }

        check(startSize - count == size)
        return count
    }

    public fun count(type: QueueType): Int {
        if (isEmpty) {
            return 0
        }

        var count = 0
        var current = first
        while (current != null) {
            if (current.queue.id == type.id) {
                count++
            }
            current = current.next ?: break
        }
        return count
    }

    public operator fun contains(type: QueueType): Boolean {
        if (isEmpty) {
            return false
        }

        var current = first
        while (current != null) {
            if (current.queue.id == type.id) {
                return true
            }
            current = current.next ?: break
        }
        return false
    }

    public operator fun contains(category: QueueCategory): Boolean {
        if (isEmpty) {
            return false
        }

        var current = first
        while (current != null) {
            if (current.queue.category == category.id) {
                return true
            }
            current = current.next ?: break
        }
        return false
    }

    public fun clear() {
        iterator?.cleanUp()

        first = null
        last = null

        size = 0
        strongQueues = 0
    }

    override fun toString(): String = "PlayerQueueList(size=$size, first=$first, last=$last)"

    internal class Node(val queue: Queue, var prev: Node?, var next: Node? = null) {
        /** Taken out of the list ([remove]); an iterator never returns it again. */
        var removed: Boolean = false
    }

    public data class Queue(
        public val id: Int,
        public val category: Int,
        public var remainingCycles: Int,
        public val args: Any?,
        public var processedCycle: Int = -1,
    ) {
        /** The map cycle this entry may not count down in (see [holdId]). */
        public var heldCycle: Int = -1
    }

    public fun iterator(): QueueIterator? {
        if (isEmpty) {
            return null
        }
        if (iterator == null) {
            iterator = QueueIterator()
        }
        iterator?.reset(first)
        return iterator
    }

    public inner class QueueIterator {
        private var next: Node? = null
        private var curr: Node? = null

        public fun hasNext(): Boolean = next != null

        public fun next(): Queue {
            val node = next ?: throw NoSuchElementException()
            curr = node
            next = node.next
            return node.queue
        }

        public fun remove() {
            val node = curr ?: error("`next` must be called before any `remove`.")
            remove(node)
        }

        public fun cleanUp() {
            this.next = null
            this.curr = null
        }

        /** [node] left the list while iterating: a handler's [removeAll] must not leave it next. */
        internal fun unlinked(node: Node) {
            if (next === node) next = node.next
        }

        internal fun reset(first: Node?) {
            this.next = first
            this.curr = null
        }
    }
}
