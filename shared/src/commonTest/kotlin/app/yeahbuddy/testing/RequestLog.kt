package app.yeahbuddy.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * A list the fakes append to from MockEngine's thread while a test reads it on another (awaitUntil): a plain
 * ArrayList can throw ConcurrentModificationException then. Every change swaps in a new immutable list atomically,
 * and reading walks one snapshot.
 */
class RequestLog<T> : AbstractList<T>() {
    private val items = MutableStateFlow(emptyList<T>())

    override val size: Int get() = items.value.size

    override fun get(index: Int): T = items.value[index]

    override fun iterator(): Iterator<T> = items.value.iterator()

    operator fun plusAssign(item: T) = items.update { it + item }

    operator fun plusAssign(more: Collection<T>) = items.update { it + more }

    fun clear() {
        items.value = emptyList()
    }
}
