package dev.reader.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderProtocolTest {

    @Test
    fun clipTextKeepsLimitAndDoesNotSplitCharacters() {
        val long = "😀".repeat(2000) // 4 байта каждый
        val bytes = ReaderProtocol.clipText(long)
        assertTrue(bytes.size <= ReaderProtocol.TEXT_MAX)
        assertEquals(0, bytes.size % 4)
        assertEquals(long.substring(0, bytes.size / 2), String(bytes, Charsets.UTF_8))
    }

    @Test
    fun textMessagesFitAndReassemble() {
        val text = "Привет, мир! ".repeat(120)
        val msgs = ReaderProtocol.textMessages(text)
        assertTrue(msgs.all { it.size <= 128 })
        assertEquals("r1B", String(msgs.first()))
        assertEquals("r1E", String(msgs.last()))
        val joined = msgs.drop(1).dropLast(1).fold(ByteArray(0)) { acc, m ->
            assertEquals("r1D", String(m.copyOfRange(0, 3)))
            acc + m.copyOfRange(3, m.size)
        }
        assertArrayEquals(ReaderProtocol.clipText(text), joined)
    }

    @Test
    fun imageMessagesFitAndReassemble() {
        val packed = ByteArray(ReaderProtocol.IMG_BYTES) { (it * 7).toByte() }
        val msgs = ReaderProtocol.imageMessages(packed)
        assertTrue(msgs.all { it.size <= 128 })
        assertEquals("r1G", String(msgs.first()))
        assertEquals("r1J", String(msgs.last()))
        val chunks = msgs.drop(1).dropLast(1)
        assertEquals((ReaderProtocol.IMG_BYTES + ReaderProtocol.IMG_CHUNK - 1) / ReaderProtocol.IMG_CHUNK, chunks.size)
        val out = ByteArray(ReaderProtocol.IMG_BYTES)
        chunks.forEachIndexed { i, m ->
            assertEquals("r1I", String(m.copyOfRange(0, 3)))
            val index = ((m[3].toInt() and 255) shl 8) or (m[4].toInt() and 255)
            assertEquals(i, index)
            m.copyOfRange(5, m.size).copyInto(out, index * ReaderProtocol.IMG_CHUNK)
        }
        assertArrayEquals(packed, out)
    }

    @Test
    fun packBlackAndWhite() {
        val n = ReaderProtocol.IMG_W * ReaderProtocol.IMG_W
        val halves = IntArray(n) { if (it < n / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val packed = ImagePack.pack(halves)
        assertEquals(ReaderProtocol.IMG_BYTES, packed.size)
        assertEquals(0, ImagePack.level(packed, 0))
        assertEquals(15, ImagePack.level(packed, n - 1))

        val black = ImagePack.pack(IntArray(n) { 0xFF000000.toInt() })
        assertTrue(black.all { it.toInt() == 0 })
    }

    @Test
    fun previewMatchesLevels() {
        val packed = ByteArray(ReaderProtocol.IMG_BYTES)
        packed[0] = 0xF0.toByte()
        val colors = ImagePack.previewColors(packed)
        assertEquals(0xFFFFFFFF.toInt(), colors[0])
        assertEquals(0xFF000000.toInt(), colors[1])
    }
}
