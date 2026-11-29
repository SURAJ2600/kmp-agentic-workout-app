// A real catalog for tests: in-memory SQLite (JDBC), a MockEngine "server" whose next answer each test sets, and a
// bundled snapshot the test chooses. Everything runs on Dispatchers.Unconfined, so DB work happens in line.
package app.yeahbuddy.catalog

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.catalog.CatalogDeltaDto
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.testing.CatalogFixtures
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.io.IOException

class CatalogTestGraph(var snapshot: String? = null, var canSync: Boolean = true) {

    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { YeahBuddyDatabase.Schema.create(it) }
    val db = YeahBuddyDatabase(driver)

    /** Every request the "server" got. */
    val requests = mutableListOf<HttpRequestData>()

    /** The server's next answer; defaults to "nothing new". */
    var answer: MockRequestHandleScope.(
        HttpRequestData,
    ) -> HttpResponseData = { respond("", HttpStatusCode.NotModified) }

    val recorded = mutableListOf<Throwable>()

    private val api = ApiClient(
        engine = MockEngine { request ->
            requests += request
            answer(request)
        },
        baseUrl = { BASE },
        tokens = { "token" },
    )

    val repo = CatalogRepository(
        db = db,
        api = api,
        snapshot = { snapshot },
        access = { canSync },
        media = MediaUrlResolver { BASE },
        crash = object : CrashReporter {
            override fun start() = Unit

            override fun record(throwable: Throwable) {
                recorded += throwable
            }
        },
        io = Dispatchers.Unconfined,
    )

    fun answerDelta(delta: CatalogDeltaDto, etag: String = "\"catalog-${delta.version}\"") {
        answer = {
            respond(
                CatalogFixtures.json(delta),
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.ETag to listOf(etag),
                ),
            )
        }
    }

    fun answerOffline() {
        answer = { throw IOException("no network") }
    }

    /** Rows in [table], hidden ones included. */
    fun count(table: String): Long = driver.executeQuery(
        identifier = null,
        sql = "SELECT count(*) FROM $table",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        parameters = 0,
    ).value ?: 0L

    fun storedVersion(): Long? = db.catalogQueries.state().executeAsOneOrNull()?.version

    companion object {
        const val BASE = "http://10.0.2.2:8080/"
        const val MEDIA = BASE + "media/"
    }
}
