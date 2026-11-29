// Turns the values Gradle compiles into BuildConfig (flavor, API URL, Sentry DSN, version) into the
// AppEnvironment the shared code needs. Kept apart from BuildConfig so it can be unit-tested.
package app.yeahbuddy.android.config

import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName

internal fun buildEnvironment(flavor: String, apiBaseUrl: String, sentryDsn: String, versionName: String) =
    AppEnvironment(
        name = EnvName.fromKey(flavor) ?: error("Unknown build flavor '$flavor'"),
        fallbackApiBaseUrl = apiBaseUrl,
        sentryDsn = sentryDsn,
        appVersion = versionName,
    )
