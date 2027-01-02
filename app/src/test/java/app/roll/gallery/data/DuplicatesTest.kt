package app.roll.gallery.data

import org.junit.Assert.assertEquals
import org.junit.Test

class DuplicatesTest {
    @Test
    fun hashComparesNeighbours() {
        // Brightness falling left to right in every row: every bit set.
        val falling = IntArray(72) { 255 - (it % 9) * 10 }
        assertEquals(-1L, differenceHash(falling))
        // Rising: no bits set.
        val rising = IntArray(72) { (it % 9) * 10 }
        assertEquals(0L, differenceHash(rising))
    }

    @Test
    fun distanceCountsBits() {
        assertEquals(0, hashDistance(5, 5))
        assertEquals(64, hashDistance(0, -1))
        assertEquals(2, hashDistance(0b1010, 0b0000))
    }

    @Test
    fun exactCopiesGroupAnywhereInTime() {
        val a = testMedia(1, at(2026, 1, 1)).copy(sizeBytes = 500)
        val b = testMedia(2, at(2024, 5, 5)).copy(sizeBytes = 500)
        val c = testMedia(3, at(2025, 3, 3)).copy(sizeBytes = 500)
        val groups = findDuplicates(listOf(a, c, b), mapOf(1L to 0L, 2L to 1L, 3L to -1L)) { "same" }
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.Exact, groups[0].kind)
        assertEquals(setOf(1L, 2L), groups[0].items.map { it.id }.toSet())
    }

    @Test
    fun sameSizeAndLooksButOtherContentsArentCopies() {
        // Two RAW shots days apart: one size for every file, and much the same scene.
        val a = testMedia(1, at(2026, 1, 1)).copy(sizeBytes = 500)
        val b = testMedia(2, at(2026, 1, 9)).copy(sizeBytes = 500)
        val hashes = mapOf(1L to 0L, 2L to 0L)
        assertEquals(emptyList<DuplicateGroup>(), findDuplicates(listOf(b, a), hashes) { it.id.toString() })
        // Files that can't be read aren't taken for copies either.
        assertEquals(emptyList<DuplicateGroup>(), findDuplicates(listOf(b, a), hashes) { null })
    }

    @Test
    fun similarNeedsCloseTimes() {
        val base = at(2026, 1, 1)
        val a = testMedia(1, base).copy(sizeBytes = 100)
        val b = testMedia(2, base + 30_000).copy(sizeBytes = 200)
        val c = testMedia(3, base + 60 * 60_000).copy(sizeBytes = 300) // an hour later
        val hashes = mapOf(1L to 0L, 2L to 0b111L, 3L to 0L)
        val groups = findDuplicates(listOf(c, b, a), hashes) { error("sizes differ, so nothing needs reading") }
        assertEquals(1, groups.size)
        assertEquals(DuplicateKind.Similar, groups[0].kind)
        assertEquals(listOf(2L, 1L), groups[0].items.map { it.id })
    }

    @Test
    fun keepsFavoriteThenBiggest() {
        val small = testMedia(1).copy(width = 100, height = 100)
        val big = testMedia(2).copy(width = 4000, height = 3000)
        val favorite = testMedia(3, isFavorite = true).copy(width = 10, height = 10)
        assertEquals(2L, suggestKeep(listOf(small, big)).id)
        assertEquals(3L, suggestKeep(listOf(small, big, favorite)).id)
    }

    @Test
    fun videosAndUnhashedAreSkipped() {
        val a = testMedia(1, isVideo = true).copy(sizeBytes = 1)
        val b = testMedia(2, isVideo = true).copy(sizeBytes = 1)
        val c = testMedia(3).copy(sizeBytes = 1)
        assertEquals(emptyList<DuplicateGroup>(), findDuplicates(listOf(a, b, c), mapOf(1L to 0L, 2L to 0L)) { "same" })
    }

    @Test
    fun groupsShrinkAsPhotosGo() {
        val photos = List(3) { testMedia(it + 1L) }
        val group = DuplicateGroup(DuplicateKind.Similar, photos, keep = photos[0])
        assertEquals(listOf(group), stillThere(listOf(group), setOf(1, 2, 3)))
        // The suggested one went instead: another is suggested.
        val left = stillThere(listOf(group), setOf(2, 3)).single()
        assertEquals(listOf(2L, 3L), left.items.map { it.id })
        assertEquals(true, left.keep in left.items)
        assertEquals(emptyList<DuplicateGroup>(), stillThere(listOf(group), setOf(1)))
    }

    @Test
    fun differentPagesArentSimilar() {
        val one = "Invoice 4471 for window repairs, due the 12th of March. Hill Glazing, 14 Harbour Road."
        val other = "Dear Ms Novak, your appointment at the eye clinic is on Tuesday at 9:30. Bring your glasses."
        val again = "Invoice 4471 for wlndow repairs, due the 12th of March Hill Glazing 14 Harbour Rood"
        org.junit.Assert.assertTrue(differentWriting(one, other))
        org.junit.Assert.assertFalse(differentWriting(one, again))
        // Too little to go by, or nothing read yet.
        org.junit.Assert.assertFalse(differentWriting("Exit", "Main street"))
        org.junit.Assert.assertFalse(differentWriting(one, null))
        val a = testMedia(1, at(2026, 1, 1)).copy(sizeBytes = 100)
        val b = testMedia(2, at(2026, 1, 1) + 10_000).copy(sizeBytes = 200)
        val hashes = mapOf(1L to 0L, 2L to 0L)
        assertEquals(emptyList<DuplicateGroup>(), findDuplicates(listOf(b, a), hashes, text = { if (it.id == 1L) one else other }) { null })
        assertEquals(1, findDuplicates(listOf(b, a), hashes, text = { if (it.id == 1L) one else again }) { null }.size)
    }

    @Test
    fun onlyCopiesAreTickedUnasked() {
        val a = testMedia(1)
        val b = testMedia(2)
        val c = testMedia(3)
        val d = testMedia(4)
        val groups = listOf(DuplicateGroup(DuplicateKind.Exact, listOf(a, b), a), DuplicateGroup(DuplicateKind.Similar, listOf(c, d), c))
        assertEquals(setOf(2L), tickedForTrash(groups, emptyMap()))
        assertEquals(setOf(1L, 4L), tickedForTrash(groups, mapOf(1L to true, 2L to false, 4L to true)))
    }
}
