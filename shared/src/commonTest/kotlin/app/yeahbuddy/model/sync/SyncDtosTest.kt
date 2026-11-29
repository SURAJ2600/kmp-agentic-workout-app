// Contract test for the sync bodies: the JSON from docs/plans/M06-sync.md §4 must decode into the shared DTOs and
// encode back to exactly the same JSON (no renamed, missing or extra field). Strict settings everywhere except where
// a test checks the app's tolerant decoder.
package app.yeahbuddy.model.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SyncDtosTest {

    // Strict: unknown keys fail decoding.
    private val strict = Json

    // What the app's ApiClient uses.
    private val app = Json { ignoreUnknownKeys = true }

    @Test
    fun given_contractPushJson_when_decoded_then_everyRecordArrivesAsItsDto() {
        val request = strict.decodeFromString<PushRequest>(PUSH_JSON)

        assertEquals(
            listOf(workout(), workoutExercise(), set(), personalRecord(), setting()),
            request.changes.map { it.decodeRecord(strict) },
        )
        assertEquals(
            listOf(
                SyncEntity.WORKOUT,
                SyncEntity.WORKOUT_EXERCISE,
                SyncEntity.SET,
                SyncEntity.PERSONAL_RECORD,
                SyncEntity.USER_EXERCISE_SETTING,
            ),
            request.changes.map { it.entity },
        )
    }

    @Test
    fun given_pushBuiltFromDtos_when_encoded_then_itEqualsTheContractJson() {
        val request = PushRequest(
            listOf(
                SyncChange.of("c1", workout()),
                SyncChange.of("c2", workoutExercise()),
                SyncChange.of("c3", set()),
                SyncChange.of("c4", personalRecord()),
                SyncChange.of("c5", setting()),
            ),
        )

        assertEquals(parse(PUSH_JSON), strict.encodeToJsonElement(PushRequest.serializer(), request))
    }

    @Test
    fun given_nullFields_when_encoded_then_nullsAreWrittenOut_andServerFieldsLeftOut() {
        val record = SyncChange.of("c1", workout()).record

        assertEquals(JsonNull, record["programId"])
        assertEquals(JsonNull, record["title"])
        assertEquals(JsonNull, record["notes"])
        assertFalse("serverVersion" in record)
        assertFalse("exerciseName" in SyncChange.of("c2", workoutExercise()).record)
    }

    @Test
    fun given_contractPullJson_when_decoded_then_serverVersionAndExerciseNameArrive_andItEncodesBack() {
        val result = strict.decodeFromString<PullResult>(PULL_JSON)

        assertEquals(
            PullResult(
                cursor = 10512,
                hasMore = false,
                fullResyncRequired = false,
                workouts = listOf(workout().copy(serverVersion = 10450)),
                workoutExercises = listOf(
                    workoutExercise().copy(serverVersion = 10451, exerciseName = "Barbell Bench Press - Medium Grip"),
                ),
                sets = listOf(set().copy(serverVersion = 10452)),
                personalRecords = listOf(personalRecord().copy(serverVersion = 10453)),
                userExerciseSettings = listOf(setting().copy(serverVersion = 10454)),
            ),
            result,
        )
        assertEquals(parse(PULL_JSON), strict.encodeToJsonElement(PullResult.serializer(), result))
    }

    @Test
    fun given_pullWithoutFullResyncFlag_when_decoded_then_itDefaultsToFalse() {
        val body = """{"cursor":0,"hasMore":false,"workouts":[],"workoutExercises":[],"sets":[],""" +
            """"personalRecords":[],"userExerciseSettings":[]}"""

        assertFalse(strict.decodeFromString<PullResult>(body).fullResyncRequired)
    }

    @Test
    fun given_contractPushResultJson_when_decoded_then_allThreeListsArrive_andItEncodesBack() {
        val body = """{"applied":["c1"],"skipped":["c2"],""" +
            """"rejected":[{"changeId":"c3","code":"not_found","message":"Parent not found"}]}"""

        val result = strict.decodeFromString<PushResult>(body)

        assertEquals(
            PushResult(listOf("c1"), listOf("c2"), listOf(RejectedChange("c3", "not_found", "Parent not found"))),
            result,
        )
        assertEquals(parse(body), strict.encodeToJsonElement(PushResult.serializer(), result))
        assertNull(strict.decodeFromString<RejectedChange>("""{"changeId":"c4","code":"validation_failed"}""").message)
    }

    @Test
    fun given_unknownKeysAndEnumValues_when_decodedByTheApp_then_theyAreIgnoredOrKeptAsStrings() {
        // A newer server could add fields and a workout source this app version has never seen.
        val body = PULL_JSON
            .replace("\"cursor\":", "\"nextHint\":\"x\",\"cursor\":")
            .replace("\"source\":\"exercise\"", "\"source\":\"wearable\",\"heartRateAvg\":120")

        val result = app.decodeFromString<PullResult>(body)

        assertEquals("wearable", result.workouts.single().source)
        assertEquals(10512, result.cursor)
    }

    @Test
    fun given_unknownEntity_when_decoded_then_theWholeRequestFails() {
        val body = """{"changes":[{"changeId":"c1","entity":"meal","record":{}}]}"""

        assertFailsWith<SerializationException> { app.decodeFromString<PushRequest>(body) }
    }

    @Test
    fun given_recordWithTheWrongShape_when_decodeRecord_then_itThrowsForThatChangeOnly() {
        val workoutRecord = SyncChange.of("c1", workout()).record
        val mislabelled = SyncChange("c1", SyncEntity.SET, workoutRecord)

        assertFailsWith<SerializationException> { mislabelled.decodeRecord() }
    }

    @Test
    fun given_entities_when_mappedToTables_then_theyMatchTheOutboxTableNames() {
        // The outbox CHECK in Training.sq.
        val outboxTables =
            listOf("workout", "workout_exercise", "workout_set", "personal_record", "user_exercise_setting")

        assertEquals(outboxTables.toSet(), SyncEntity.entries.map { it.localTable }.toSet())
        outboxTables.forEach { table -> assertEquals(table, SyncEntity.fromLocalTable(table)?.localTable) }
        assertEquals(SyncEntity.SET, SyncEntity.fromLocalTable("workout_set"))
        assertEquals(SyncEntity.SET, SyncEntity.fromWireName("set"))
        assertNull(SyncEntity.fromLocalTable("set"))
        assertNull(SyncEntity.fromWireName("workout_set"))
        assertNull(SyncEntity.fromLocalTable("active_session"))
    }

    @Test
    fun given_entities_when_serialized_then_theWireNameIsUsed() {
        SyncEntity.entries.forEach { entity ->
            assertEquals("\"${entity.wireName}\"", strict.encodeToString(SyncEntity.serializer(), entity))
        }
    }

    @Test
    fun given_levels_when_compared_then_everyParentGoesBeforeItsChildren() {
        assertTrue(SyncEntity.WORKOUT.level < SyncEntity.WORKOUT_EXERCISE.level)
        assertTrue(SyncEntity.WORKOUT_EXERCISE.level < SyncEntity.SET.level)
        assertTrue(SyncEntity.SET.level < SyncEntity.PERSONAL_RECORD.level)
    }

    private fun parse(json: String): JsonElement = strict.parseToJsonElement(json)

    private fun workout() = WorkoutDto(
        id = "w1",
        startedAt = Instant.parse("2026-11-24T10:02:11.123Z"),
        endedAt = Instant.parse("2026-11-24T10:40:00Z"),
        source = "exercise",
        programId = null,
        title = null,
        notes = null,
        caloriesEst = 212,
        updatedAt = Instant.parse("2026-11-24T10:40:00Z"),
        deleted = false,
    )

    private fun workoutExercise() = WorkoutExerciseDto(
        id = "e1",
        workoutId = "w1",
        exerciseId = "x1",
        position = 0,
        notes = null,
        updatedAt = Instant.parse("2026-11-24T10:05:00Z"),
        deleted = false,
    )

    private fun set() = WorkoutSetDto(
        id = "s1",
        workoutExerciseId = "e1",
        position = 0,
        kind = "working",
        reps = 12,
        weightKg = 60.0,
        durationSeconds = null,
        distanceM = null,
        completedAt = Instant.parse("2026-11-24T10:10:00Z"),
        isPr = false,
        updatedAt = Instant.parse("2026-11-24T10:10:00Z"),
        deleted = false,
    )

    private fun personalRecord() = PersonalRecordDto(
        id = "p1",
        exerciseId = "x1",
        kind = "e1rm",
        value = 84.0,
        setId = "s1",
        achievedAt = Instant.parse("2026-11-24T10:10:00Z"),
        updatedAt = Instant.parse("2026-11-24T10:10:00Z"),
        deleted = false,
    )

    private fun setting() = UserExerciseSettingDto(
        id = "u1",
        exerciseId = "x1",
        restSeconds = 120,
        repMin = null,
        repMax = null,
        incrementKg = null,
        updatedAt = Instant.parse("2026-11-24T09:00:00Z"),
        deleted = false,
    )

    private companion object {
        // §4 push body (ids shortened), on one line per record as kotlinx writes it.
        val PUSH_JSON = """
            {"changes":[
            {"changeId":"c1","entity":"workout","record":{"id":"w1","startedAt":"2026-11-24T10:02:11.123Z",
             "endedAt":"2026-11-24T10:40:00Z","source":"exercise","programId":null,"title":null,"notes":null,
             "caloriesEst":212,"updatedAt":"2026-11-24T10:40:00Z","deleted":false}},
            {"changeId":"c2","entity":"workout_exercise","record":{"id":"e1","workoutId":"w1","exerciseId":"x1",
             "position":0,"notes":null,"updatedAt":"2026-11-24T10:05:00Z","deleted":false}},
            {"changeId":"c3","entity":"set","record":{"id":"s1","workoutExerciseId":"e1","position":0,
             "kind":"working","reps":12,"weightKg":60.0,"durationSeconds":null,"distanceM":null,
             "completedAt":"2026-11-24T10:10:00Z","isPr":false,"updatedAt":"2026-11-24T10:10:00Z","deleted":false}},
            {"changeId":"c4","entity":"personal_record","record":{"id":"p1","exerciseId":"x1","kind":"e1rm",
             "value":84.0,"setId":"s1","achievedAt":"2026-11-24T10:10:00Z","updatedAt":"2026-11-24T10:10:00Z",
             "deleted":false}},
            {"changeId":"c5","entity":"user_exercise_setting","record":{"id":"u1","exerciseId":"x1",
             "restSeconds":120,"repMin":null,"repMax":null,"incrementKg":null,"updatedAt":"2026-11-24T09:00:00Z",
             "deleted":false}}
            ]}
        """.trimIndent()

        // §4 pull body: every row carries serverVersion; workout exercises also the read-only exerciseName.
        val PULL_JSON = """
            {"cursor":10512,"hasMore":false,"fullResyncRequired":false,
            "workouts":[{"id":"w1","startedAt":"2026-11-24T10:02:11.123Z","endedAt":"2026-11-24T10:40:00Z",
             "source":"exercise","programId":null,"title":null,"notes":null,"caloriesEst":212,
             "updatedAt":"2026-11-24T10:40:00Z","deleted":false,"serverVersion":10450}],
            "workoutExercises":[{"id":"e1","workoutId":"w1","exerciseId":"x1","position":0,"notes":null,
             "updatedAt":"2026-11-24T10:05:00Z","deleted":false,"serverVersion":10451,
             "exerciseName":"Barbell Bench Press - Medium Grip"}],
            "sets":[{"id":"s1","workoutExerciseId":"e1","position":0,"kind":"working","reps":12,"weightKg":60.0,
             "durationSeconds":null,"distanceM":null,"completedAt":"2026-11-24T10:10:00Z","isPr":false,
             "updatedAt":"2026-11-24T10:10:00Z","deleted":false,"serverVersion":10452}],
            "personalRecords":[{"id":"p1","exerciseId":"x1","kind":"e1rm","value":84.0,"setId":"s1",
             "achievedAt":"2026-11-24T10:10:00Z","updatedAt":"2026-11-24T10:10:00Z","deleted":false,
             "serverVersion":10453}],
            "userExerciseSettings":[{"id":"u1","exerciseId":"x1","restSeconds":120,"repMin":null,"repMax":null,
             "incrementKg":null,"updatedAt":"2026-11-24T09:00:00Z","deleted":false,"serverVersion":10454}]}
        """.trimIndent()
    }
}
