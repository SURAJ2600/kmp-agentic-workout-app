// The account record (OpenAPI schema `User`), returned inside `Me` and by PATCH /v1/me.
// Enum-like fields are plain Strings (constants below): a value a newer server adds still decodes in an older app,
// and the UI treats anything unknown as a sensible default instead of crashing.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class UserDto(
    /** The Firebase UID. */
    val id: String,
    /** One of [AuthProvider]. Worked out by the server from the verified token, never from the request body. */
    val authProvider: String,
    /** IANA time zone, e.g. "Europe/Berlin". */
    val timezone: String,
    /** One of [Units]. */
    val units: String,
    /** One of [UserStatus]. */
    val status: String,
    val createdAt: Instant,
    val email: String? = null,
    val emailVerified: Boolean? = null,
    val displayName: String? = null,
    /** ISO 3166-1 alpha-2, e.g. "DE". */
    val country: String? = null,
)

/** How the user signs in (`User.authProvider`). */
object AuthProvider {
    const val ANONYMOUS = "anonymous"
    const val APPLE = "apple"
    const val GOOGLE = "google"
    const val PASSWORD = "password"
}

/** `User.status`. */
object UserStatus {
    const val ACTIVE = "active"
    const val BLOCKED = "blocked"
    const val DELETING = "deleting"
}

/** Weight units (`User.units`, `UpsertMeRequest.units`, `UpdateMeRequest.units`). */
object Units {
    const val KG = "kg"
    const val LB = "lb"
}
