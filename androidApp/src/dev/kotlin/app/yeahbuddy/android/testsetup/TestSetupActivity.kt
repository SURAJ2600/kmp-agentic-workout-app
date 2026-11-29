// DEV BUILDS ONLY (src/dev, declared in src/dev/AndroidManifest.xml). Opened by the E2E link
// yeahbuddy-e2e://setup?… (Maestro `openLink`, see e2e/mobile/flows/subflows/test_setup.yaml): sets the app up
// (TestSetup), opens MainActivity on Today and closes itself. No UI of its own. A bad link or a failed setup only
// logs (tag YbTestSetup) and closes: the flow then fails waiting for Today.
package app.yeahbuddy.android.testsetup

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.yeahbuddy.android.MainActivity
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.koin.android.ext.android.inject

class TestSetupActivity : ComponentActivity() {
    private val setup: TestSetup by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        val link = intent.data
        val request = runCatching {
            TestSetupRequest.parse(link?.queryParameterNames.orEmpty()) { link?.getQueryParameter(it) }
        }.getOrElse {
            Log.e(TAG, "bad test-setup link $link", it)
            return finish()
        }
        lifecycleScope.launch {
            runCatching { withTimeout(TIMEOUT_MS) { setup.run(request) } }
                .onSuccess { startActivity(Intent(this@TestSetupActivity, MainActivity::class.java)) }
                .onFailure { Log.e(TAG, "test setup failed (was the app's data cleared first?)", it) }
            finish()
        }
    }

    private companion object {
        const val TAG = "YbTestSetup"
        const val TIMEOUT_MS = 10_000L
    }
}
