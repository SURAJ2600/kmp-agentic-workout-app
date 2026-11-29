// Exposed DSL mapping of identity.consents (V003). Append-only: every change is a new row and the latest row per
// (user, kind) is the current state. The services may only INSERT here (V003 revokes UPDATE/DELETE).
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object Consents : Table("identity.consents") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val userId = text("user_id").references(Users.id)

    // health_ai | analytics | ad_tracking | push | terms | privacy | marketing_email | age_confirmed (V005)
    val kind = text("kind")
    val granted = bool("granted")
    val policyVersion = text("policy_version") // e.g. "privacy-2026-11"
    val consentSource = text("source") // ios | android | web ("source" is taken by Exposed's Table)
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}
