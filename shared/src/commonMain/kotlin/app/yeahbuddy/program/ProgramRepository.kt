// Programs as the Workouts tab shows them (s-programs, s-program-detail), read from the local catalog copy. Admins
// write programs on the server; phones only read them (none are bundled until the owner authors some, so "no programs"
// is a normal state). Hidden exercises are left out of a program and counted ("1 exercise unavailable").
package app.yeahbuddy.program

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.db.ProgramItems
import app.yeahbuddy.db.YeahBuddyDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** One program with its items (hidden exercises included; [ProgramItems.exercise_hidden] = 1 marks them). */
internal data class ProgramWithItems(val program: Catalog_program, val items: List<ProgramItems>)

class ProgramRepository(private val db: YeahBuddyDatabase, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val queries = db.catalogQueries

    /** Every visible program with its items, live: a catalog refresh updates an open list. */
    internal fun observePrograms(): Flow<List<ProgramWithItems>> =
        queries.visiblePrograms().asFlow().mapToList(io).map { programs ->
            withContext(io) { programs.map { ProgramWithItems(it, queries.programItems(it.id).executeAsList()) } }
        }

    /** One program (null = hidden or gone) and every visible program (for the Gym / Home / Bodyweight switch). */
    internal fun observeProgram(id: String): Flow<Pair<ProgramWithItems?, List<Catalog_program>>> = combine(
        queries.programById(id).asFlow().mapToOneOrNull(io),
        queries.visiblePrograms().asFlow().mapToList(io),
    ) { program, all ->
        val shown = program?.takeIf { !it.hidden }
            ?.let { ProgramWithItems(it, withContext(io) { queries.programItems(it.id).executeAsList() }) }
        shown to all
    }
}
