// Body of GET /v1/config: what the apps fetch on every start (min versions, kill switches, flags, links).
// The server builds it and the apps decode it, using this one class (OpenAPI schema `Config`).
package app.yeahbuddy.model

import kotlinx.serialization.Serializable

@Serializable
data class ConfigResponse(
    val minAppVersion: MinAppVersion,
    val updateRequired: Boolean = false,
    val killSwitches: KillSwitches = KillSwitches(),
    val flags: Map<String, Boolean> = emptyMap(),
    val helpVersion: Int,
    val catalogVersion: Long,
    val dailyCredits: Int,
    val trialDailyCredits: Int? = null,
    val links: Links,
) {
    @Serializable
    data class MinAppVersion(val ios: String, val android: String)

    @Serializable
    data class KillSwitches(val companion: Boolean = false, val photo: Boolean = false)

    @Serializable
    data class Links(val terms: String, val privacy: String, val support: String)
}
