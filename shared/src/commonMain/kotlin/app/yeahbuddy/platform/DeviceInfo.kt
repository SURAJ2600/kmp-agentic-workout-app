// Facts about this phone that the account API needs (POST /v1/me, POST /v1/me/devices, X-Platform header).
// Each platform module provides one (Android: Build/Locale, iOS: UIDevice/NSLocale). Time zone and locale are
// functions because the user can change them while the app runs.
package app.yeahbuddy.platform

interface DeviceInfo {
    /** One of [app.yeahbuddy.model.account.Platform] ("ios" / "android"). */
    val platform: String

    /** e.g. "Pixel 8" or "iPhone". */
    val model: String

    /** e.g. "14" or "18.1". */
    val osVersion: String

    /** IANA time zone id, e.g. "Europe/Berlin". */
    fun timezoneId(): String

    /** BCP 47 language tag, e.g. "de-DE". */
    fun locale(): String

    /** ISO 3166-1 alpha-2 region of the locale, e.g. "DE", or null if the locale has none. */
    fun country(): String?
}
