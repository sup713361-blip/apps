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
        val packed = ByteArray(ReaderProtocol.MINI_BYTES) { (it * 13).toByte() }
        val msgs = ReaderProtocol.imageMessages(packed)
        assertTrue(msgs.all { it.size <= 128 })
        assertEquals("r1G", String(msgs.first()))
        assertEquals("r1J", String(msgs.last()))
        val chunks = msgs.drop(1).dropLast(1)
        assertEquals((ReaderProtocol.MINI_BYTES + ReaderProtocol.IMG_CHUNK - 1) / ReaderProtocol.IMG_CHUNK, chunks.size)
        val out = ByteArray(ReaderProtocol.MINI_BYTES)
        chunks.forEachIndexed { i, m ->
            assertEquals("r1I", String(m.copyOfRange(0, 3)))
            val index = ((m[3].toInt() and 255) shl 8) or (m[4].toInt() and 255)
            assertEquals(i, index)
            m.copyOfRange(5, m.size).copyInto(out, index * ReaderProtocol.IMG_CHUNK)
        }
        assertArrayEquals(packed, out)
    }

    @Test
    fun packMiniBlackWhiteAndGray() {
        val n = ReaderProtocol.MINI_W * ReaderProtocol.MINI_W
        val black = ImagePack.packMini(IntArray(n) { 0xFF000000.toInt() })
        assertEquals(ReaderProtocol.MINI_BYTES, black.size)
        assertTrue(black.all { it.toInt() == 0 })

        val halves = IntArray(n) { if (it < n / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val packed = ImagePack.packMini(halves)
        assertEquals(0, ImagePack.levelMini(packed, 0))
        assertEquals(3, ImagePack.levelMini(packed, n - 1))
    }

    @Test
    fun packMiniDithersSmoothGradient() {
        val w = ReaderProtocol.MINI_W
        val gradient = IntArray(w * w) {
            val v = (it % w) * 255 / (w - 1)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val packed = ImagePack.packMini(gradient)
        val used = (0 until w * w).map { ImagePack.levelMini(packed, it) }.toSet()
        assertEquals(setOf(0, 1, 2, 3), used)
    }

    @Test
    fun miniPreviewMatchesLevels() {
        val packed = ByteArray(ReaderProtocol.MINI_BYTES)
        packed[0] = 0b11_00_01_10.toByte()
        val c = ImagePack.previewColorsMini(packed)
        assertEquals(0xFFFFFFFF.toInt(), c[0])
        assertEquals(0xFF000000.toInt(), c[1])
        assertEquals(0xFF555555.toInt(), c[2])
        assertEquals(0xFFAAAAAA.toInt(), c[3])
    }
}
