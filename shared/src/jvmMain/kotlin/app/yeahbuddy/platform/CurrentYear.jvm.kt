package app.yeahbuddy.platform

import java.time.Year

internal actual fun localCalendarYear(): Int = Year.now().value
