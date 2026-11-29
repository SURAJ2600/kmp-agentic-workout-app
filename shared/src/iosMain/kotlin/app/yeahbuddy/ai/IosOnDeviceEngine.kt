// The shared OnDeviceEngine on iOS: Apple Foundation Models through the Swift IosOnDeviceBridge. OnDeviceModel adds
// the 3 s limit and the error boundary; a reply that arrives after that limit is dropped here.
package app.yeahbuddy.ai

import app.yeahbuddy.platform.awaitCallback

class IosOnDeviceEngine(private val bridge: IosOnDeviceBridge) : OnDeviceEngine {
    override suspend fun availability(): OnDeviceAvailability = awaitCallback(bridge::availability)

    override suspend fun generateText(instructions: String, prompt: String): String? =
        awaitCallback { done -> bridge.generate(instructions, prompt, done) }
}
