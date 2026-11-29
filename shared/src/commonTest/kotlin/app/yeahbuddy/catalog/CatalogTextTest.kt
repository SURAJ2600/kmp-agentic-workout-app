// The display labels and the search normalisation the grid relies on (pure functions: run on JVM and iOS).
package app.yeahbuddy.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CatalogTextTest {

    @Test
    fun given_rawValues_when_labelled_then_sentenceCase() {
        assertEquals("Body only", CatalogText.label("body only"))
        assertEquals("Full body", CatalogText.label("full_body"))
        assertEquals("Barbell · Intermediate", CatalogText.subtitle("barbell", "intermediate"))
    }

    @Test
    fun given_muscles_when_joined_then_lowerCaseLikeTheDesign_orNullWhenNone() {
        assertEquals("lats, middle back", CatalogText.muscles(listOf("lats", "Middle back")))
        assertNull(CatalogText.muscles(listOf(" ")))
    }

    @Test
    fun given_bodyParts_when_options_then_libraryOrder_unknownLast() {
        val options = CatalogText.bodyPartOptions(listOf("legs", "neck", "chest", "back"))

        assertEquals(listOf("chest", "back", "legs", "neck"), options.map { it.value })
    }

    @Test
    fun given_accentsCaseAndHyphens_when_normalised_then_plainLowerCase() {
        assertEquals("pull up", CatalogSearch.normalize("  Pull-Up "))
        assertEquals("developpe couche", CatalogSearch.normalize("Développé  COUCHÉ"))
    }

    @Test
    fun given_likeWildcards_when_pattern_then_escaped() {
        assertEquals("100\\%", CatalogSearch.likePattern("100%"))
        assertEquals("a\\\\b", CatalogSearch.likePattern("a\\b"))
    }

    @Test
    fun given_pathOrUrl_when_resolved_then_pathWins_urlFallback_nullWhenNeither() {
        val media = MediaUrlResolver { "http://10.0.2.2:8080/" }

        assertEquals(
            "http://10.0.2.2:8080/media/a/0.jpg",
            media.resolve("http://10.0.2.2:8080/media/", "/a/0.jpg", "x"),
        )
        assertEquals("http://cdn/a.jpg", media.resolve("http://10.0.2.2:8080/media/", null, "http://cdn/a.jpg"))
        assertNull(media.resolve("http://10.0.2.2:8080/media/", "", ""))
    }

    private val options = FilterOptions(
        bodyParts = CatalogText.bodyPartOptions(listOf("chest", "back", "shoulders")),
        equipment = CatalogText.options(listOf("barbell", "dumbbell", "cable")),
    )

    private fun chips(filters: ExerciseFilters) = CatalogText.quickChips(options, filters).map {
        it.option.value + if (it.selected) "*" else ""
    }

    @Test
    fun given_bodyPartChosen_when_quickChips_then_itFirst_thenEquipment_thenOtherBodyParts() {
        // The design's row: Back (on), Barbell, Dumbbell, Cable.
        assertEquals(
            listOf("back*", "barbell", "dumbbell", "cable", "chest", "shoulders"),
            chips(ExerciseFilters(bodyPart = "back")),
        )
    }

    @Test
    fun given_equipmentChosen_when_quickChips_then_itFirst_thenBodyParts_thenOtherEquipment() {
        assertEquals(
            listOf("cable*", "chest", "back", "shoulders", "barbell", "dumbbell"),
            chips(ExerciseFilters(equipment = "cable")),
        )
        assertEquals(
            listOf("back*", "cable*", "barbell", "dumbbell", "chest", "shoulders"),
            chips(ExerciseFilters(bodyPart = "back", equipment = "cable")),
        )
    }

    @Test
    fun given_nothingChosen_when_quickChips_then_bodyPartsAndEquipmentAlternate() {
        assertEquals(
            listOf("chest", "barbell", "back", "dumbbell", "shoulders", "cable"),
            chips(ExerciseFilters()),
        )
        val kinds = CatalogText.quickChips(options, ExerciseFilters()).take(2).map { it.kind }
        assertEquals(listOf(ChipKind.BODY_PART, ChipKind.EQUIPMENT), kinds)
    }

    @Test
    fun given_filtersSet_when_activeFilterLabels_then_labelledInChipThenSheetOrder() {
        val labels = CatalogText.activeFilterLabels(
            ExerciseFilters(bodyPart = "back", equipment = "body only", level = "beginner", category = "strength"),
        )

        assertEquals(listOf("Back", "Body only", "Beginner", "Strength"), labels)
        assertEquals(listOf("Body only"), CatalogText.activeFilterLabels(ExerciseFilters(equipment = "body only")))
        assertEquals(emptyList(), CatalogText.activeFilterLabels(ExerciseFilters()))
    }

    @Test
    fun given_equipmentByCount_when_options_then_orderKept_butCatchAllOtherLast() {
        assertEquals(
            listOf("body only", "barbell", "dumbbell", "other"),
            CatalogText.equipmentOptions(listOf("other", "body only", "barbell", "dumbbell")).map { it.value },
        )
    }
}
