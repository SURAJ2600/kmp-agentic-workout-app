// The on-device summary line under a finished workout (M10 D20): one short sentence written from the workout's own
// facts. The checks keep a small model honest: one line, at most 100 characters, and no number that isn't in the
// facts (a model that invents "12 sets" when you did 18 is worse than no line).
package app.yeahbuddy.ai

import app.yeahbuddy.workout.WorkoutSummary

class SummarizeWorkout(summary: WorkoutSummary) : OnDeviceTask<String> {
    override val instructions: String = INSTRUCTIONS

    override val prompt: String = factsOf(summary)

    private val allowedNumbers: Set<String> = numbersIn(prompt)

    override fun accept(output: String): String? {
        val line = output.trim().removeSurrounding("\"").trim()
        val ok = line.isNotEmpty() && line.length <= MAX_CHARS && '\n' !in line && '\r' !in line &&
            numbersIn(line).all { it in allowedNumbers }
        return line.takeIf { ok }
    }

    companion object {
        const val MAX_CHARS = 100

        const val INSTRUCTIONS = "You are a friendly gym coach. Write ONE short encouraging sentence (under 100 " +
            "characters) about the finished workout described below. Use only the facts given; do not add numbers " +
            "that are not in them. Plain text, no emojis, no quotes."

        private val NUMBER = Regex("\\d+(?:[.,]\\d+)*")

        /** Every number in [text], with and without thousands commas ("9,840" also allows "9840"). */
        internal fun numbersIn(text: String): Set<String> =
            NUMBER.findAll(text).flatMap { sequenceOf(it.value, it.value.replace(",", "")) }.toSet()

        internal fun factsOf(s: WorkoutSummary): String = buildList {
            add("Workout: ${s.title}")
            add("Duration: ${s.duration.text}")
            add("Sets: ${s.counts.text}")
            add("Volume: ${s.volume.text}")
            if (s.prs.isEmpty()) {
                add("Personal records: none")
            } else {
                add("Personal records: " + s.prs.joinToString("; ") { "${it.exerciseName} ${it.label} ${it.value}" })
            }
        }.joinToString("\n")
    }
}
