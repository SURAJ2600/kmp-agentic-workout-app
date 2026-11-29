package app.repcoach.testing

import app.repcoach.platform.DeviceInfo

object FakeDeviceInfo : DeviceInfo {
    override val platform = "android"
    override val model = "Pixel 8"
    override val osVersion = "14"

    override fun timezoneId() = "Europe/Berlin"

    override fun locale() = "de-DE"

    override fun country() = "DE"
}
