// The Swift glue around the shared program Stores: list states mapped (including the normal "no programs yet"),
// detail shown and followed, the variant switch forwarded, and the Stores closed when the models go away.
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ProgramModelsTests {
    @Test func given_noPrograms_then_listIsEmpty() {
        let model = ProgramListModel(store: FakeProgramListSource(ProgramListStateEmpty.shared))

        guard case .empty = model.content else {
            Issue.record("expected empty, got \(model.content)")
            return
        }
    }

    @Test func given_observing_when_programsArrive_then_groupsShow() async {
        let source = FakeProgramListSource()
        let model = ProgramListModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(ProgramListStateContent(groups: WorkoutPreviewData.programGroups()))
        await waitUntil {
            if case .groups = model.content {
                true
            } else {
                false
            }
        }

        guard case let .groups(groups) = model.content else {
            Issue.record("expected groups, got \(model.content)")
            return
        }
        #expect(groups.map(\.label) == ["Push", "Pull"])
        #expect(groups.first?.programs.map(\.locationLabel) == ["Gym", "Home"])
        observing.cancel()
    }

    @Test func given_listModelReleased_then_storeClosed() {
        let source = FakeProgramListSource()
        var model: ProgramListModel? = ProgramListModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }

    @Test func given_detail_when_shown_then_storeShowsItAndStateFollows() async {
        let source = FakeProgramDetailSource()
        let model = ProgramDetailModel(store: source)
        let showing = Task { await model.show("pull-gym") }
        await waitUntil { source.shown == ["pull-gym"] }

        source.emit(ProgramDetailStateContent(program: WorkoutPreviewData.programDetail()))
        await waitUntil {
            if case .program = model.content {
                true
            } else {
                false
            }
        }

        guard case let .program(program) = model.content else {
            Issue.record("expected program, got \(model.content)")
            return
        }
        #expect(program.unavailable == "1 exercise unavailable")
        #expect(program.variants.map(\.label) == ["Gym", "Home", "Bodyweight"])
        showing.cancel()
    }

    @Test func given_detail_when_variantPicked_then_storeFlipsToIt() {
        let source = FakeProgramDetailSource()
        let model = ProgramDetailModel(store: source)

        model.selectVariant("pull-home")

        #expect(source.shown == ["pull-home"])
    }

    @Test func given_programGone_then_detailSaysNotFound() async {
        let source = FakeProgramDetailSource()
        let model = ProgramDetailModel(store: source)
        let showing = Task { await model.show("gone") }
        await waitUntil { !source.shown.isEmpty }

        source.emit(ProgramDetailStateNotFound.shared)
        await waitUntil { model.content.isNotFound }

        #expect(model.content.isNotFound)
        showing.cancel()
    }

    @Test func given_detailModelReleased_then_storeClosed() {
        let source = FakeProgramDetailSource()
        var model: ProgramDetailModel? = ProgramDetailModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}
