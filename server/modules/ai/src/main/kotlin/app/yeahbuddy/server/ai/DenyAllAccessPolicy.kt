// The access policy outside local/dev until M08 ships credits: no user-billed AI at all (402 subscription_required).
// System-billed tasks (memory upkeep, reports) never ask the policy, so they are not affected.
package app.yeahbuddy.server.ai

object DenyAllAccessPolicy : AccessPolicy {
    override suspend fun reserve(request: AccessRequest): AccessDecision =
        AccessDecision.Denied(DenyReason.SUBSCRIPTION_REQUIRED)
}
