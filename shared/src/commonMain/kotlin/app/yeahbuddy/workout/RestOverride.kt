// A fixed rest length that beats RestPolicy, for E2E runs only: the dev Android build binds one (the test-setup
// link's `rest=5`) so a flow that waits for a rest to end waits seconds, not 60–90 s. Staging and prod bind nothing,
// so WorkoutRepository uses RestPolicy as is.
package app.yeahbuddy.workout

fun interface RestOverride {
    /** The rest in seconds for exercises added from now on, or null for the normal rules. */
    fun seconds(): Int?
}
