// M10: a workout the coach proposed in chat (a plan card), as the start machinery needs it. Starting it is a normal
// phone-side start (M10 D1): the same planner, the same "Discard and start new?" dialog and the same session screen.
// The card's rep range and rest win over the user's own settings, like a repeat; weights come from the progression
// rule.
package app.yeahbuddy.workout

/** The plan card [cardId] to start; [exercises] in the card's order. */
data class CompanionPlan(val cardId: String, val title: String, val exercises: List<CompanionPlanExercise>)

data class CompanionPlanExercise(
    val exerciseId: String,
    /** The card's name, shown when the exercise isn't on this phone. */
    val name: String,
    val sets: Int,
    val repMin: Int,
    val repMax: Int,
    val restSeconds: Int?,
)

/** How a companion plan's start ended (the "Discard and start new?" dialog may come in between). */
sealed interface CompanionStartResult {
    data class Started(val workoutId: String) : CompanionStartResult

    /** Another workout is open: the app shell asks "Discard and start new?" (the plan waits for the answer). */
    data object AlreadyActive : CompanionStartResult

    /** None of the plan's exercises is on this phone (or all are hidden). */
    data object NotFound : CompanionStartResult
}

/** Hears how each companion plan's start ended. The chat marks its card and tells the server (M10 D1). */
fun interface CompanionStartListener {
    suspend fun onCompanionStart(cardId: String, result: CompanionStartResult)

    companion object {
        val None = CompanionStartListener { _, _ -> }
    }
}
