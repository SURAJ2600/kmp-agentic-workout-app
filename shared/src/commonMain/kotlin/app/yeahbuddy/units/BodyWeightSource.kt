// The user's body weight for the calorie estimate. It is health data: the profile (M04's ProfileRepository, bound in
// Koin) gives it only while the `health_ai` consent is current; the workout code only reads it and never stores it.
// Without it, Calories assumes 70 kg and says so.
package app.yeahbuddy.units

fun interface BodyWeightSource {
    /** Body weight in kg, or null when unknown. */
    fun bodyWeightKg(): Double?
}
