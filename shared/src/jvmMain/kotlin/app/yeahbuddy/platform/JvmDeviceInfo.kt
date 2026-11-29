// DeviceInfo on the JVM (tests only; the server never registers devices).
package app.yeahbuddy.platform

import java.util.Locale
import java.util.TimeZone

internal object JvmDeviceInfo : DeviceInfo {
    override val platform: String = "jvm"
    override val model: String get() = System.getProperty("os.name").orEmpty()
    override val osVersion: String get() = System.getProperty("os.version").orEmpty()

    override fun timezoneId(): String = TimeZone.getDefault().id

    override fun locale(): String = Locale.getDefault().toLanguageTag()

    override fun country(): String? = Locale.getDefault().country.takeIf { it.length == 2 }
}
