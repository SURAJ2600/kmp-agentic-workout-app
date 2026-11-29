// What every service (api, admin, worker) installs first, in one call: Sentry (only with a DSN), the shared
// HTTP plugins with this service's `http { }` / `cors { }` settings, and GET /healthz + /readyz.
package app.yeahbuddy.server.core

import app.yeahbuddy.server.core.http.PageSecurity
import app.yeahbuddy.server.core.http.healthRoutes
import app.yeahbuddy.server.core.http.installPlugins
import io.ktor.server.application.Application
import io.ktor.server.routing.routing

/**
 * [isDbUp] makes /readyz check the database too; services without a database leave it null. [page] changes the CSP
 * and Referrer-Policy (only the admin panel, which renders HTML, does); the API keeps `default-src 'none'`.
 */
fun Application.installServiceBasics(isDbUp: (suspend () -> Boolean)? = null, page: PageSecurity = PageSecurity()) {
    installObservability()
    installPlugins(HttpConfig.from(environment.config), page)
    routing {
        healthRoutes(isDbUp)
    }
}
