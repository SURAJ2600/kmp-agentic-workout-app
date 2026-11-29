// Exposed DSL mapping of identity.data_requests (V003): GDPR export and deletion requests.
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone

object DataRequests : Table("identity.data_requests") {
    val id = javaUUID("id") // UUIDv7, generated in Kotlin
    val userId = text("user_id").references(Users.id)
    val kind = text("kind") // export | deletion
    val status = text("status") // queued | running | done | failed
    val filePath = text("file_path").nullable() // Cloud Storage object for exports
    val dueAt = timestampWithTimeZone("due_at").nullable() // deletion: requested + 30 days
    val completedAt = timestampWithTimeZone("completed_at").nullable()
    val error = text("error").nullable()
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(id)
}
