// Where the workout code reads the user's weight unit from: the profile's setting (M04's ProfileRepository, bound
// in Koin), so the workout code never depends on the profile package.
package app.repcoach.units

import kotlinx.coroutines.flow.StateFlow

interface UnitsSource {
    val unit: StateFlow<WeightUnit>
}
