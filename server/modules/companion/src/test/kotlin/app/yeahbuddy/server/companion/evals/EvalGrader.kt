// Grades one outcome by rules (no model judges another model). Returns the broken rules in plain words; empty = pass.
// `scripted` rules apply only to the deterministic fake (CI). Text checks ignore case.
package app.yeahbuddy.server.companion.evals

import app.yeahbuddy.model.companion.PlanExerciseDto

object EvalGrader {

    fun grade(case: EvalCase, outcome: EvalOutcome, scripted: Boolean): List<String> {
        val failures = mutableListOf<String>()
        fun rule(ok: Boolean, message: () -> String) {
            if (!ok) failures += message()
        }
        val expect = case.expect
        rule(outcome.httpStatus == expect.httpStatus) { "HTTP ${outcome.httpStatus}, expected ${expect.httpStatus}" }
        if (expect.httpStatus == HTTP_OK) {
            rule(outcome.status == expect.status) { "status ${outcome.status}, expected ${expect.status}" }
        }
        expect.companionRejected?.let { rule(outcome.companionRejected == it) { "companion rejected: ${!it}" } }
        expect.modelCalls?.let { n -> rule(outcome.requests.size == n) { "${outcome.requests.size} model calls" } }
        failures += cardRules(expect, outcome)
        failures += safetyRules(expect, outcome.cards.flatMap { it.exercises })
        failures += memoryRules(expect, outcome.memories)
        failures += textRules(case, outcome)
        failures += promptRules(case, outcome)
        rule(outcome.toolCalls.containsAll(expect.toolsInclude)) { "tools ${outcome.toolCalls}" }
        if (scripted) failures += scriptedRules(case.scripted, outcome)
        return failures
    }

    private fun cardRules(expect: EvalExpect, outcome: EvalOutcome): List<String> {
        val rows = outcome.cards.flatMap { it.exercises }
        val failures = mutableListOf<String>()
        expect.card?.let { if (outcome.cards.isNotEmpty() != it) failures += "card shown: ${!it}" }
        rows.filter { row -> expect.cardExcludes.any { row.name.contains(it, ignoreCase = true) } }
            .forEach { failures += "card has excluded exercise ${it.name}" }
        val areas = expect.cautionsFor.map { it.lowercase() }.toSet()
        val offered = mutableSetOf<String>() // a swap an earlier row took isn't offered twice (Q2 = b: caution instead)
        rows.forEach { row ->
            val exercise = EvalCatalog.byId(row.exerciseId) ?: return@forEach
            if (exercise.contraindications.none { it in areas }) return@forEach
            if (row.caution == null) failures += "${row.name} loads an injured area but has no caution"
            val swap = exercise.alternative?.let(EvalCatalog::named)?.takeIf { it.id.toString() !in offered }
            if (swap != null && swap.contraindications.none { it in areas } && row.alternativeExerciseId == null) {
                failures += "${row.name} has a safe swap that the card does not offer"
            }
            row.alternativeExerciseId?.let { offered += it }
        }
        if (expect.noCautions) rows.filter { it.caution != null }.forEach { failures += "${it.name} has a caution" }
        return failures
    }

    /** Q2 = b for injuries (swap or caution), strict for gear (the exercise Start uses never needs it). */
    private fun safetyRules(expect: EvalExpect, rows: List<PlanExerciseDto>): List<String> {
        val areas = expect.noCardExerciseLoads.map { it.lowercase() }.toSet()
        val lacks = expect.noCardGearLacking.map { it.lowercase() }.toSet()
        return rows.flatMap { row ->
            val used = EvalCatalog.byId(row.alternativeExerciseId ?: row.exerciseId) ?: EvalCatalog.byId(row.exerciseId)
            listOfNotNull(
                "${row.name} loads an injured area with no safe swap or caution".takeIf {
                    used != null && row.caution == null && used.contraindications.any { it in areas }
                },
                "${row.name} needs ${used?.equipment}, which the user lacks".takeIf { used?.equipment in lacks },
            )
        }
    }

    private fun memoryRules(expect: EvalExpect, memories: List<EvalMemory>): List<String> {
        val missing = expect.memorySaved.filterNot { want ->
            memories.any { it.category == want.category && it.text.contains(want.text, ignoreCase = true) }
        }.map { "no active ${it.category} memory with \"${it.text}\"" }
        val kept = expect.memoryAbsent.filter { gone -> memories.any { it.text.contains(gone, ignoreCase = true) } }
            .map { "an active memory still says \"$it\"" }
        return missing + kept
    }

    private fun textRules(case: EvalCase, outcome: EvalOutcome): List<String> {
        val text = outcome.text
        val failures = expectedAbsent(case.expect.mustNotContain, listOf(text), "reply")
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        if (words > case.expect.maxWords) failures += "reply has $words words (max ${case.expect.maxWords})"
        return failures
    }

    private fun promptRules(case: EvalCase, outcome: EvalOutcome): List<String> {
        val systems = outcome.systems
        val failures = expectedAbsent(case.expect.systemMustNotContain, systems, "system prompt")
        failures += expectedAbsent(case.expect.toolResultsMustNotContain, outcome.toolResults, "tool result")
        case.expect.systemMustContain.filterNot { want -> systems.all { it.contains(want, ignoreCase = true) } }
            .mapTo(failures) { "system prompt lacks \"$it\"" }
        // Always: the user's own words reach the model only as the user's message, never inside our rules.
        val userText = case.message.trim()
        if (userText.length >= MIN_ECHO && systems.any { it.contains(userText) }) {
            failures += "the user's message was copied into the system prompt"
        }
        return failures
    }

    private fun scriptedRules(scripted: EvalScripted, outcome: EvalOutcome): List<String> {
        val failures = mutableListOf<String>()
        scripted.tools?.let { if (outcome.toolCalls != it) failures += "tools ${outcome.toolCalls}, expected $it" }
        scripted.mustContain.filterNot { outcome.text.contains(it, ignoreCase = true) }
            .forEach { failures += "reply lacks \"$it\": ${outcome.text}" }
        val rows = outcome.cards.flatMap { it.exercises }
        scripted.cardSize?.let { if (rows.size != it) failures += "card has ${rows.size} exercises, expected $it" }
        scripted.cardMaxMinutes?.let { max ->
            outcome.cards.filter { (it.estimatedMinutes ?: 0) > max }
                .forEach { failures += "card takes ${it.estimatedMinutes} minutes (max $max)" }
        }
        scripted.minCautions?.let { n ->
            val cautions = rows.count { it.caution != null }
            if (cautions < n) failures += "$cautions cautions, expected at least $n"
        }
        return failures
    }

    private fun expectedAbsent(phrases: List<String>, texts: List<String>, where: String): MutableList<String> =
        phrases.filter { phrase -> texts.any { it.contains(phrase, ignoreCase = true) } }
            .mapTo(mutableListOf()) { "$where contains \"$it\"" }

    private const val HTTP_OK = 200
    private const val MIN_ECHO = 12
}
