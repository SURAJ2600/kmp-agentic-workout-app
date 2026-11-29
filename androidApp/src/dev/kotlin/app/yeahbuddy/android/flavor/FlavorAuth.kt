// DEV BUILDS ONLY (src/dev): sign-in runs on the local Firebase Auth emulator, and Google/Apple come from the
// fake "Emulator account" dialog. Staging and prod have their own FlavorAuth in src/signInUnavailable.
// Dev's module also carries the E2E test-setup shortcut (testsetup/TestSetup.kt), so it never reaches staging/prod.
package app.yeahbuddy.android.flavor

import android.content.Context
import androidx.compose.runtime.Composable
import app.yeahbuddy.android.BuildConfig
import app.yeahbuddy.android.auth.EmulatorAccountHost
import app.yeahbuddy.android.auth.FakeIdpCredentialSource
import app.yeahbuddy.android.auth.authGateway
import app.yeahbuddy.android.testsetup.TestSetup
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.IdpCredentialSource
import org.koin.compose.koinInject
import org.koin.core.module.Module
import org.koin.dsl.module

internal object FlavorAuth {
    /** The Koin module with this build's AuthGateway and IdpCredentialSource (for `sharedModules(env, …)`). */
    fun module(context: Context): Module = module {
        single<AuthGateway> { authGateway(context, BuildConfig.FIREBASE_PROJECT_ID, BuildConfig.AUTH_EMULATOR_HOST) }
        single { FakeIdpCredentialSource() }
        single<IdpCredentialSource> { get<FakeIdpCredentialSource>() }
        includes(TestSetup.module(context))
    }

    /** UI this build's sign-in needs on top of everything: here the Emulator account dialog. */
    @Composable
    fun Overlay() = EmulatorAccountHost(koinInject())
}
