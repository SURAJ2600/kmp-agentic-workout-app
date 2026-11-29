// Turns a Swift completion-callback call into a suspend call. suspendCancellableCoroutine is like wrapping a
// listener-based Android API in a coroutine: suspend, register the callback, resume when it fires. The Swift side
// can't be cancelled, so a result that arrives after cancellation (or a second one) is dropped.
package app.yeahbuddy.platform

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal suspend fun <T> awaitCallback(start: (completion: (T) -> Unit) -> Unit): T =
    suspendCancellableCoroutine { continuation -> start { value -> continuation.resumeOnce(value) } }

private fun <T> CancellableContinuation<T>.resumeOnce(value: T) {
    if (isActive) resume(value) // ignore a late (cancelled) or duplicate callback instead of crashing
}
