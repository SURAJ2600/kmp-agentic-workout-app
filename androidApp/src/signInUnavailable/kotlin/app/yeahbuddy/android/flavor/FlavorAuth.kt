// STAGING AND PROD (src/signInUnavailable, added to both flavors in build.gradle.kts): no Firebase project yet
// (M19), so the build values are blank, AuthGateway is UnavailableAuthGateway and Google/Apple are unavailable.
// The app still works as a local guest.
package app.yeahbuddy.android.flavor

import android.content.Context
import androidx.compose.runtime.Composable
import app.yeahbuddy.android.BuildConfig
import app.yeahbuddy.android.auth.authGateway
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.UnavailableIdpCredentialSource
import org.koin.core.module.Module
import org.koin.dsl.module

internal object FlavorAuth {
    fun module(context: Context): Module = module {
        single<AuthGateway> { authGateway(context, BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.AUTH_EMULATOR_HOST) }
        single<IdpCredentialSource> { UnavailableIdpCredentialSource }
    }

    @Composable
    fun Overlay() = Unit
}
