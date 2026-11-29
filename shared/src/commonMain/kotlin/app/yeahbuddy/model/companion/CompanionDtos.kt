// M10 companion setup (docs/plans/M10-interfaces.md §1): the persona presets ("coach styles" since the M10 follow-up)
// the user picks from, and the rules the setup screen and the server both apply. The companion itself is CompanionDto
// in model/account (used by /v1/me).
package app.yeahbuddy.model.companion

import kotlinx.serialization.Serializable
import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName

/** One persona preset (`GET /v1/companion/personas`). */
@Serializable
data class PersonaPresetDto(
    val id: String,
    /** Stable lower-case key, e.g. "drill_sergeant" (used in test ids). */
    val key: String,
    val name: String,
    val description: String,
    /** The style's sample line for the setup preview; empty from a server older than the coach styles. */
    val sampleLine: String = "",
    /** Deprecated: M10 builds read 3 lines ([sampleLine] three times); an older server's middle one is its sample. */
    val sampleLines: List<String> = emptyList(),
)

/** Body of `GET /v1/companion/personas`. */
@Serializable
data class PersonaListResponse(val items: List<PersonaPresetDto>)

object CompanionRules {
    /** The faces the user can pick; the server refuses any other emoji. */
    val ALLOWED_FACES = listOf("🦖", "🐺", "🦁", "🐻", "🦅", "🐙")

    /** Renamed for Swift: `NAME_MAX` is a C macro (<sys/syslimits.h>) and broke the framework's ObjC header. */
    @OptIn(ExperimentalObjCName::class)
    @ObjCName("NAME_LENGTH_MAX")
    const val NAME_MAX = 24

    /** The tone every companion reply still carries for M10 builds (the style sets how hard the coach pushes now). */
    const val LEGACY_TONE = 50
}
