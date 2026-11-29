// E2E tests (Maestro) find views by these ids, so they must be unique and use one naming style.
package app.yeahbuddy.testing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TestIdsTest {

    @Test
    fun given_allTestIds_when_checked_then_uniqueAndSnakeCase() {
        val ids = TestIds.all

        assertEquals(ids.size, ids.toSet().size, "duplicate test ids: $ids")
        // Later parts may be an index ("chat_suggestion_0"); the first part is always a word.
        ids.forEach { assertTrue(Regex("[a-z]+(_[a-z0-9]+)*").matches(it), "not snake_case: $it") }
    }

    @Test
    fun given_m10KeyedIds_when_listed_then_everyFaceSuggestionPersonaAndReasonIsIn() {
        val expected = listOf(
            "companion_face_0",
            "companion_face_5",
            "chat_suggestion_0",
            "chat_suggestion_2",
            "companion_persona_drill_sergeant",
            "report_reason_not_helpful",
        )

        expected.forEach { assertTrue(it in TestIds.all, "missing $it") }
        assertTrue("companion_face_6" !in TestIds.all)
    }
}
