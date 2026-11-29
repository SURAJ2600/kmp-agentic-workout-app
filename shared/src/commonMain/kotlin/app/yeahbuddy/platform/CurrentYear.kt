// M04: the phone's calendar year in its own time zone, for age <-> birth year (ProfileRules). `:shared` has no date
// library, so each platform answers with its own calendar; tests pass a fixed year instead.
package app.yeahbuddy.platform

fun interface CurrentYear {
    fun get(): Int
}

/** The local calendar year right now (java.time on Android/JVM, NSCalendar on iOS). */
internal expect fun localCalendarYear(): Int

object SystemCurrentYear : CurrentYear {
    override fun get(): Int = localCalendarYear()
}
