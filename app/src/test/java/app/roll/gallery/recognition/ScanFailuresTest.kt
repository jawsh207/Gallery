package app.roll.gallery.recognition

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScanFailuresTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "scan_failures.tsv")

    @Test
    fun givesUpAfterAFewTriesAcrossRuns() {
        repeat(MAX_TRIES - 1) {
            val run = ScanFailures(file)
            assertFalse(run.failed(ScanKind.Text, 1, 10))
            run.save()
        }
        assertTrue(ScanFailures(file).failed(ScanKind.Text, 1, 10))
    }

    @Test
    fun countsEachModelAndVersionOfAPhotoApart() {
        val run = ScanFailures(file)
        repeat(MAX_TRIES - 1) { assertFalse(run.failed(ScanKind.Text, 1, 10)) }
        assertFalse(run.failed(ScanKind.Faces, 1, 10))
        assertFalse(run.failed(ScanKind.Text, 1, 11))
        assertTrue(run.failed(ScanKind.Text, 1, 10))
    }

    @Test
    fun forgetsWhatNoLongerMatters() {
        val run = ScanFailures(file)
        run.failed(ScanKind.Text, 1, 10)
        run.failed(ScanKind.Faces, 2, 10)
        run.save()
        assertTrue(file.exists())
        run.forget(ScanKind.Text)
        run.keepOnly { it != 2L }
        run.save()
        assertFalse(file.exists())
    }

    @Test
    fun damagedLinesAreSkipped() {
        file.writeText("nonsense\nText\t1\nText\tx\t2\t1\n")
        ScanFailures(file).save()
        assertFalse(file.exists())
    }
}
