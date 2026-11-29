// DeviceInfo from Android's Build and the default Locale/TimeZone.
package app.yeahbuddy.platform

import android.os.Build
import app.yeahbuddy.model.account.Platform
import java.util.Locale
import java.util.TimeZone

internal object AndroidDeviceInfo : DeviceInfo {
    override val platform: String = Platform.ANDROID
    override val model: String get() = Build.MODEL.orEmpty()
    override val osVersion: String get() = Build.VERSION.RELEASE.orEmpty()

    override fun timezoneId(): String = TimeZone.getDefault().id

    override fun locale(): String = Locale.getDefault().toLanguageTag()

    override fun country(): String? = Locale.getDefault().country.takeIf { it.length == 2 }
}
