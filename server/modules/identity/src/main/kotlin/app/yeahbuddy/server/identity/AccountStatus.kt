// Account status rules for every /v1/me* call (IdentityService and PrivacyService): no row -> 404 (call POST /v1/me
// first), `deleting` -> 401 `account_deleting` (their sessions are revoked; the message has no date, the phone shows
// the one from its stored 202), `blocked` -> 403.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.select

/** [user] if it is `active`; otherwise throws [inactive]. */
internal fun requireActive(user: UserRecord): UserRecord =
    if (user.status == UserStatus.ACTIVE) user else throw inactive(user.status)

/** The error for an account whose [status] is not `active`. */
internal fun inactive(status: String) = when (status) {
    UserStatus.DELETING -> ApiException(
        HttpStatusCode.Unauthorized,
        "account_deleting",
        "This account is being deleted",
    )

    else -> ApiException.forbidden("This account is blocked")
}

internal fun noAccount() = ApiException.notFound("No account yet; call POST /v1/me first")

/** The caller's `active` account, or the status error above. */
internal suspend fun IdentityRepository.activeUser(uid: String): UserRecord =
    requireActive(findUser(uid) ?: throw noAccount())

/**
 * The same rules inside [tx] (the caller's transaction), for a route that deliberately skips the health_ai check
 * (companion reset, M17 S4: it only deletes) and so isn't stopped by HealthAiConsent's `active` join.
 */
@Suppress("UnusedParameter") // tx proves at compile time that the caller is inside a transaction
fun requireActiveAccount(tx: JdbcTransaction, uid: String) {
    val status = Users.select(Users.status).where { Users.id eq uid }.singleOrNull()?.get(Users.status)
        ?: throw noAccount()
    if (status != UserStatus.ACTIVE) throw inactive(status)
}
