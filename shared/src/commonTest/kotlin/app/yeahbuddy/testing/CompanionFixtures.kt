// M10/M11 test data: plan and memory cards as the server sends them.
package app.yeahbuddy.testing

import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.MemoryCardAction
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.PlanExerciseDto

object CompanionFixtures {
    fun planCard(id: String, status: String = CardStatus.PROPOSED) = PlanCardDto(
        id = id,
        title = "Push day",
        status = status,
        estimatedMinutes = 40,
        exercises = listOf(
            PlanExerciseDto("bench", "Bench press", sets = 3, repMin = 8, repMax = 12, restSeconds = 90),
            PlanExerciseDto(
                "squat",
                "Back squat",
                sets = 3,
                repMin = 5,
                repMax = 5,
                restSeconds = 120,
                caution = "may load your knee",
            ),
        ),
    )

    /** A memory card for memory "k1" (the event id is [id]). */
    fun memoryCard(
        id: String,
        action: String = MemoryCardAction.SAVED,
        category: String = "injury",
        undone: Boolean = false,
        canUndo: Boolean = true,
    ) = MemoryCardDto(id, "k1", action, "Left knee injured", category, undone, canUndo)
}
