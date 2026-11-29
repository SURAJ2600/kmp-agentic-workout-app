// Body of PUT /v1/me/consents (OpenAPI schema `ConsentUpdateRequest`): the choices to record, one item per kind.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable

@Serializable
data class ConsentUpdateRequest(val items: List<ConsentUpdateItem>)

@Serializable
data class ConsentUpdateItem(
    /** One of [ConsentKinds]. */
    val kind: String,
    val granted: Boolean,
    val policyVersion: String,
)
