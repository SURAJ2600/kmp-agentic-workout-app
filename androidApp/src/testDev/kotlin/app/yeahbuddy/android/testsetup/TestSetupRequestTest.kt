// Dev-only E2E shortcut: the test-setup link's query becomes a request, and a typo fails instead of being ignored.
package app.yeahbuddy.android.testsetup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// detekt's test-folder exclusion doesn't cover src/testDev: given_when_then names and literal test values are fine.
@Suppress("FunctionNaming", "MagicNumber")
class TestSetupRequestTest {

    private fun parse(vararg query: Pair<String, String>): TestSetupRequest {
        val map = query.toMap()
        return TestSetupRequest.parse(map.keys) { map[it] }
    }

    @Test
    fun given_noParameters_when_parsed_then_noUnit_healthDeclined_realRests() {
        assertEquals(TestSetupRequest(units = null, healthConsent = false, restSeconds = null), parse())
    }

    @Test
    fun given_everyParameter_when_parsed_then_theyAreAllKept() {
        assertEquals(
            TestSetupRequest(units = "lb", healthConsent = true, restSeconds = 5),
            parse("units" to "lb", "health" to "yes", "rest" to "5"),
        )
        assertEquals(TestSetupRequest(units = "kg"), parse("units" to "kg", "health" to "no"))
    }

    @Test
    fun given_anEmptyQuery_when_parsed_then_defaults() {
        // Android's Uri reads "yeahbuddy-e2e://setup?" (a flow with no options) as one parameter with an empty name.
        assertEquals(TestSetupRequest(), TestSetupRequest.parse(setOf("")) { null })
    }

    @Test
    fun given_anUnknownParameter_when_parsed_then_refused() {
        assertFailsWith<IllegalArgumentException> { parse("unit" to "kg") }
    }

    @Test
    fun given_badValues_when_parsed_then_refused() {
        listOf(
            "units" to "stone",
            "health" to "maybe",
            "rest" to "five",
            "rest" to "0",
            "rest" to "301",
        ).forEach { bad ->
            assertFailsWith<IllegalArgumentException>(bad.toString()) { parse(bad) }
        }
    }

    @Test
    fun given_anEmailAndPassword_when_parsed_then_kept_withUnitsAndRest() {
        assertEquals(
            TestSetupRequest(units = "lb", restSeconds = 5, email = "a@x.com", password = "secret123"),
            parse("email" to "a@x.com", "password" to "secret123", "units" to "lb", "rest" to "5"),
        )
    }

    @Test
    fun given_badEmailParameters_when_parsed_then_refused() {
        listOf(
            listOf("email" to "a@x.com"), // no password
            listOf("password" to "secret123"), // no email
            listOf("email" to "not-an-email", "password" to "secret123"),
            listOf("email" to "a@x.com", "password" to "secret123", "health" to "yes"), // the account's own
        ).forEach { bad ->
            val query = bad.toMap()
            assertFailsWith<IllegalArgumentException>(bad.toString()) {
                TestSetupRequest.parse(query.keys) { query[it] }
            }
        }
    }

    @Test
    fun given_theEdgesOfTheRestRange_when_parsed_then_accepted() {
        assertEquals(1, parse("rest" to "1").restSeconds)
        assertEquals(300, parse("rest" to "300").restSeconds)
    }
}
