// Makes ids for new rows on the phone. Injected (not called directly) so tests can use predictable ids.
// UUIDv7 = a timestamp followed by random bits, so ids sort by creation time (good for DB indexes and sync).
package app.yeahbuddy.core

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

fun interface IdGenerator {
    fun newId(): String
}

@OptIn(ExperimentalUuidApi::class)
object UuidV7IdGenerator : IdGenerator {
    override fun newId(): String = Uuid.generateV7().toString()
}
