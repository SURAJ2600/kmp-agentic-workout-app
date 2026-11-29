// The /v1/companion* routes (docs/plans/M10-interfaces.md §1). All sit behind authenticatedUser { } (App Check, ID
// token, per-user rate limit), act only on the token's uid, and refuse guests with 403 account_required (a guest
// can't use the coach: plan M10 C4) and accounts that aren't active (401 account_deleting: a token outlives the
// deletion by up to an hour). Routes that read or send health data also need a CURRENT health_ai consent; POST /reset
// doesn't (it only deletes: CompanionReset checks the account status itself). /personas is no one's data.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.PersonaListResponse
import app.yeahbuddy.model.companion.ResetCompanionRequest
import app.yeahbuddy.server.core.auth.authenticatedUser
import app.yeahbuddy.server.core.auth.user
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route

fun Route.companionRoutes(dependencies: Lazy<CompanionApi>) {
    val api by dependencies
    authenticatedUser {
        route("/v1/companion") {
            get("/personas") {
                call.requireAccount()
                call.respond(PersonaListResponse(api.companions.personas()))
            }
            get {
                call.requireConsent(api)
                call.respond(api.companions.find(call.user.uid) ?: throw ApiException.notFound("No companion yet"))
            }
            put {
                call.requireConsent(api)
                val valid = CompanionValidation.companion(call.receive<CompanionDto>())
                val saved = api.companions.save(call.user.uid, valid)
                    ?: throw ApiException.badRequest("personaPresetId is not an active persona")
                call.respond(saved)
            }
            post("/reset") {
                call.requireAccount()
                val request = call.receive<ResetCompanionRequest>()
                api.reset.reset(call.user.uid, request.deleteMemory)
                call.respond(HttpStatusCode.NoContent)
            }
            messageRoutes(dependencies)
        }
    }
}

/** 403 `account_required` for a guest (anonymous sign-in): the coach needs a real account. */
fun ApplicationCall.requireAccount() {
    if (user.isGuest) {
        throw ApiException(HttpStatusCode.Forbidden, "account_required", "The coach needs an account")
    }
}

/** Not a guest, and an active account (see [CompanionApi.requireActive]). */
suspend fun ApplicationCall.requireActive(api: CompanionApi) {
    requireAccount()
    api.requireActive(user.uid, withConsent = false)
}

/** Not a guest, an active account, and a current health_ai consent (else 403 `consent_required`). */
suspend fun ApplicationCall.requireConsent(api: CompanionApi) {
    requireAccount()
    api.requireActive(user.uid, withConsent = true)
}
