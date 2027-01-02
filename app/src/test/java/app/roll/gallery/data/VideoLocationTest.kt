package app.roll.gallery.data

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoLocationTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val place = "+40.7128-074.0060/"
    private val header = box("mvhd", ByteArray(100) { it.toByte() })
    private val data = box("mdat", ByteArray(500) { (it * 7).toByte() })

    private fun video(vararg boxes: ByteArray) = File(folder.root, "v.mp4").apply { writeBytes(boxes.fold(ByteArray(0)) { a, b -> a + b }) }

    private fun names(bytes: ByteArray): List<String> {
        val out = ArrayList<String>()
        var at = 0
        while (at < bytes.size) {
            out += String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            at += java.nio.ByteBuffer.wrap(bytes, at, 4).int
        }
        return out
    }

    @Test
    fun theVideoItselfDoesNotMove() {
        val before = box("ftyp", ByteArray(8)) + box("moov", header) + data
        val file = video(before)
        assertTrue(addVideoLocation(file, place))
        val after = file.readBytes()
        assertEquals(listOf("ftyp", "free", "mdat", "moov"), names(after))
        val at = 16 + 8 + header.size
        assertArrayEquals(data, after.copyOfRange(at, at + data.size))
        val text = byteArrayOf(0, place.length.toByte(), 0x15, 0xC7.toByte()) + place.toByteArray()
        assertArrayEquals(box("moov", header + box("udta", box("\u00a9xyz", text))), after.copyOfRange(before.size, after.size))
    }

    @Test
    fun whatWasSaidBesideItIsKept() {
        val note = box("name", ByteArray(3))
        val file = video(data, box("moov", header + box("udta", note)))
        assertTrue(addVideoLocation(file, place))
        assertTrue(String(file.readBytes(), Charsets.ISO_8859_1).let { it.endsWith("name\u0000\u0000\u0000") && place in it })
        // It's there now, so it isn't added again.
        val once = file.readBytes()
        assertFalse(addVideoLocation(file, place))
        assertArrayEquals(once, file.readBytes())
    }

    @Test
    fun filesItCannotReadAreLeftAlone() {
        val endless = byteArrayOf(0, 0, 0, 0) + "mdat".toByteArray() + ByteArray(20)
        for (bytes in listOf(data, box("moov", header) + endless, box("moov", ByteArray(9) { -1 }), ByteArray(3), ByteArray(0))) {
            val file = video(bytes)
            assertFalse(addVideoLocation(file, place))
            assertArrayEquals(bytes, file.readBytes())
        }
    }
}
