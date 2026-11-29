// The phone's own language model on iOS (M10 S7b): Apple's Foundation Models framework (iOS 26+, Apple Intelligence
// on). Shared code asks through IosOnDeviceBridge (callbacks); IosOnDeviceEngine makes that a suspend call with a 3 s
// limit. Anything short of "ready now" is UNAVAILABLE or DOWNLOADING, and the summary line is simply hidden: nothing is
// downloaded or switched on from here (M10 D20). Built with an SDK without the framework, it is always unavailable.
// Android twin: androidApp ai/MlKitOnDeviceEngine.kt.
import Foundation
import Shared
#if canImport(FoundationModels)
    import FoundationModels
#endif

final class FoundationModelsBridge: IosOnDeviceBridge {
    func availability(done: @escaping (OnDeviceAvailability) -> Void) {
        done(Self.currentAvailability())
    }

    func generate(instructions: String, prompt: String, done: @escaping (String?) -> Void) {
        #if canImport(FoundationModels)
            if #available(iOS 26, *) {
                Self.answer(instructions: instructions, prompt: prompt, reply: Reply(done))
                return
            }
        #endif
        done(nil)
    }

    private static func currentAvailability() -> OnDeviceAvailability {
        #if canImport(FoundationModels)
            if #available(iOS 26, *) {
                return OnDeviceAvailabilityMapping.map(SystemLanguageModel.default.availability)
            }
        #endif
        return .unavailable
    }

    #if canImport(FoundationModels)
        @available(iOS 26, *)
        private static func answer(instructions: String, prompt: String, reply: Reply) {
            Task {
                let text = await respond(instructions: instructions, prompt: prompt)
                reply.send(text)
            }
        }

        @available(iOS 26, *)
        private static func respond(instructions: String, prompt: String) async -> String? {
            // A new session per task: no history carries over between workouts.
            let session = LanguageModelSession(instructions: instructions)
            return try? await session.respond(to: prompt).content
        }
    #endif
}

/// Hands the answer back once, from whatever thread the model finished on (Kotlin's completion is thread-safe).
private final class Reply: @unchecked Sendable {
    private let done: (String?) -> Void

    init(_ done: @escaping (String?) -> Void) {
        self.done = done
    }

    func send(_ text: String?) {
        done(text)
    }
}

#if canImport(FoundationModels)
    /// Foundation Models' availability in the shared words. "Model not ready" means it is still downloading.
    @available(iOS 26, *)
    enum OnDeviceAvailabilityMapping {
        static func map(_ availability: SystemLanguageModel.Availability) -> OnDeviceAvailability {
            switch availability {
            case .available: .available
            case .unavailable(.modelNotReady): .downloading
            case .unavailable: .unavailable
            }
        }
    }
#endif
