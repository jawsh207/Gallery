package app.roll.gallery.recognition

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IndexTailTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val lines = ArrayList<String>()

    private fun IndexTail.follow() = follow(onRestart = { lines.clear() }, onLine = { lines += it })

    @Test
    fun onlyNewWholeLinesAreRead() {
        val file = File(folder.root, "index.tsv")
        val tail = IndexTail(file)
        assertFalse(tail.follow())
        file.writeText("one\ntwó\nthr")
        assertTrue(tail.follow())
        assertEquals(listOf("one", "twó"), lines)
        assertFalse(tail.follow())
        file.appendText("ee\n")
        assertTrue(tail.follow())
        assertEquals(listOf("one", "twó", "three"), lines)
    }

    @Test
    fun longLinesSpanReads() {
        val file = File(folder.root, "index.tsv")
        val long = "x".repeat(200_000)
        file.writeText("$long\nend\n")
        IndexTail(file).follow()
        assertEquals(listOf(long, "end"), lines)
    }

    @Test
    fun aReplacedOrDeletedFileStartsAgain() {
        val file = File(folder.root, "index.tsv")
        file.writeText("one\ntwo\n")
        val tail = IndexTail(file)
        tail.follow()
        val tidied = File(folder.root, "index.tsv.new")
        tidied.writeText("two\nlonger than before\n")
        assertTrue(tidied.renameTo(file))
        assertTrue(tail.follow())
        assertEquals(listOf("two", "longer than before"), lines)
        file.delete()
        assertTrue(tail.follow())
        assertEquals(emptyList<String>(), lines)
    }
}
