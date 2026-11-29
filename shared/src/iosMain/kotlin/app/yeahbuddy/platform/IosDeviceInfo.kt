// DeviceInfo from UIDevice and the current NSLocale/NSTimeZone.
package app.yeahbuddy.platform

import app.yeahbuddy.model.account.Platform
import platform.Foundation.NSLocale
import platform.Foundation.NSTimeZone
import platform.Foundation.countryCode
import platform.Foundation.currentLocale
import platform.Foundation.languageCode
import platform.Foundation.localTimeZone
import platform.UIKit.UIDevice

internal object IosDeviceInfo : DeviceInfo {
    override val platform: String = Platform.IOS
    override val model: String get() = UIDevice.currentDevice.model
    override val osVersion: String get() = UIDevice.currentDevice.systemVersion

    override fun timezoneId(): String = NSTimeZone.localTimeZone.name

    override fun locale(): String {
        val locale = NSLocale.currentLocale
        return listOfNotNull(locale.languageCode, locale.countryCode).joinToString("-")
    }

    override fun country(): String? = NSLocale.currentLocale.countryCode?.takeIf { it.length == 2 }
}
