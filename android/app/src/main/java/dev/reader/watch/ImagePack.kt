package dev.reader.watch

/** Превращает картинку 233x233 (ARGB) в 16 оттенков серого, как их рисует часовое приложение. */
object ImagePack {

    fun pack(argb: IntArray): ByteArray {
        val n = ReaderProtocol.IMG_W * ReaderProtocol.IMG_W
        require(argb.size == n) { "expected $n pixels, got ${argb.size}" }

        val lum = IntArray(n) {
            val c = argb[it]
            (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
        }

        // Растягиваем контраст, отбросив по 1% самых тёмных и самых светлых пикселей.
        val hist = IntArray(256)
        for (v in lum) hist[v]++
        val clip = n / 100
        var lo = 0
        var acc = 0
        while (lo < 255 && acc + hist[lo] <= clip) {
            acc += hist[lo]
            lo++
        }
        var hi = 255
        acc = 0
        while (hi > lo && acc + hist[hi] <= clip) {
            acc += hist[hi]
            hi--
        }
        val range = maxOf(1, hi - lo)

        val out = ByteArray(ReaderProtocol.IMG_BYTES)
        for (i in 0 until n) {
            val level = ((lum[i] - lo).coerceIn(0, range) * 15 + range / 2) / range
            val b = out[i / 2].toInt() and 255
            out[i / 2] = (if (i % 2 == 0) b or (level shl 4) else b or level).toByte()
        }
        return out
    }

    fun level(packed: ByteArray, i: Int): Int {
        val b = packed[i / 2].toInt() and 255
        return if (i % 2 == 0) b shr 4 else b and 15
    }

    /** Картинка так, как её увидят часы (для превью на телефоне). */
    fun previewColors(packed: ByteArray): IntArray {
        val n = ReaderProtocol.IMG_W * ReaderProtocol.IMG_W
        return IntArray(n) {
            val v = level(packed, it) * 17
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
}
