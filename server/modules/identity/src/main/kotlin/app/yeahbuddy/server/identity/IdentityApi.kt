// What the /v1/me* routes need. Built after the database connects, hence identityRoutes() takes it lazily.
package app.yeahbuddy.server.identity

import app.yeahbuddy.server.core.http.IdempotencyStore

class IdentityApi(val service: IdentityService, val idempotency: IdempotencyStore)
