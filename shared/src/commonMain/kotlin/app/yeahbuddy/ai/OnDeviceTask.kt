// One job for the on-device model: what to ask, and how to check the answer before anyone sees it. Small models make
// things up, so every task validates (and may reject) the raw text.
package app.yeahbuddy.ai

interface OnDeviceTask<T> {
    val instructions: String
    val prompt: String

    /** The checked result, or null when the text must not be shown. */
    fun accept(output: String): T?
}

sealed interface OnDeviceResult<out T> {
    data class Ok<T>(val value: T) : OnDeviceResult<T>

    /** No usable model on this phone (none, or not downloaded yet). */
    data object Unavailable : OnDeviceResult<Nothing>

    /** The model answered, but the task's checks refused the text. */
    data object Rejected : OnDeviceResult<Nothing>

    /** No answer in time, no answer at all, or the engine failed. */
    data object Failed : OnDeviceResult<Nothing>
}
