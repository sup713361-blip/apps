package dev.reader.watch

/**
 * Цветное фото для приложения PhotoHD: 233x233, палитра из 256 цветов (RGB565) и по байту на пиксель.
 * Раскладка совпадает с apps/photohd/src/logic.rs:
 *   "PHOTOHD1", ширина u16, высота u16, 256 цветов u16 (little endian), W*W номеров цветов.
 * Палитра подбирается методом медианного сечения; цвет 0 всегда чёрный (его часы не рисуют).
 */
object HdPack {
    const val W = 233
    const val PAL_OFF = 12
    const val PIX_OFF = PAL_OFF + 256 * 2
    const val TOTAL = PIX_OFF + W * W // 54813

    private val MAGIC = "PHOTOHD1".toByteArray(Charsets.US_ASCII)

    private fun rgb565(r: Int, g: Int, b: Int) = ((r shr 3) shl 11) or ((g shr 2) shl 5) or (b shr 3)
    private fun channel(k: Int, ch: Int) = when (ch) {
        0 -> ((k shr 11) and 31) * 255 / 31
        1 -> ((k shr 5) and 63) * 255 / 63
        else -> (k and 31) * 255 / 31
    }

    private fun channelRange(box: IntArray, ch: Int): Int {
        var lo = 255
        var hi = 0
        for (k in box) {
            val v = channel(k, ch)
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        return hi - lo
    }

    fun pack(argb: IntArray): ByteArray {
        require(argb.size == W * W) { "expected ${W * W} pixels, got ${argb.size}" }
        val keys = IntArray(argb.size) {
            val c = argb[it]
            rgb565((c shr 16) and 255, (c shr 8) and 255, c and 255)
        }
        val hist = IntArray(65536)
        for (k in keys) hist[k]++

        // Чёрный всегда цвет 0; остальные цвета делим на 255 коробок.
        val colors = (1 until 65536).filter { hist[it] > 0 }.toIntArray()
        val boxes = ArrayList<IntArray>()
        if (colors.isNotEmpty()) boxes += colors
        while (boxes.size < 255) {
            var best = -1
            var bestRange = 0
            var bestCh = 0
            for ((bi, box) in boxes.withIndex()) {
                if (box.size < 2) continue
                for (ch in 0..2) {
                    val range = channelRange(box, ch)
                    if (range > bestRange) {
                        bestRange = range
                        best = bi
                        bestCh = ch
                    }
                }
            }
            if (best < 0) break
            val sorted = boxes[best].sortedBy { channel(it, bestCh) }
            var total = 0L
            for (k in sorted) total += hist[k]
            var acc = 0L
            var cut = 1
            for (i in sorted.indices) {
                acc += hist[sorted[i]]
                if (acc * 2 >= total) {
                    cut = i + 1
                    break
                }
            }
            cut = cut.coerceIn(1, sorted.size - 1)
            boxes[best] = sorted.subList(0, cut).toIntArray()
            boxes += sorted.subList(cut, sorted.size).toIntArray()
        }

        val palette = IntArray(256) // RGB565, palette[0] = чёрный
        for ((i, box) in boxes.withIndex()) {
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0L
            for (k in box) {
                val c = hist[k].toLong()
                r += channel(k, 0) * c
                g += channel(k, 1) * c
                b += channel(k, 2) * c
                n += c
            }
            palette[i + 1] = rgb565((r / n).toInt(), (g / n).toInt(), (b / n).toInt())
        }
        val used = boxes.size + 1

        // Ближайший цвет палитры для каждого из встретившихся цветов.
        val nearest = IntArray(65536) { -1 }
        fun nearestOf(k: Int): Int {
            if (nearest[k] >= 0) return nearest[k]
            val r = channel(k, 0)
            val g = channel(k, 1)
            val b = channel(k, 2)
            var best = 0
            var bestD = Int.MAX_VALUE
            for (i in 0 until used) {
                val p = palette[i]
                val dr = r - channel(p, 0)
                val dg = g - channel(p, 1)
                val db = b - channel(p, 2)
                val d = dr * dr + dg * dg + db * db
                if (d < bestD) {
                    bestD = d
                    best = i
                }
            }
            nearest[k] = best
            return best
        }

        val out = ByteArray(TOTAL)
        MAGIC.copyInto(out, 0)
        out[8] = (W and 255).toByte()
        out[9] = (W shr 8).toByte()
        out[10] = (W and 255).toByte()
        out[11] = (W shr 8).toByte()
        for (i in 0 until 256) {
            out[PAL_OFF + 2 * i] = (palette[i] and 255).toByte()
            out[PAL_OFF + 2 * i + 1] = (palette[i] shr 8).toByte()
        }
        for (i in keys.indices) out[PIX_OFF + i] = (if (keys[i] == 0) 0 else nearestOf(keys[i])).toByte()
        return out
    }

    fun paletteColor(payload: ByteArray, i: Int): Int =
        (payload[PAL_OFF + 2 * i].toInt() and 255) or ((payload[PAL_OFF + 2 * i + 1].toInt() and 255) shl 8)

    fun index(payload: ByteArray, x: Int, y: Int): Int = payload[PIX_OFF + y * W + x].toInt() and 255

    /** Фото так, как его нарисуют часы (для превью на телефоне). */
    fun previewColors(payload: ByteArray): IntArray = IntArray(W * W) {
        val k = paletteColor(payload, payload[PIX_OFF + it].toInt() and 255)
        (0xFF shl 24) or (channel(k, 0) shl 16) or (channel(k, 1) shl 8) or channel(k, 2)
    }
}
