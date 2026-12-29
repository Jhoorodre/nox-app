package eu.kanade.domain.feed

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class FeedPreferencesTest {

    private fun section(id: String, sourceId: Long, kind: FeedSectionKind = FeedSectionKind.LATEST) = FeedSection(
        id = id,
        sourceId = sourceId,
        sourceName = "Source $sourceId",
        media = "Manga",
        kind = kind,
    )

    @Test
    fun `sections survive a save round-trip`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(listOf(section("a", 1), section("b", 2, FeedSectionKind.POPULAR)))

        assertEquals(listOf("a", "b"), preferences.sections().map { it.id })
        assertEquals(FeedSectionKind.POPULAR, preferences.sections()[1].kind)
    }

    @Test
    fun `move reorders without losing entries`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(listOf(section("a", 1), section("b", 2), section("c", 3)))

        preferences.move("c", -1)

        assertEquals(listOf("a", "c", "b"), preferences.sections().map { it.id })
    }

    @Test
    fun `remove drops only the requested section`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(listOf(section("a", 1), section("b", 2)))

        preferences.remove("a")

        assertEquals(listOf("b"), preferences.sections().map { it.id })
    }

    @Test
    fun `duplicate ids are collapsed on save`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(listOf(section("a", 1), section("a", 1)))

        assertEquals(1, preferences.sections().size)
    }

    @Test
    fun `rows of the same source move independently`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(listOf(section("latest", 1), section("popular", 1, FeedSectionKind.POPULAR)))

        preferences.move("popular", -1)

        assertEquals(listOf("popular", "latest"), preferences.sections().map { it.id })
    }

    @Test
    fun `move skips sections from other media tabs`() {
        val preferences = FeedPreferences(InMemoryPreferenceStore())
        preferences.save(
            listOf(
                section("m1", 1),
                FeedSection(id = "a1", sourceId = 2, sourceName = "Anime 2", media = "Anime", kind = FeedSectionKind.LATEST),
                section("m2", 3),
            ),
        )
        preferences.move("m2", -1)
        assertEquals(listOf("m2", "a1", "m1"), preferences.sections().map { it.id })
    }
}
