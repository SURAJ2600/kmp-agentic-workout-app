// The five synced tables (OpenAPI `SyncEntity`). One enum ties together the name on the wire (`entity` in a push),
// the phone's SQLite table (outbox.table_name) and the order a push must follow: a parent before its children, so the
// server never sees a set whose exercise row it doesn't have yet. Names differ in one place only: the wire says `set`,
// the phone table is `workout_set` (`set` is an SQL keyword).
package app.yeahbuddy.model.sync

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class SyncEntity(
    /** The `entity` value in a push. */
    val wireName: String,
    /** The phone's SQLite table, as stored in `outbox.table_name`. */
    val localTable: String,
    /** Push order: lower levels go first (a parent is always on a lower level than its children). */
    val level: Int,
) {
    @SerialName("workout")
    WORKOUT("workout", "workout", level = 0),

    @SerialName("user_exercise_setting")
    USER_EXERCISE_SETTING("user_exercise_setting", "user_exercise_setting", level = 0),

    @SerialName("workout_exercise")
    WORKOUT_EXERCISE("workout_exercise", "workout_exercise", level = 1),

    @SerialName("set")
    SET("set", "workout_set", level = 2),

    /** After `set`: a record points at the set that set it (`setId`). */
    @SerialName("personal_record")
    PERSONAL_RECORD("personal_record", "personal_record", level = 3),
    ;

    companion object {
        /** The entity stored under [table] in the outbox, or null for a table that isn't synced. */
        fun fromLocalTable(table: String): SyncEntity? = entries.firstOrNull { it.localTable == table }

        /** The entity named [name] on the wire, or null for a name this app doesn't know. */
        fun fromWireName(name: String): SyncEntity? = entries.firstOrNull { it.wireName == name }
    }
}
