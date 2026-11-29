// Body of PATCH /v1/me (OpenAPI schema `UpdateMeRequest`). Only the fields that are set are changed.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable

@Serializable
data class UpdateMeRequest(
    /** At most 60 characters after trimming. */
    val displayName: String? = null,
    /** IANA time zone. */
    val timezone: String? = null,
    /** One of [Units]. */
    val units: String? = null,
)
