// Fixed companion states for previews and the Swift tests (never starts Koin or hits the network). The words come
// from shared CompanionText, as in the app.
import Shared

#if DEBUG
    enum CompanionPreviewData {
        static func header() -> ChatHeader {
            ChatHeader(emoji: "🦖", name: "Rex", personaName: "Real coach", showCredits: false)
        }

        static func persona(_ key: String = "coach", name: String = "Real coach") -> PersonaPresetDto {
            PersonaPresetDto(
                id: "p-\(key)",
                key: key,
                name: name,
                description: "Honest and demanding. Pushes you and explains the plan.",
                sampleLine: "Good. Now two more sets, same weight, clean reps.",
                sampleLines: []
            )
        }

        static func setup(
            name: String = "Rex",
            canSave: Bool = true,
            error: String? = nil,
            isEdit: Bool = false,
            confirmingReset: Bool = false
        ) -> CompanionSetupUiState {
            let personas = [persona(), persona("friend", name: "Friend")]
            return CompanionSetupUiState(
                personas: personas,
                name: name,
                emoji: "🦖",
                personaId: personas.first?.id,
                previewLine: CompanionText.shared.preview(
                    emoji: "🦖",
                    name: name,
                    sampleLine: "Good. Now two more sets, same weight, clean reps."
                ),
                canSave: canSave,
                busy: false,
                error: error,
                isEdit: isEdit,
                title: isEdit ? CompanionText.shared.EDIT_TITLE : CompanionText.shared.SETUP_TITLE,
                faces: CompanionRules.shared.ALLOWED_FACES,
                loading: false,
                canReset: isEdit,
                confirmingReset: confirmingReset,
                resetTitle: isEdit ? CompanionText.shared.resetTitle(name: name) : ""
            )
        }

        static func planCard(status: PlanCardStatus) -> PlanCardUi {
            let text = CompanionText.shared
            return PlanCardUi(
                cardId: "card-1",
                title: "Pull day · knee-friendly",
                summary: text.planSummary(exercises: 3, minutes: 50),
                rows: [
                    PlanRowUi(
                        exerciseId: "e1",
                        name: "Barbell row",
                        detail: text.planRow(sets: 4, repMin: 8, repMax: 8, weight: "80 kg"),
                        weightText: "80 kg",
                        caution: nil,
                        swapNote: nil
                    ),
                    PlanRowUi(
                        exerciseId: "e2",
                        name: "Lat pulldown",
                        detail: text.planRow(sets: 3, repMin: 8, repMax: 12, weight: nil),
                        weightText: nil,
                        caution: nil,
                        swapNote: nil
                    ),
                    PlanRowUi(
                        exerciseId: "e3",
                        name: "Hip thrust",
                        detail: text.planRow(sets: 3, repMin: 10, repMax: 10, weight: nil),
                        weightText: nil,
                        caution: nil,
                        swapNote: text.swapNote(
                            replaced: "Good morning",
                            reason: SwapReason.shared.INJURY,
                            area: "lower back"
                        )
                    ),
                ],
                status: status
            )
        }

        static func memoryChip(state: ChipState) -> MemoryChipUi {
            MemoryChipUi(
                cardId: "mc-1",
                memoryId: "mem-1",
                text: MemoryText.shared.chipSaved(text: "Left knee injured"),
                a11yText: MemoryText.shared.chipA11y(text: "Left knee injured"),
                state: state,
                canUndo: state == .idle
            )
        }

        static func chat(banner: ChatBanner? = nil, input: String = "") -> ChatUiState {
            let messages: [ChatItem] = [
                ChatItemUser(
                    id: "m1",
                    text: "Knee's sore after Saturday's run. Can I still train today?",
                    failed: false
                ),
                ChatItemAssistant(
                    id: "r1",
                    text: "Yes. Pull day barely loads the knee. I've left out anything with a deep knee bend.",
                    streaming: false,
                    blocked: false,
                    reported: false,
                    canReport: true
                ),
                ChatItemMemory(chip: memoryChip(state: .idle)),
                ChatItemPlan(card: planCard(status: .proposed)),
                ChatItemUser(id: "m2", text: "Can I swap the row?", failed: true),
            ]
            return state(messages: messages, banner: banner, input: input, loading: false)
        }

        static func emptyChat() -> ChatUiState {
            state(messages: [], banner: nil, input: "", loading: false, suggestions: CompanionText.shared.SUGGESTIONS)
        }

        static func state(
            messages: [ChatItem],
            banner: ChatBanner?,
            input: String,
            loading: Bool,
            suggestions: [String] = []
        ) -> ChatUiState {
            let text = CompanionText.shared
            return ChatUiState(
                header: header(),
                messages: messages,
                input: input,
                canSend: !input.isEmpty,
                sending: false,
                typing: false,
                banner: banner,
                suggestions: suggestions,
                inputCounter: nil,
                inputPlaceholder: text.inputPlaceholder(name: "Rex"),
                typingText: text.typing(name: "Rex"),
                loading: loading,
                canLoadOlder: false
            )
        }
    }
#endif
