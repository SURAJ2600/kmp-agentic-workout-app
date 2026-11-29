// A dispatcher a test can pause: while [holding], DB work handed to it waits in a queue until [runHeld]. Lets a test
// stop a coroutine just before a read and run another intent first (the user's tap landing in between).
package app.yeahbuddy.workout

import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

class HeldDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
    var holding = false
    private val held = mutableListOf<Pair<CoroutineContext, Runnable>>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (holding) held += context to block else inner.dispatch(context, block)
    }

    /** Lets the work held so far go (on the inner dispatcher). */
    fun runHeld() {
        val ready = held.toList()
        held.clear()
        ready.forEach { (context, block) -> inner.dispatch(context, block) }
    }
}
