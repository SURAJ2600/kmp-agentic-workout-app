// The phone-side guard that keeps one person's workouts out of another person's account (plan §9, C7). Every branch
// of SyncOwnership.canSync, including the cases that must never sync.
package app.yeahbuddy.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncOwnershipTest {

    @Test
    fun given_dataOwnedByTheSignedInAccount_when_checked_then_allowed() {
        assertEquals(SyncPermission.ALLOWED, SyncOwnership.canSync("uid-a", false, "uid-a", isGuest = false))
        assertEquals(SyncPermission.ALLOWED, SyncOwnership.canSync("uid-g", false, "uid-g", isGuest = true))
    }

    @Test
    fun given_dataOwnedBySomeoneElse_when_anotherAccountSignsIn_then_denied() {
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync("uid-a", false, "uid-b", isGuest = false))
    }

    @Test
    fun given_dataOwnedBySomeoneElse_when_aGuestStarts_then_denied() {
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync("uid-a", false, "uid-g", isGuest = true))
    }

    @Test
    fun given_ownedDataEvenWithTheLegacyFlag_when_anotherAccountSignsIn_then_denied() {
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync("uid-a", true, "uid-b", isGuest = false))
    }

    @Test
    fun given_nobodySignedIn_when_checked_then_denied() {
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync("uid-a", false, null, isGuest = false))
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync(null, true, null, isGuest = true))
    }

    @Test
    fun given_unownedLocalGuestData_when_aGuestAccountSyncs_then_adopted() {
        assertEquals(SyncPermission.ADOPT, SyncOwnership.canSync(null, false, "uid-g", isGuest = true))
    }

    @Test
    fun given_unownedData_when_aRealAccountSignsIn_then_deniedUntilAddToAccount() {
        assertEquals(SyncPermission.DENIED, SyncOwnership.canSync(null, false, "uid-a", isGuest = false))
    }

    @Test
    fun given_legacyM05Data_when_theFirstAccountSignsIn_then_adopted() {
        assertEquals(SyncPermission.ADOPT, SyncOwnership.canSync(null, true, "uid-a", isGuest = false))
    }
}
