package dev.reader.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdTest {

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { it.readBytes() }

    /** Те же байты, что делает Python-эталон из test/resources (см. WatchPackage). */
    private fun goldenPayload(): ByteArray {
        val p = ByteArray(HdPack.TOTAL) { ((it * 31 + 7) and 255).toByte() }
        "PHOTOHD1".toByteArray().copyInto(p, 0)
        return p
    }

    @Test
    fun patchMatchesPythonReferenceByteForByte() {
        val patched = WatchPackage.patch(resource("template.wp2app"), "Photo 7", 12345, goldenPayload())
        assertArrayEquals(resource("patched_golden.wp2app"), patched)
    }

    @Test
    fun templateHasPhotoSlotAndGarbageDoesNot() {
        assertTrue(WatchPackage.hasPhotoSlot(resource("template.wp2app")))
        assertFalse(WatchPackage.hasPhotoSlot(ByteArray(200)))
        assertFalse(WatchPackage.hasPhotoSlot(resource("patched_golden.wp2app"))) // заготовка уже заменена
    }

    @Test
    fun badNamesAreRejected() {
        val tpl = resource("template.wp2app")
        val payload = goldenPayload()
        for (bad in listOf("", "x".repeat(24))) {
            val failed = runCatching { WatchPackage.patch(tpl, bad, 1, payload) }.isFailure
            assertTrue("name '$bad' must be rejected", failed)
        }
    }

    @Test
    fun packKeepsFewColorsAndBlack() {
        val n = HdPack.W * HdPack.W
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        val img = IntArray(n) {
            when {
                it < n / 3 -> 0xFF000000.toInt()
                it < 2 * n / 3 -> red
                else -> blue
            }
        }
        val p = HdPack.pack(img)
        assertEquals(HdPack.TOTAL, p.size)
        assertEquals("PHOTOHD1", String(p, 0, 8))
        assertEquals(HdPack.W, (p[8].toInt() and 255) or ((p[9].toInt() and 255) shl 8))
        assertEquals(0, HdPack.index(p, 0, 0)) // чёрный = цвет 0
        assertEquals(0, HdPack.paletteColor(p, 0))
        val preview = HdPack.previewColors(p)
        assertEquals(0xFFFF0000.toInt(), preview[n / 2])
        assertEquals(0xFF0000FF.toInt(), preview[n - 1])
        assertEquals(0xFF000000.toInt(), preview[0])
    }

    @Test
    fun packManyColorsStaysWithinPalette() {
        val n = HdPack.W * HdPack.W
        val img = IntArray(n) {
            val r = (it * 37) and 255
            val g = (it * 91 / 7) and 255
            val b = (it * 13 / 3) and 255
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val p = HdPack.pack(img)
        var maxIndex = 0
        for (i in 0 until n) maxIndex = maxOf(maxIndex, p[HdPack.PIX_OFF + i].toInt() and 255)
        assertTrue(maxIndex in 1..255)
    }

    @Test
    fun allBlackIsAllZero() {
        val p = HdPack.pack(IntArray(HdPack.W * HdPack.W) { 0xFF000000.toInt() })
        assertTrue((0 until HdPack.W * HdPack.W).all { p[HdPack.PIX_OFF + it].toInt() == 0 })
    }
}
