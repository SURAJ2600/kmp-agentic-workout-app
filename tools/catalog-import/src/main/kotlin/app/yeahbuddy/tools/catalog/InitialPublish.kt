// publish-initial (local/dev): marks every draft for publishing — featured when featured.txt lists its slug or a
// program uses it — and runs a normal Publish in the same transaction, so the first catalog version is made exactly
// like every later one. Rows that are already published are left to the admin panel.
package app.yeahbuddy.tools.catalog

import app.yeahbuddy.server.catalog.CatalogPublisher
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.ProgramItems
import app.yeahbuddy.server.catalog.PublishResult
import app.yeahbuddy.server.catalog.RowStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime

private const val INITIAL_NOTE = "Initial import (free-exercise-db)"

/** Publishes every draft; null when there is none (nothing to publish, no empty version). */
suspend fun publishInitial(db: Database, featuredSlugs: Set<String>, now: OffsetDateTime): PublishResult? =
    withContext(Dispatchers.IO) {
        transaction(db) {
            val inPrograms = ProgramItems.select(ProgramItems.exerciseId).map { it[ProgramItems.exerciseId] }.toSet()
            val drafts = Exercises.select(Exercises.id, Exercises.slug, Exercises.pending)
                .where { Exercises.status eq RowStatus.DRAFT }
                .toList()
            if (drafts.isEmpty()) return@transaction null
            val publish = "status" to JsonPrimitive(RowStatus.PUBLISHED)
            drafts.forEach { row ->
                val id = row[Exercises.id]
                Exercises.update({ Exercises.id eq id }) {
                    it[featured] = row[slug] in featuredSlugs || id in inPrograms
                    it[pending] = JsonObject(row[pending].orEmpty() + publish)
                    it[updatedAt] = now
                }
            }
            CatalogPublisher(db).publishInCurrentTransaction(adminId = null, note = INITIAL_NOTE, now = now)
        }
    }
