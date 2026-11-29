// Turns the values Gradle compiles into BuildConfig (flavor, API URL, Sentry DSN, version) into the
// AppEnvironment the shared code needs. Kept apart from BuildConfig so it can be unit-tested.
package app.repcoach.android.config

import app.repcoach.config.AppEnvironment
import app.repcoach.config.EnvName

internal fun buildEnvironment(flavor: String, apiBaseUrl: String, sentryDsn: String, versionName: String) =
    AppEnvironment(
        name = EnvName.fromKey(flavor) ?: error("Unknown build flavor '$flavor'"),
        fallbackApiBaseUrl = apiBaseUrl,
        sentryDsn = sentryDsn,
        appVersion = versionName,
    )
