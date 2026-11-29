// Dev-only AI pieces (an allow-all access policy and POST /v1/dev/ai/ping) live in server/api/src/dev, a source set
// that is never packaged into the container image — like an Android `dev` product flavor. The API finds them at
// start-up with Java's ServiceLoader (META-INF/services); AiWiring refuses to start outside local/dev if found.
package app.yeahbuddy.server.ai

import io.ktor.server.routing.Route

interface DevAiExtension {
    /** Replaces DenyAllAccessPolicy locally, so a developer can call the AI without credits (M08). */
    fun accessPolicy(): AccessPolicy

    /** Mounted inside authenticatedUser { } only. */
    fun Route.devRoutes(gateway: AiGateway)
}
