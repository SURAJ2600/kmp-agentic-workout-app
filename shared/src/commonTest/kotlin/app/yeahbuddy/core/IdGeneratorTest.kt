// UUIDv7 ids: version 7 (time-ordered) and generated in increasing order, so rows sort by creation time.
package app.yeahbuddy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IdGeneratorTest {

    @Test
    fun given_uuidV7Generator_when_newId_then_versionNibbleIs7_andVariantIsRfc() {
        val id = UuidV7IdGenerator.newId()

        // xxxxxxxx-xxxx-7xxx-[89ab]xxx-xxxxxxxxxxxx
        assertEquals(36, id.length)
        assertEquals('7', id[14])
        assertTrue(id[19] in "89ab", "variant bits must be 10xx, was ${id[19]}")
    }

    @Test
    fun given_manyIdsInARow_when_generated_then_eachSortsAfterThePrevious() {
        val ids = List(1_000) { UuidV7IdGenerator.newId() }

        assertEquals(ids.sorted(), ids)
        assertEquals(ids.size, ids.toSet().size)
    }
}
