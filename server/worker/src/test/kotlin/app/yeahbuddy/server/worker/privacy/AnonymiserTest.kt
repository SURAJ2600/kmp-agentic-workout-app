// The anonymous id of a deleted account: stable per uid, different per key, never reversible without the key, and the
// key itself is required outside local and never printed (plan M17 §5).
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.auth.DeployEnv
import io.ktor.server.config.MapApplicationConfig
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AnonymiserTest {

    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun anonId_isDeletedPlusHmacHex_stablePerUid_andDependsOnTheKey() {
        val anonymiser = Anonymiser(key)

        val id = anonymiser.anonId("uid-1")

        assertTrue(Regex("deleted:[0-9a-f]{64}").matches(id))
        assertEquals(id, anonymiser.anonId("uid-1"))
        assertNotEquals(id, anonymiser.anonId("uid-2"))
        assertNotEquals(id, Anonymiser(ByteArray(32)).anonId("uid-1"))
        assertFalse("uid-1" in id)
    }

    @Test
    fun from_withoutKey_onlyLocalStarts_andTheKeyIsNeverPrinted() {
        val noKey = MapApplicationConfig()
        Anonymiser.from(noKey, DeployEnv.LOCAL)
        listOf(DeployEnv.DEV, DeployEnv.STAGING, DeployEnv.PROD, null).forEach { env ->
            assertFailsWith<IllegalStateException> { Anonymiser.from(noKey, env) }
        }

        val encoded = Base64.getEncoder().encodeToString(key)
        val configured = Anonymiser.from(MapApplicationConfig("privacy.anonKey" to encoded), DeployEnv.PROD)

        assertEquals(Anonymiser(key).anonId("uid-1"), configured.anonId("uid-1"))
        assertFalse(encoded in configured.toString())
    }
}
