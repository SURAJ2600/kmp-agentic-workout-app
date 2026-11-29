// Body of POST /v1/me (OpenAPI schema `UpsertMeRequest`), sent after every sign-in or account link. Only the
// device's own facts go here; who the user is and how they signed in come from the verified ID token.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable

@Serializable
data class UpsertMeRequest(
    /** IANA time zone of the phone, e.g. "Europe/Berlin". */
    val timezone: String,
    /** BCP 47 tag, e.g. "de-DE". */
    val locale: String? = null,
    /** ISO 3166-1 alpha-2, e.g. "DE". */
    val country: String? = null,
    /** One of [Units]; the server picks one from the country when missing. */
    val units: String? = null,
)
