import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct TodayModelTests {
    @Test func given_newModel_then_showsTheStoresCurrentState() {
        let model = TodayModel(store: FakeTodaySource(ServerStatusLoading.shared))

        #expect(model.server == .checking)
    }

    @Test func given_observing_when_storeGoesOnline_then_showsVersionAndMinIos() async {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(ServerStatusOnline(serverVersion: "1.2.3+abc1234", minAndroid: "1.0", minIos: "17.0"))
        await waitUntil { model.server != .checking }

        #expect(model.server == .online(version: "1.2.3+abc1234", minIos: "17.0"))
        #expect(model.server.serverVersion == "1.2.3+abc1234")
        #expect(model.server.minIos == "17.0")
        #expect(String(localized: model.server.statusText) == "Online")
        observing.cancel()
    }

    @Test func given_prodBuild_when_online_then_noServerVersionIsShown() {
        // The Store passes a nil version in prod; the model must not invent one.
        let model = TodayModel(
            store: FakeTodaySource(ServerStatusOnline(serverVersion: nil, minAndroid: "1.0", minIos: "17.0"))
        )

        #expect(model.server.serverVersion == nil)
        #expect(model.server.minIos == "17.0")
    }

    @Test(arguments: [
        (ConnectionProblem.noConnection, "Offline: can't reach the server"),
        (ConnectionProblem.serverError, "Offline: the server had a problem"),
        (ConnectionProblem.unexpected, "Offline: something went wrong"),
    ])
    func given_observing_when_storeGoesOffline_then_showsFriendlyText(
        problem: ConnectionProblem,
        text: String
    ) async {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)
        let observing = Task { await model.observe() }

        source.emit(ServerStatusOffline(problem: problem))
        await waitUntil { model.server != .checking }

        #expect(model.server == .offline(problem))
        #expect(String(localized: model.server.statusText) == text)
        #expect(model.server.serverVersion == nil)
        #expect(model.server.minIos == nil)
        observing.cancel()
    }

    @Test func when_refreshTapped_then_storeRefreshes() {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)

        model.refresh()

        #expect(source.refreshCount == 1)
    }

    @Test func given_observationCancelled_when_storeEmits_then_stateNoLongerChanges() async {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)
        let observing = Task { await model.observe() }

        observing.cancel()
        await observing.value // observe() returned: the loop stopped
        source.emit(ServerStatusOffline(problem: .noConnection))
        await Task.yield()

        #expect(model.server == .checking)
    }

    @Test func when_modelIsReleased_then_storeIsClosedOnce() async {
        let source = FakeTodaySource()
        var model: TodayModel? = TodayModel(store: source)
        #expect(model != nil)

        model = nil
        await waitUntil { source.closeCount > 0 }

        #expect(source.closeCount == 1)
    }
}

/// M07: the dashboard's words. The numbers themselves are the shared TodayStore's (tested in :shared); these check
/// how the Swift side turns them into the stats line and the Today card's subtitle.
@MainActor
struct TodayDashboardTextTests {
    private func line(
        sessions: Int32 = 3,
        target: Int32? = 4,
        calories: Int32? = 920,
        streak: Int32 = 3
    ) -> WeekLine {
        WeekLine(
            sessions: sessions,
            target: target.map { KotlinInt(int: $0) },
            volume: StatValue(value: "12,480", label: "kg"),
            caloriesKcal: calories.map { KotlinInt(int: $0) },
            caloriesTip: "Estimated from the exercises and the time — not measured",
            streakWeeks: streak
        )
    }

    @Test func given_fullWeek_then_everyPartIsShown() {
        let stats = TodayStats(line())

        #expect(stats.sessions == "3 of 4 sessions")
        #expect(stats.volume == "12,480 kg")
        #expect(stats.calories == "~920 kcal estimated")
        #expect(stats.caloriesTip == "Estimated from the exercises and the time — not measured")
        #expect(stats.streak == "3-week streak")
    }

