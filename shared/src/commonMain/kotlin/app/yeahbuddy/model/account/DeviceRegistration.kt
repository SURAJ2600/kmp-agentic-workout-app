// Body of POST /v1/me/devices (OpenAPI schema `DeviceRegistration`): registers this install for the signed-in
// user. The install ID is random per install; the server stores only its SHA-256 hash.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable

@Serializable
data class DeviceRegistration(
    val installId: String,
    /** One of [Platform]. */
    val platform: String,
    val model: String? = null,
    val osVersion: String? = null,
    val appVersion: String? = null,
    /** Push arrives in M14. */
    val pushToken: String? = null,
    val pushEnabled: Boolean? = null,
)

/** `DeviceRegistration.platform`, `Device.platform` and the `X-Platform` header. */
object Platform {
    const val IOS = "ios"
    const val ANDROID = "android"
}
