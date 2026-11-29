// Gear a user has or lacks, read from what they wrote: "no barbell" / "I don't have a barbell" → lacks barbell,
// "dumbbells to 25 kg" → has dumbbell, "I have dumbbells but no barbell" → both. The text is cut into clauses (at
// punctuation and words like "but"); inside a clause, gear named after a negation word ("no", "not", "without", …) is
// lacking, gear named before it (or with none) is had. Something both had and lacking counts as lacking (safer for
// the plan check). Pure Kotlin.
package app.yeahbuddy.server.memory

/** [has] and [lacks] hold catalog equipment values ("barbell", "e-z curl bar", …). */
data class EquipmentMentions(val has: Set<String>, val lacks: Set<String>) {
    /** As memory entities: "has:dumbbell", "lacks:barbell" (sorted, has first). */
    fun entities(): List<String> =
        has.sorted().map { EntityVocabulary.HAS + it } + lacks.sorted().map { EntityVocabulary.LACKS + it }
}

object EquipmentParser {
    private val CLAUSE_BREAK = Regex(
        "[.,;:!?\\n]|\\b(but|however|though|although|except|whereas|while|and i)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val NEGATIONS = setOf("no", "not", "without", "lack", "lacks", "lacking", "never", "cannot", "none", "nor")

    fun parse(text: String): EquipmentMentions {
        val has = mutableSetOf<String>()
        val lacks = mutableSetOf<String>()
        text.split(CLAUSE_BREAK).forEach { clause ->
            val tokens = EntityVocabulary.tokens(clause)
            val firstNegation = tokens.indexOfFirst { it in NEGATIONS }.takeIf { it >= 0 } ?: Int.MAX_VALUE
            EntityVocabulary.matches(tokens, EntityVocabulary.equipmentWords).forEach { (index, gear) ->
                if (index > firstNegation) lacks += gear else has += gear
            }
        }
        return EquipmentMentions(has - lacks, lacks)
    }
}
