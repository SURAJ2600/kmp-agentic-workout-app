// Exposed DSL mapping of ops.idempotency_keys (V004__ops_idempotency.sql, claim_token from V010). Used by
// http/Idempotency.kt.
package app.yeahbuddy.server.core.ops

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.jsonb

object IdempotencyKeys : Table("ops.idempotency_keys") {
    val key = javaUUID("key") // the client's Idempotency-Key header
    val userId = text("user_id")
    val route = text("route") // e.g. "DELETE /v1/me"
    val requestHash = text("request_hash") // SHA-256 (hex) of route + body
    val statusCode = short("status_code") // 0 = still running
    val responseBody = jsonb<JsonElement>("response_body", Json).nullable()
    val createdAt = timestampWithTimeZone("created_at")
    val claimToken = javaUUID("claim_token").nullable() // random per claim; only its holder may complete/release

    override val primaryKey = PrimaryKey(userId, key)

    /** [statusCode] while the first request with this key is still running. */
    const val IN_PROGRESS: Short = 0
}
