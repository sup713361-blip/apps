package dev.reader.watch

/** Превращает квадратную картинку (ARGB) 126x126 в 4 оттенка серого, как её рисует приложение Photo. */
object ImagePack {

    /** Яркость 0..255 с растянутым контрастом: по 1% самых тёмных и самых светлых пикселей отбрасываем. */
    private fun stretchedLuma(argb: IntArray): IntArray {
        val n = argb.size
        val lum = IntArray(n) {
            val c = argb[it]
            (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000
        }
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
        return IntArray(n) { ((lum[it] - lo).coerceIn(0, range) * 255 + range / 2) / range }
    }

    // ------------------------------------------------------------ Photo: 126x126, 4 оттенка, растушёвка

    /** Floyd-Steinberg: 4 оттенка выглядят заметно лучше, чем простое округление. */
    fun packMini(argb: IntArray): ByteArray {
        val w = ReaderProtocol.MINI_W
        val n = w * w
        require(argb.size == n) { "expected $n pixels, got ${argb.size}" }
        val work = FloatArray(n)
        val lum = stretchedLuma(argb)
        for (i in 0 until n) work[i] = lum[i].toFloat()

        val out = ByteArray(ReaderProtocol.MINI_BYTES)
        for (y in 0 until w) {
            for (x in 0 until w) {
                val i = y * w + x
                val old = work[i].coerceIn(0f, 255f)
                val level = Math.round(old / 85f).coerceIn(0, 3)
                val err = old - level * 85f
                if (x + 1 < w) work[i + 1] += err * 7f / 16f
                if (y + 1 < w) {
                    if (x > 0) work[i + w - 1] += err * 3f / 16f
                    work[i + w] += err * 5f / 16f
                    if (x + 1 < w) work[i + w + 1] += err / 16f
                }
                val shift = 6 - 2 * (i % 4)
                out[i / 4] = ((out[i / 4].toInt() and 255) or (level shl shift)).toByte()
            }
        }
        return out
    }

    fun levelMini(packed: ByteArray, i: Int): Int = ((packed[i / 4].toInt() and 255) shr (6 - 2 * (i % 4))) and 3

    fun previewColorsMini(packed: ByteArray): IntArray {
        val n = ReaderProtocol.MINI_W * ReaderProtocol.MINI_W
        return IntArray(n) {
            val v = levelMini(packed, it) * 85
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
}
