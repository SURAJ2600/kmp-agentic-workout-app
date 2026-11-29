// How long to rest after a set. The catalog's default is 90 s for every exercise, so isolation moves get their
// shorter 60 s here; the user's own choice and the program always win.
package app.yeahbuddy.rules

object RestPolicy {
    const val MAX_SECONDS = 300 // 5:00
    const val ISOLATION_SECONDS = 60
    const val ADJUST_STEP_SECONDS = 15 // the −15 / +15 buttons

    /** User setting > program item > isolation 60 s > catalog default; always 0–5:00. */
    fun restSeconds(userSeconds: Int?, programItemSeconds: Int?, mechanic: String?, catalogDefaultSeconds: Int): Int {
        val chosen = userSeconds
            ?: programItemSeconds
            ?: if (mechanic == "isolation") ISOLATION_SECONDS else catalogDefaultSeconds
        return chosen.coerceIn(0, MAX_SECONDS)
    }

    /** A running rest after −15 / +15: never below 0 or above 5:00. */
    fun adjust(remainingSeconds: Int, bySeconds: Int): Int = (remainingSeconds + bySeconds).coerceIn(0, MAX_SECONDS)
}
