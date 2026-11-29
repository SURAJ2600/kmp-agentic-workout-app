// What onboarding and Profile show for the shared values, the free-text injury note and the body map's layout
// (48pt joints, front view mirrored).
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ProfileTextsTests {
    @Test func scheduleLine_restatesTheAnswer_withRestDays() {
        #expect(
            ProfileTexts.scheduleLine(daysPerWeek: 4, sessionMinutes: 60, trainingDays: [1, 3, 5, 6])
                == "4 sessions of about 60 minutes. Rest days land on "
                + ListFormatter.localizedString(byJoining: ["Tue", "Thu", "Sun"]) + "."
        )
        #expect(
            ProfileTexts.scheduleLine(daysPerWeek: 3, sessionMinutes: 75, trainingDays: [])
                == "3 sessions of 75 minutes or more."
        )
        #expect(ProfileTexts.scheduleLine(daysPerWeek: 3, sessionMinutes: nil, trainingDays: []) == nil)
        #expect(
            ProfileTexts.scheduleLine(daysPerWeek: 1, sessionMinutes: 45, trainingDays: [])
                == "1 session of about 45 minutes."
        )
    }

    @Test func sessionLengthChips_are30to75Plus() {
        #expect(ProfileTexts.sessionLengths.map(\.value) == [30, 45, 60, 75])
        #expect(ProfileTexts.sessionLengthChip(90) == 75) // "75+"
        #expect(ProfileTexts.sessionLengthChip(nil) == nil)
    }

    @Test func trainingDaysRow() {
        #expect(ProfileTexts.trainingDays(daysPerWeek: 4, trainingDays: [6, 1, 3, 5]) == "M W F S")
        #expect(ProfileTexts.trainingDays(daysPerWeek: 3, trainingDays: []) == "3 days a week")
        #expect(ProfileTexts.trainingDays(daysPerWeek: 1, trainingDays: []) == "1 day a week")
        #expect(ProfileTexts.trainingDays(daysPerWeek: nil, trainingDays: []) == "Not set")
    }

    @Test func injuryNames_sayTheUsersSide() {
        #expect(ProfileTexts.injuryName(bodyArea: "knee", side: "left") == "Left knee")
        #expect(ProfileTexts.injuryName(bodyArea: "shoulder", side: "both") == "Shoulder, both sides")
        #expect(ProfileTexts.injuryName(bodyArea: "other", side: nil) == "Other")
        #expect(ProfileTexts.injuryName(bodyArea: "lower_back", side: nil) == "Lower back")
    }

    @Test func bodyStats_inTheUsersUnits() {
        #expect(ProfileTexts.weight(78, units: Units.shared.KG) == "78 kg")
        #expect(ProfileTexts.weight(78, units: Units.shared.LB) == "172 lb")
        #expect(ProfileTexts.height(180, unit: HeightUnits.shared.CM) == "180 cm")
        #expect(ProfileTexts.height(180, unit: HeightUnits.shared.FT_IN) == "5′11″")
        #expect(ProfileTexts.weight(nil, units: Units.shared.KG) == nil)
    }

    @Test func numberBoxes_readCommasAndDots() {
        #expect(NumberInput.decimal("78,5") == 78.5)
        #expect(NumberInput.decimal(" 78 ") == 78)
        #expect(NumberInput.decimal("") == nil)
        #expect(NumberInput.whole("abc") == nil)
        #expect(NumberInput.format(78) == "78")
        #expect(NumberInput.format(78.25) == "78.2")
    }

    @Test func bodyStatsBoxes_startFromTheSavedValues() {
        let text = BodyStatsText(weightKg: 78, heightCm: 180, age: 29, weightUnit: Units.shared.LB)

        #expect(text == BodyStatsText(weightKg: 78, heightCm: 180, age: 29, weightUnit: Units.shared.LB))
        #expect(text.weight == "172")
        #expect(text.height == "180")
        #expect(text.feet == "5")
        #expect(text.inches == "11")
        #expect(text.age == "29")
    }

    @Test func weekdayNames_followISO() {
        #expect(Weekday.name(1) == "Monday")
        #expect(Weekday.short(7) == "Sun")
        #expect(Weekday.letter(8) == "")
    }
}

@MainActor
struct InjuryNoteTests {
    @Test func theNote_goesWithTheFirstPickedArea() {
        let knee = InjuryDto(bodyArea: "knee", side: "left", note: nil)
        let back = InjuryDto(bodyArea: "lower_back", side: nil, note: nil)

        #expect(InjuryNote.target(in: [knee, back]) == knee)
        #expect(String(localized: InjuryNote.caption(for: knee)) == "Added to Left knee.")
    }

    @Test func withNothingPicked_theNoteWaits() {
        #expect(InjuryNote.target(in: []) == nil)
        #expect(String(localized: InjuryNote.caption(for: nil)) == "Pick an area first.")
    }

    @Test func theCaptionOverTheFigure_namesTheSideShown() {
        #expect(String(localized: InjuryNote.viewCaption(for: .front)) == "Front of body")
        #expect(String(localized: InjuryNote.viewCaption(for: .back)) == "Back of body")
    }
}

@MainActor
struct BodyMapLayoutTests {
    @Test func everyJoint_isAtLeast48pt_andInsideTheMap() {
        let bounds = CGRect(origin: .zero, size: BodyMapView.size)
        #expect(BodyMapView.size == CGSize(width: 240, height: 480))
        for view in [BodyView.front, BodyView.back] {
            for region in BodyMap.shared.regions(view: view) {
                let frame = BodyMapView.frame(of: region)
                #expect(frame.width >= 48 && frame.height >= 48, "\(region.id)")
                #expect(bounds.contains(frame), "\(region.id)")
            }
        }
    }

    @Test func frontView_isMirrored_theUsersLeftKneeIsOnTheRight() {
        let front = BodyMap.shared.region(view: .front, bodyArea: "knee", side: "left")
        let back = BodyMap.shared.region(view: .back, bodyArea: "knee", side: "left")
        let middle = BodyMapView.size.width / 2

        #expect((front.map { BodyMapView.frame(of: $0).midX } ?? 0) > middle)
        #expect((back.map { BodyMapView.frame(of: $0).midX } ?? .infinity) < middle)
    }
}
