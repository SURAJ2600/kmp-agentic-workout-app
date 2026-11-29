// Body of POST/GET /v1/me (OpenAPI schema `Me`): the signed-in user, their onboarding profile, what they can
// access, and their companion (null until they create one). One class shared by the server and the apps.
package app.yeahbuddy.model.account

import app.yeahbuddy.model.companion.CompanionRules
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable
data class MeResponse(
    val user: UserDto,
    val profile: ProfileDto,
    val access: AccessDto,
    val companion: CompanionDto? = null,
    /**
     * True only on the POST /v1/me that created this account (M17: the apps show the welcome notice once). Servers
     * before M17 never send it, so it defaults to false.
     */
    val created: Boolean = false,
)

/** OpenAPI schema `Companion` (generated as `CompanionSettings`). Created in M10; null in M02. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class CompanionDto(
    val name: String,
    val emoji: String,
    val personaPresetId: String,
    /**
     * Deprecated and ignored: the coach style replaced the tone slider. Always written (the server's Json leaves
     * defaults out), because M10 builds still require it.
     */
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val tone: Int = CompanionRules.LEGACY_TONE,
)