    @Test(arguments: [
        (Int32(3), Int32?.none, "3 sessions"),
        (1, nil, "1 session"),
        (0, nil, "0 sessions"),
        (1, 1, "1 of 1 session"),
        (1, 4, "1 of 4 sessions"),
    ])
    func sessionsPart_followsTheTargetAndPlural(sessions: Int32, target: Int32?, text: String) {
        #expect(TodayStats(line(sessions: sessions, target: target)).sessions == text)
    }

    @Test func given_noCalorieEstimate_then_caloriesPartIsHidden() {
        #expect(TodayStats(line(calories: nil)).calories == nil)
    }

    @Test func given_largeCalorieTotal_then_numberIsGrouped() {
        #expect(TodayStats(line(calories: 1020)).calories == "~1,020 kcal estimated")
    }

    @Test func given_noStreak_then_streakPartIsHidden() {
        #expect(TodayStats(line(streak: 0)).streak == nil)
        #expect(TodayStats(line(streak: 1)).streak == "1-week streak")
    }

    @Test(arguments: [
        (Int32?.none, "Not trained in the last 4 weeks"),
        (0, "Trained today"),
        (1, "Last trained yesterday"),
        (2, "Last trained 2 days ago"),
        (8, "Last trained 8 days ago"),
    ])
    func subtitle_followsDaysSinceTrained(days: Int32?, text: String) {
        let plan = TodayPlan(split: "pull", title: "Pull day", daysSinceTrained: days.map { KotlinInt(int: $0) })

        #expect(TodayStats.subtitle(plan) == text)
    }

    @Test func given_observing_when_dashboardArrives_then_modelShowsStatsAndSubtitle() async {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)
        #expect(model.stats == nil) // loading: no stats line yet
        #expect(model.subtitle == nil)
        let observing = Task { await model.observe() }

        source.emit(state: TodayState(
            loading: false,
            date: nil,
            week: [],
            stats: line(target: nil, calories: nil, streak: 0),
            suggestion: TodayPlan(split: "legs", title: "Leg day", daysSinceTrained: KotlinInt(int: 1)),
            balance: [],
            figure: [],
            recent: [],
            isEmpty: false,
            server: ServerStatusLoading.shared
        ))
        await waitUntil { model.stats != nil }

        #expect(model.stats?.sessions == "3 sessions")
        #expect(model.stats?.calories == nil)
        #expect(model.stats?.streak == nil)
        #expect(model.subtitle == "Last trained yesterday")
        observing.cancel()
    }

    @Test func when_startTapped_then_storeStartsTheSuggestion() {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)

        model.startSuggested()

        #expect(source.startCount == 1)
    }

    @Test func when_appResumes_then_storeReReadsNow() {
        let source = FakeTodaySource()
        let model = TodayModel(store: source)

        model.onResume()

        #expect(source.resumeCount == 1)
    }

    @Test func serverCard_isOffByDefault_andOnOnlyWhenAsked() {
        #expect(!TodayModel(store: FakeTodaySource()).showsServerCard)
        #expect(TodayModel(store: FakeTodaySource(), showsServerCard: true).showsServerCard)
    }
}

/// Which Today blocks show, and how dark the muscle figure draws each shade (same as Android).
@MainActor
struct TodaySectionsTests {
    @Test func given_noWorkoutsYet_then_onlyHeaderCardAndEmptyHistoryShow() {
        let sections = TodaySections(TodayPreviewData.empty())

        #expect(!sections.showsWeek) // no strip, no stats line
        #expect(!sections.showsBalance)
        #expect(!sections.showsRecent)
        #expect(sections.showsEmptyHistory)
    }

    @Test func given_workouts_then_everyBlockShows_andNoEmptyState() {
        let sections = TodaySections(TodayPreviewData.state())

        #expect(sections.showsWeek)
        #expect(sections.showsBalance)
        #expect(sections.showsRecent)
        #expect(!sections.showsEmptyHistory)
    }

    @Test func shades_matchTheDesignColorMix() {
        #expect(Shade.companion.share(level: 0) == 0) // plain surfaceRaised
        #expect([1, 2, 3, 4].map { Shade.companion.share(level: Int32($0)) } == [0.30, 0.55, 0.80, 1.0])
    }
}
