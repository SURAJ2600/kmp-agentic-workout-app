// M17: the export's bytes as NSData in one copy, so Swift can write the file for the share sheet without reading a
// KotlinByteArray one byte at a time (a year of chat is megabytes).
package app.yeahbuddy.privacy

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun ExportFile.toNSData(): NSData = if (bytes.isEmpty()) {
    NSData()
} else {
    bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
}
