// A registered device (OpenAPI schema `Device`), returned by POST /v1/me/devices. The app keeps [id] so it can
// call DELETE /v1/me/devices/{id} when the user signs out on this phone.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class DeviceDto(
    val id: String,
    /** One of [Platform]. */
    val platform: String,
    val pushEnabled: Boolean,
    val lastSeenAt: Instant,
    val model: String? = null,
    val osVersion: String? = null,
    val appVersion: String? = null,
)
