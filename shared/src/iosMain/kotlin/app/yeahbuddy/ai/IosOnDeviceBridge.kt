// What the iOS app implements in Swift (FoundationModelsBridge, M10 S7b) on top of Apple's Foundation Models
// framework (iOS 26+). Callback style like IosAuthBridge: Swift can't reliably implement Kotlin `suspend` interfaces.
// IosOnDeviceEngine turns these into the shared suspend OnDeviceEngine.
package app.yeahbuddy.ai

interface IosOnDeviceBridge {
    /** Calls back with whether the system model can run now (no Apple Intelligence or an old phone: UNAVAILABLE). */
    fun availability(done: (OnDeviceAvailability) -> Unit)

    /** Calls back with the model's answer to [prompt] under [instructions]; null = no answer (or it failed). */
    fun generate(instructions: String, prompt: String, done: (String?) -> Unit)
}
