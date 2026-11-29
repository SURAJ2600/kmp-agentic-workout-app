// M17 (docs/plans/M17-interfaces.md §1): body of `POST /v1/companion/reset` (204). The name, style, chat and cards
// always go; memory goes too only when [deleteMemory] is true. The workout log always stays.
package app.yeahbuddy.model.companion

import kotlinx.serialization.Serializable

@Serializable
data class ResetCompanionRequest(val deleteMemory: Boolean = false)
