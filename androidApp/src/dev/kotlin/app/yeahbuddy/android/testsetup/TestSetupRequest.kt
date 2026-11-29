// DEV BUILDS ONLY (src/dev). What an E2E flow asks the test-setup link for, read from its query:
//   yeahbuddy-e2e://setup?units=lb&health=yes&rest=5
//   units   kg | lb       the weight unit (left out: the app's own choice, kg offline, the country's online)
//   health  yes | no      the health-data consent, like "I agree" / "Not now" in onboarding (default no)
//   rest    1–300         every rest lasts this many seconds (default: the real rules)
//   email, password       M06: sign in to this existing account (Firebase Auth emulator) instead of a new guest; the
//                         account's own onboarding and consents apply, so `health` can't be given with it
// Anything else is refused, so a typo in a flow fails at once instead of testing the wrong state.
package app.yeahbuddy.android.testsetup

import app.yeahbuddy.model.account.Units
import app.yeahbuddy.rules.RestPolicy

internal data class TestSetupRequest(
    val units: String? = null,
    val healthConsent: Boolean = false,
    val restSeconds: Int? = null,
    val email: String? = null,
    val password: String? = null,
) {
    companion object {
        val KEYS = setOf("units", "health", "rest", "email", "password")

        /** [names] are the query's parameter names; [value] reads one. Throws IllegalArgumentException on a typo. */
        fun parse(names: Set<String>, value: (String) -> String?): TestSetupRequest {
            val unknown = names - KEYS - "" // "setup?" with nothing after it: Android reads one empty name
            require(unknown.isEmpty()) { "unknown test-setup parameters: $unknown" }
            val units = value("units")
            require(units == null || units == Units.KG || units == Units.LB) { "units must be kg or lb: $units" }
            val health = value("health")
            require(health == null || health == "yes" || health == "no") { "health must be yes or no: $health" }
            val rest = value("rest")?.let { it.toIntOrNull() ?: throw IllegalArgumentException("rest: $it") }
            require(rest == null || rest in 1..RestPolicy.MAX_SECONDS) { "rest must be 1–300 s: $rest" }
            val email = value("email")
            val password = value("password")
            require((email == null) == (password == null)) { "email and password go together" }
            require(email == null || '@' in email) { "not an email: $email" }
            require(email == null || health == null) { "health is the account's own: leave it out with email" }
            return TestSetupRequest(
                units = units,
                healthConsent = health == "yes",
                restSeconds = rest,
                email = email,
                password = password,
            )
        }
    }
}
