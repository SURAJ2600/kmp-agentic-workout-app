// Dev-only E2E short rests: what the test-setup link saved is what WorkoutRepository gets; nothing saved = real rests.
package app.yeahbuddy.android.testsetup

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// detekt's test-folder exclusion doesn't cover src/testDev: given_when_then names and literal test values are fine.
@Suppress("FunctionNaming", "MagicNumber")
@RunWith(RobolectricTestRunner::class) // real SharedPreferences
class DevRestOverrideTest {

    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun given_nothingSaved_when_read_then_null() {
        assertNull(DevRestOverride(context).seconds())
    }

    @Test
    fun given_fiveSecondsSaved_when_readByAnotherInstance_then_five_andNullAgainOnceCleared() {
        DevRestOverride(context).save(5)

        assertEquals(5, DevRestOverride(context).seconds()) // survives the app being killed (a new instance)
        DevRestOverride(context).save(null)
        assertNull(DevRestOverride(context).seconds())
    }
}
