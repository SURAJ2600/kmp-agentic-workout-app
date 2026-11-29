// What gear a sentence says you have or lack: negation words, clauses, synonyms, plurals.
package app.yeahbuddy.server.memory

import kotlin.test.Test
import kotlin.test.assertEquals

class EquipmentParserTest {

    private fun parse(text: String) = EquipmentParser.parse(text).entities()

    @Test
    fun negations_meanLacking() {
        assertEquals(listOf("lacks:barbell"), parse("no barbell"))
        assertEquals(listOf("lacks:barbell"), parse("I don't have a barbell"))
        assertEquals(listOf("lacks:barbell"), parse("I DON’T own a Barbell."))
        assertEquals(listOf("lacks:barbell", "lacks:dumbbell"), parse("I don't have a barbell or dumbbells"))
        assertEquals(listOf("lacks:cable"), parse("training without cables"))
    }

    @Test
    fun plainMentions_meanHaving() {
        assertEquals(listOf("has:dumbbell"), parse("dumbbells to 25 kg"))
        assertEquals(listOf("has:kettlebells"), parse("I've got a 16 kg KB"))
        assertEquals(listOf("has:e-z curl bar"), parse("an EZ bar at home"))
        assertEquals(listOf("has:body only"), parse("bodyweight only"))
    }

    @Test
    fun clauses_keepEachNegationToItsOwnPart() {
        assertEquals(listOf("has:dumbbell", "lacks:barbell"), parse("I have dumbbells but no barbell"))
        assertEquals(listOf("has:dumbbell", "lacks:barbell"), parse("no barbell, only dumbbells"))
        assertEquals(listOf("has:bands", "lacks:machine"), parse("I don't have machines and I have bands"))
    }

    @Test
    fun hadAndLacking_countsAsLacking() {
        assertEquals(listOf("lacks:barbell"), parse("I have a barbell. Actually no barbell"))
    }

    @Test
    fun noGear_isEmpty() {
        assertEquals(emptyList(), parse("my knee hurts"))
        assertEquals(emptyList(), parse(""))
    }
}
