// iOS SecureStore: generic-password items in the Keychain under service "app.yeahbuddy.secure", readable after
// the first unlock and never synced to iCloud or restored to another device ("ThisDeviceOnly").
// The Keychain survives an uninstall: the app wipes it on its first run (SecureStore.clearAll, M02 step 11).
// Public so the hosted iosAppTests can round-trip a test service (unhosted Kotlin tests get no Keychain: -25291).
package app.yeahbuddy.security

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ExperimentalSettingsImplementation
import com.russhwolf.settings.KeychainSettings
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.CFBridgingRetain
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrService

internal const val KEYCHAIN_SERVICE = "app.yeahbuddy.secure"

@OptIn(ExperimentalSettingsApi::class, ExperimentalSettingsImplementation::class, ExperimentalForeignApi::class)
fun keychainSecureStore(service: String = KEYCHAIN_SERVICE): SecureStore = SettingsSecureStore(
    KeychainSettings(
        kSecAttrService to CFBridgingRetain(service), // retained for the app's lifetime (one store per process)
        kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
    ),
)
