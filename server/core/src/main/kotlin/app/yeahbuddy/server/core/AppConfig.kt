// Typed view of the `app { ... }` block in application.conf, so routes never read raw config strings.
package app.yeahbuddy.server.core

import io.ktor.server.config.ApplicationConfig

data class AppConfig(val minIosVersion: String, val minAndroidVersion: String, val links: Links) {
    /** Public pages the apps link to (GET /v1/config). Placeholders on `.invalid` until the domain exists. */
    data class Links(val terms: String, val privacy: String, val support: String)

    companion object {
        fun from(config: ApplicationConfig) = AppConfig(
            minIosVersion = config.property("app.minAppVersion.ios").getString(),
            minAndroidVersion = config.property("app.minAppVersion.android").getString(),
            links = Links(
                terms = config.property("app.links.terms").getString(),
                privacy = config.property("app.links.privacy").getString(),
                support = config.property("app.links.support").getString(),
            ),
        )
    }
}
